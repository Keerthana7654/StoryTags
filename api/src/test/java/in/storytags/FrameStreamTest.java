package in.storytags;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrameStreamTest {
    private static final UUID ID = UUID.randomUUID();

    @Test
    void limitsAndNamesMatchTheWireContract() {
        assertEquals(10 * 1024 * 1024, BlobKey.Kind.audio.limit);
        assertEquals(3 * 1024 * 1024, BlobKey.Kind.photo.limit);
        assertEquals(64 * 1024, BlobKey.Kind.meta.limit);
        assertEquals("v1/" + ID + "/audio.bin", new BlobKey(ID, BlobKey.Kind.audio).path());
        for (String unsafe : new String[] {"../audio", "x/y", "meta.bin", "AUDIO", "%2f", "..", "image"}) {
            assertThrows(ApiFailure.class, () -> BlobKey.Kind.parse(unsafe));
            assertThrows(ApiFailure.class, () -> BlobKey.parseId(unsafe));
        }
    }

    @Test
    void detectsDeclaredAndStreamedOverrunsAndLeavesNoPartialObject() throws IOException {
        var store = new MemoryBlobStore();
        for (var kind : BlobKey.Kind.values()) {
            var key = new BlobKey(ID, kind);
            var source = new Generated(kind.limit + 5000);
            assertEquals(413, assertThrows(ApiFailure.class, () ->
                    new FrameStream(source, kind, kind.limit + 1)).status);
            assertEquals(0, source.sent);
            assertEquals(413, assertThrows(ApiFailure.class, () ->
                    store.create(key, new FrameStream(source, kind, -1), -1)).status);
            assertEquals(kind.limit + 1, source.sent);
            assertTrue(store.open(key).isEmpty());
        }
    }

    @Test
    void exactCapRoundTripsAsChunksAndDeletionIsIdempotent() throws IOException {
        var store = new MemoryBlobStore();
        for (var kind : BlobKey.Kind.values()) {
            var key = new BlobKey(ID, kind);
            var stream = new FrameStream(new Generated(kind.limit), kind, -1);
            store.create(key, stream, -1);
            var expected = stream.finish();
            assertEquals(kind.limit, expected.length());
            try (var download = new BlobService.Download(store.open(key).orElseThrow(), expected)) {
                download.transfer(OutputStream.nullOutputStream());
            }
            store.delete(key);
            store.delete(key);
            assertTrue(store.open(key).isEmpty());
        }
    }

    @Test
    void rejectsShortOrInconsistentLengthAndTruncatedDownloads() {
        assertEquals(400, assertThrows(ApiFailure.class, () -> new FrameStream(
                new Generated(28), BlobKey.Kind.audio, -1).consume()).status);
        assertEquals(400, assertThrows(ApiFailure.class, () -> new FrameStream(
                new Generated(29), BlobKey.Kind.audio, 30).consume()).status);
        var object = new BlobStore.Stored(30, new ByteArrayInputStream(new byte[29]));
        var expected = new FrameStream.Fingerprint(30, new byte[32]);
        assertThrows(IOException.class, () -> new BlobService.Download(object, expected)
                .transfer(OutputStream.nullOutputStream()));
    }

    private static final class Generated extends InputStream {
        private final int size;
        private int sent;

        Generated(int size) {
            this.size = size;
        }

        @Override public int read() {
            return sent < size ? sent++ & 255 : -1;
        }

        @Override public int read(byte[] bytes, int off, int len) {
            assertTrue(len <= 16384);
            if (len == 0) return 0;
            if (sent == size) return -1;
            int n = Math.min(len, size - sent);
            for (int i = 0; i < n; i++) bytes[off + i] = (byte) sent++;
            return n;
        }
    }
}
