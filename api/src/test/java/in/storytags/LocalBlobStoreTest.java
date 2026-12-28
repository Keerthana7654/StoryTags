package in.storytags;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LocalBlobStoreTest {
    @TempDir Path directory;
    private final UUID id = UUID.randomUUID();
    private final BlobKey audio = new BlobKey(id, BlobKey.Kind.audio);

    @Test
    void interruptedUploadLeavesNeitherStagingNorPublishedFile() throws IOException {
        var store = new LocalBlobStore(directory);
        InputStream broken = new InputStream() {
            private int n;
            @Override public int read() throws IOException {
                if (n++ > 32000) throw new IOException("Disconnected");
                return 7;
            }
        };
        assertThrows(IOException.class, () -> store.create(audio, new FrameStream(broken, audio.kind(), -1), -1));
        assertTrue(store.open(audio).isEmpty());
        assertFalse(Files.exists(directory.resolve(audio.path() + ".upload")));
    }

    @Test
    void filesRemainImmutableAcrossRestartAndDeleteRemovesStaging() throws IOException {
        var store = new LocalBlobStore(directory);
        store.create(audio, new ByteArrayInputStream(new byte[36]), 36);
        var restarted = new LocalBlobStore(directory);
        assertEquals(409, assertThrows(ApiFailure.class, () ->
                restarted.create(audio, new ByteArrayInputStream(new byte[37]), 37)).status);
        try (var stored = restarted.open(audio).orElseThrow()) {
            assertEquals(36, stored.length());
        }
        Files.createFile(directory.resolve(audio.path() + ".upload"));
        restarted.delete(audio);
        assertFalse(Files.exists(directory.resolve(audio.path()).getParent()));
    }

    @Test
    void failedCleanupCanBeRetriedWithoutDeletingAnotherTagsFiles() throws IOException {
        UUID owner = UUID.randomUUID();
        var tags = mock(TagService.class);
        var db = mock(JdbcTemplate.class);
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(tags.lock(id)).thenReturn(new TagService.Locked(owner, true, "DELETING", false, 13697024));
        var store = spy(new LocalBlobStore(directory));
        var other = new BlobKey(UUID.randomUUID(), BlobKey.Kind.audio);
        store.create(audio, new ByteArrayInputStream(new byte[30]), 30);
        store.create(other, new ByteArrayInputStream(new byte[31]), 31);
        doThrow(new IOException("Transient error")).doCallRealMethod().when(store).delete(audio);
        var cleanup = new Cleanup(tags, db, store, tx, java.time.Clock.systemUTC());
        assertFalse(cleanup.delete(owner, id));
        verify(db, never()).update("delete from tags where id=?", id);
        assertTrue(cleanup.delete(owner, id));
        verify(db).update("delete from tags where id=?", id);
        assertTrue(store.open(audio).isEmpty());
        try (var retained = store.open(other).orElseThrow()) {
            assertEquals(31, retained.length());
        }
    }
}
