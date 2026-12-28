package in.storytags;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class Cleanup {
    private final TagService tags;
    private final JdbcTemplate db;
    private final BlobStore store;
    private final TransactionTemplate tx;
    private final InstantSource expiryTime;

    Cleanup(TagService tags, JdbcTemplate db, BlobStore store, PlatformTransactionManager manager,
            @Qualifier("expiryTime") InstantSource expiryTime) {
        this.tags = tags;
        this.db = db;
        this.store = store;
        this.tx = new TransactionTemplate(manager);
        this.expiryTime = expiryTime;
    }

    boolean delete(UUID owner, UUID id) {
        tx.executeWithoutResult(status -> {
            tags.lock(id).requireOwner(owner);
            db.update("update tags set state='DELETING' where id=?", id);
        });
        return finish(id);
    }

    private void purge(UUID id) {
        for (var kind : BlobKey.Kind.values()) {
            var key = new BlobKey(id, kind);
            try {
                store.delete(key);
                var remaining = store.open(key);
                if (remaining.isPresent()) {
                    remaining.get().close();
                    throw new ApiFailure(503);
                }
            } catch (IOException failure) {
                throw new ApiFailure(503);
            }
        }
    }

    private boolean finish(UUID id) {
        try {
            tx.executeWithoutResult(status -> {
                var tag = tags.lock(id);
                if (!tag.state().equals("DELETING")) throw new ApiFailure(409);
                purge(id);
                db.update("delete from tags where id=?", id);
                db.update("update quota set used_bytes=used_bytes-? where singleton", tag.charge());
                db.update("""
                        update owners set unused_since=clock_timestamp()
                        where id=? and not exists(select 1 from tags where owner_id=?)
                        """, tag.owner(), tag.owner());
                db.update("""
                        insert into cleanup_rechecks values (?,clock_timestamp()+interval '15 minutes')
                        on conflict do nothing
                        """, id);
            });
            return true;
        } catch (RuntimeException unavailable) {
            // Withdrawal has committed. The scheduled worker retries without granting access.
            return false;
        }
    }

    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    public void sweep() {
        var now = expiryTime.instant();
        var cutoff = Timestamp.from(now);
        db.update("""
                update tags set state='DELETING'
                where state='DRAFT' and draft_until<=?
                """, cutoff);
        db.queryForList("select id from tags where state='DELETING'", UUID.class).forEach(this::finish);
        for (UUID id : db.queryForList("select tag_id from cleanup_rechecks where due_at<=?", UUID.class, cutoff)) {
            try {
                purge(id);
                db.update("delete from cleanup_rechecks where tag_id=?", id);
            } catch (RuntimeException unavailable) {
                // Leave the recheck durable for the next sweep.
            }
        }
        db.update("delete from scans where day<?", now.atZone(ZoneOffset.UTC).toLocalDate().minusDays(29));
        db.update("""
                delete from owners where unused_since<=?
                and not exists (select 1 from tags where owner_id=owners.id)
                """, Timestamp.from(now.minus(Duration.ofHours(24))));
    }
}
