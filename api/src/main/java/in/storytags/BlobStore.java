package in.storytags;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

interface BlobStore {
    record Stored(long length, InputStream data) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            data.close();
        }
    }

    /** Consume the stream before returning. Never overwrite an existing key. */
    void create(BlobKey key, InputStream data, long length) throws IOException;

    /** Empty only for confirmed absence. The caller must close a present object. */
    Optional<Stored> open(BlobKey key) throws IOException;

    void delete(BlobKey key) throws IOException;
}
