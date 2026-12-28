package in.storytags;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class BlobService {
    private final JdbcTemplate db;
    private final TagService tags;
    private final BlobStore store;

    BlobService(JdbcTemplate db, TagService tags, BlobStore store) {
        this.db = db;
        this.tags = tags;
        this.store = store;
    }

    @Transactional
    public String upload(UUID owner, BlobKey key, InputStream body, long declared) {
        var tag = tags.lock(key.id());
        tag.requireOwner(owner);
        if (tag.overdue() || tag.state().equals("DELETING") || (!tag.photo() && key.kind() == BlobKey.Kind.photo)) {
            throw new ApiFailure(409);
        }
        var incoming = new FrameStream(body, key.kind(), declared);
        var expected = fingerprint(key);
        try {
            var stored = store.open(key);
            FrameStream.Fingerprint actual;
            if (stored.isPresent()) {
                // Also reconcile a durable object left by a rolled-back database transaction.
                try (var object = stored.get()) {
                    actual = inspect(object, key);
                }
                if (expected.isPresent() && !expected.get().matches(actual)) throw new ApiFailure(503);
                if (!actual.matches(incoming.consume())) throw new ApiFailure(409);
            } else {
                if (expected.isPresent() || tag.published()) throw new ApiFailure(503);
                store.create(key, incoming, declared);
                actual = incoming.finish();
            }
            if (expected.isEmpty()) {
                if (tag.published()) throw new ApiFailure(503);
                db.update("insert into blobs(tag_id,kind,bytes,digest) values (?,?,?,?)",
                        key.id(), key.kind().name(), actual.length(), actual.hash());
            }
            return tag.published() ? "PUBLISHED" : publishIfComplete(key.id(), tag);
        } catch (IOException ex) {
            throw new ApiFailure(503);
        }
    }

    private String publishIfComplete(UUID id, TagService.Locked tag) {
        long total = db.queryForObject("""
                select case when count(*)=? then sum(bytes) else 0 end from blobs where tag_id=?
                """, Long.class, tag.photo() ? 3 : 2, id);
        if (total == 0) {
            if (tags.lock(id).overdue()) throw new ApiFailure(409);
            return "DRAFT";
        }
        db.update("update quota set used_bytes=used_bytes-? where singleton", tag.charge() - total);
        if (db.update("""
                update tags set state='PUBLISHED', published_at=clock_timestamp(), draft_until=null, charge=?
                where id=? and state='DRAFT' and draft_until>clock_timestamp()
                """, total, id) != 1) throw new ApiFailure(409);
        return "PUBLISHED";
    }

    private Optional<FrameStream.Fingerprint> fingerprint(BlobKey key) {
        return db.query("select bytes,digest from blobs where tag_id=? and kind=?",
                (rs, n) -> new FrameStream.Fingerprint(rs.getInt(1), rs.getBytes(2)),
                key.id(), key.kind().name()).stream().findFirst();
    }

    private static FrameStream.Fingerprint inspect(BlobStore.Stored object, BlobKey key) throws IOException {
        try {
            return new FrameStream(object.data(), key.kind(), object.length()).consume();
        } catch (ApiFailure invalid) {
            throw new ApiFailure(503);
        }
    }

    record Download(BlobStore.Stored object, FrameStream.Fingerprint expected) implements AutoCloseable {
        void transfer(OutputStream output) throws IOException {
            // Hold back the final chunk until the digest and exact length match.
            var digest = FrameStream.sha256();
            byte[] buffer = new byte[16 * 1024];
            int remaining = expected.length();
            while (remaining > 0) {
                int n = object.data().read(buffer, 0, Math.min(remaining, buffer.length));
                if (n <= 0) throw new IOException("Incomplete object");
                digest.update(buffer, 0, n);
                remaining -= n;
                if (remaining == 0 && (object.data().read() != -1 ||
                        !java.security.MessageDigest.isEqual(digest.digest(), expected.hash()))) {
                    throw new IOException("Object integrity failure");
                }
                output.write(buffer, 0, n);
            }
        }

        @Override public void close() throws IOException {
            object.close();
        }
    }

    public Download download(BlobKey key) {
        boolean photo = tags.publishedWithPhoto(key.id());
        if (!photo && key.kind() == BlobKey.Kind.photo) throw new ApiFailure(404);
        var expected = fingerprint(key).orElseThrow(() -> new ApiFailure(503));
        try {
            var object = store.open(key).orElseThrow(() -> new ApiFailure(503));
            if (object.length() != expected.length() || object.length() > key.kind().limit) {
                object.close();
                throw new ApiFailure(503);
            }
            return new Download(object, expected);
        } catch (IOException ex) {
            throw new ApiFailure(503);
        }
    }
}
