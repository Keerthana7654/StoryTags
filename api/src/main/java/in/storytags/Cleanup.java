package in.storytags;

import java.io.IOException;
import java.util.UUID;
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

    Cleanup(TagService tags, JdbcTemplate db, BlobStore store, PlatformTransactionManager manager) {
        this.tags = tags;
        this.db = db;
        this.store = store;
        this.tx = new TransactionTemplate(manager);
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

    @Scheduled(fixedDelay = 900000)
    public void sweep() {
        db.update("""
                update tags set state='DELETING'
                where state='DRAFT' and draft_until<=clock_timestamp()
                """);
        db.queryForList("select id from tags where state='DELETING'", UUID.class).forEach(this::finish);
        for (UUID id : db.queryForList("select tag_id from cleanup_rechecks where due_at<=clock_timestamp()", UUID.class)) {
            try {
                purge(id);
                db.update("delete from cleanup_rechecks where tag_id=?", id);
            } catch (RuntimeException unavailable) {
                // Leave the recheck durable for the next sweep.
            }
        }
        db.update("delete from scans where day<(now() at time zone 'UTC')::date-29");
        db.update("""
                delete from owners where unused_since<=clock_timestamp()-interval '24 hours'
                and not exists (select 1 from tags where owner_id=owners.id)
                """);
    }
}
