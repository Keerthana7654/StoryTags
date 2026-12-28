package in.storytags;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Test adapter. The chunks are the backing store, with no contiguous object copy. */
final class MemoryBlobStore implements BlobStore {
    private final ConcurrentHashMap<BlobKey, List<byte[]>> data = new ConcurrentHashMap<>();

    @Override
    public void create(BlobKey key, InputStream source, long length) throws IOException {
        var parts = new ArrayList<byte[]>();
        while (true) {
            byte[] part = source.readNBytes(16 * 1024);
            if (part.length == 0) break;
            parts.add(part);
        }
        if (data.putIfAbsent(key, List.copyOf(parts)) != null) throw new ApiFailure(409);
    }

    @Override
    public Optional<Stored> open(BlobKey key) {
        var parts = data.get(key);
        if (parts == null) return Optional.empty();
        long length = parts.stream().mapToLong(part -> part.length).sum();
        var streams = parts.stream().map(ByteArrayInputStream::new).toList();
        return Optional.of(new Stored(length, new SequenceInputStream(Collections.enumeration(streams))));
    }

    @Override
    public void delete(BlobKey key) {
        data.remove(key);
    }
}
