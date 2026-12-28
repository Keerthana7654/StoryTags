package in.storytags;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/** Count the actual bytes, probing at most one byte past the permitted length. */
final class FrameStream extends InputStream {
    private final InputStream source;
    private final long declared;
    private final int cap;
    private final MessageDigest digest = sha256();
    private int count;

    FrameStream(InputStream source, BlobKey.Kind kind, long declared) {
        this.source = source;
        this.declared = declared;
        this.cap = kind.limit;
        if (declared > cap) throw new ApiFailure(413);
        if (declared >= 0 && declared < BlobKey.Kind.MIN_BYTES) throw new ApiFailure(400);
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) == -1 ? -1 : Byte.toUnsignedInt(one[0]);
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, buffer.length);
        if (length == 0) return 0;
        int n = source.read(buffer, offset, Math.min(length, cap - count + 1));
        if (n < 0) {
            if (count < BlobKey.Kind.MIN_BYTES || (declared >= 0 && count != declared)) {
                throw new ApiFailure(400);
            }
            return -1;
        }
        count += n;
        if (count > cap) throw new ApiFailure(413);
        if (declared >= 0 && count > declared) throw new ApiFailure(400);
        digest.update(buffer, offset, n);
        return n;
    }

    record Fingerprint(int length, byte[] hash) {
        boolean matches(Fingerprint other) {
            return length == other.length && MessageDigest.isEqual(hash, other.hash);
        }
    }

    Fingerprint finish() throws IOException {
        if (read() != -1) throw new ApiFailure(503);
        return new Fingerprint(count, digest.digest());
    }

    Fingerprint consume() throws IOException {
        transferTo(OutputStream.nullOutputStream());
        return finish();
    }
}
