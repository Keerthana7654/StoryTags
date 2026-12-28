package in.storytags;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TagService {
    private final JdbcTemplate db;
    private final long quota;

    TagService(JdbcTemplate db, @Value("${storytags.quota-bytes:786432000}") long quota) {
        this.db = db;
        this.quota = quota;
    }

    record Draft(UUID id, String state, boolean photo, Instant createdAt, Instant draftUntil) {}
    record Day(LocalDate day, long count) {}
    record Published(UUID id, String state, Instant publishedAt, List<Day> days) {}
    record Deleting(UUID id, String state) {}

    @Transactional
    public Draft create(UUID owner, boolean photo) {
        if (db.update("update owners set unused_since=null where id=?", owner) != 1) throw new ApiFailure(401);
        int reservation = BlobKey.Kind.meta.limit + BlobKey.Kind.audio.limit + (photo ? BlobKey.Kind.photo.limit : 0);
        if (db.update("""
                update quota set used_bytes=used_bytes+? where singleton and used_bytes+? <= ?
                """, reservation, reservation, quota) != 1) throw new ApiFailure(503);
        return db.queryForObject("""
                insert into tags(owner_id, photo, charge, state, created_at, draft_until)
                values (?, ?, ?, 'DRAFT', statement_timestamp(), statement_timestamp() + interval '24 hours')
                returning *
                """, (rs, n) -> draft(rs), owner, photo, reservation);
    }

    private static Draft draft(ResultSet rs) throws SQLException {
        return new Draft(rs.getObject("id", UUID.class), "DRAFT", rs.getBoolean("photo"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("draft_until").toInstant());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> page(UUID owner, UUID after) {
        List<Object> items = db.query("""
                select *, draft_until <= statement_timestamp() as overdue from tags
                where owner_id=? and (cast(? as uuid) is null or id>?) order by id limit 21
                """, (rs, n) -> {
            UUID id = rs.getObject("id", UUID.class);
            if (rs.getBoolean("overdue") || rs.getString("state").equals("DELETING")) {
                return new Deleting(id, "DELETING");
            }
            if (rs.getString("state").equals("DRAFT")) return draft(rs);
            List<Day> days = db.query("""
                    select day, total from scans where tag_id=?
                    and day between (now() at time zone 'UTC')::date - 29 and (now() at time zone 'UTC')::date
                    order by day desc
                    """, (row, i) -> new Day(row.getObject(1, LocalDate.class), row.getLong(2)), id);
            return new Published(id, "PUBLISHED", rs.getTimestamp("published_at").toInstant(), days);
        }, owner, after, after);
        Map<String, Object> result = new LinkedHashMap<>();
        if (items.size() > 20) {
            items.remove(20);
            UUID last = switch (items.get(19)) {
                case Draft draft -> draft.id();
                case Published published -> published.id();
                case Deleting deleting -> deleting.id();
                default -> throw new IllegalStateException();
            };
            result.put("nextAfter", last);
        }
        result.put("items", items);
        return result;
    }

    record Locked(UUID owner, boolean photo, String state, boolean overdue, long charge) {
        void requireOwner(UUID principal) {
            if (!owner.equals(principal)) throw new ApiFailure(401);
        }

        boolean published() {
            return state.equals("PUBLISHED");
        }
    }

    Locked lock(UUID id) {
        return db.query("""
                select owner_id,photo,state,draft_until<=clock_timestamp(),charge from tags where id=? for update
                """, (rs, n) -> new Locked(rs.getObject(1, UUID.class), rs.getBoolean(2),
                rs.getString(3), rs.getBoolean(4), rs.getLong(5)), id)
                .stream().findFirst().orElseThrow(() -> new ApiFailure(404));
    }

    boolean publishedWithPhoto(UUID id) {
        return db.query("select photo from tags where id=? and state='PUBLISHED'",
                (rs, n) -> rs.getBoolean(1), id).stream().findFirst().orElseThrow(() -> new ApiFailure(404));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> manifest(UUID id) {
        boolean photo = publishedWithPhoto(id);
        Map<String, Integer> sizes = new LinkedHashMap<>();
        db.query("""
                select b.kind,b.bytes from tags t join blobs b on b.tag_id=t.id
                where t.id=? and t.state='PUBLISHED'
                """, rs -> { sizes.put(rs.getString(1), rs.getInt(2)); }, id);
        if (!sizes.containsKey("audio") || !sizes.containsKey("meta") || sizes.containsKey("photo") != photo) {
            throw new ApiFailure(503);
        }
        return Map.of("v", 1, "bytes", sizes);
    }

    @Transactional
    public void scan(UUID id) {
        if (!lock(id).published()) throw new ApiFailure(404);
        db.update("""
                insert into scans values (?, (clock_timestamp() at time zone 'UTC')::date, 1)
                on conflict(tag_id,day) do update set total=scans.total+1
                """, id);
    }

    @Transactional
    public void report(UUID id, String category) {
        if (!lock(id).published()) throw new ApiFailure(404);
        db.update("update tags set needs_review=true where id=? and not needs_review", id);
        db.update("""
                insert into reports values (?, ?, 1)
                on conflict(tag_id,category) do update set total=reports.total+1
                """, id, category);
    }
}
