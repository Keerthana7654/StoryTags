package in.storytags;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

/** Single-host development only. The root must be private to this application. */
final class LocalBlobStore implements BlobStore {
    private final Path root;

    LocalBlobStore(Path directory) throws IOException {
        root = Files.createDirectories(directory).toRealPath();
    }

    private Path path(BlobKey key) throws IOException {
        Path target = root.resolve(key.path()).normalize();
        if (!target.startsWith(root) || Files.isSymbolicLink(root.resolve("v1"))
                || Files.isSymbolicLink(target.getParent())) {
            throw new IOException("Invalid storage directory");
        }
        return target;
    }

    @Override
    public void create(BlobKey key, InputStream source, long length) throws IOException {
        Path target = path(key);
        Files.createDirectories(target.getParent());
        Path staging = target.resolveSibling(target.getFileName() + ".upload");
        // Per-tag database lock excludes other writers. A crashed write is never readable.
        Files.deleteIfExists(staging);
        try {
            try (var out = Files.newOutputStream(staging, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                source.transferTo(out);
            }
            Files.move(staging, target);
        } catch (FileAlreadyExistsException conflict) {
            throw new ApiFailure(409);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    @Override
    public Optional<Stored> open(BlobKey key) throws IOException {
        try {
            var channel = Files.newByteChannel(path(key), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            try {
                return Optional.of(new Stored(channel.size(), Channels.newInputStream(channel)));
            } catch (IOException failure) {
                channel.close();
                throw failure;
            }
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
    }

    @Override
    public void delete(BlobKey key) throws IOException {
        Path target = path(key);
        Files.deleteIfExists(target);
        Files.deleteIfExists(target.resolveSibling(target.getFileName() + ".upload"));
        try {
            Files.deleteIfExists(target.getParent());
        } catch (java.nio.file.DirectoryNotEmptyException remainingSlots) {
            // The last slot deletion removes the directory.
        }
    }
}
