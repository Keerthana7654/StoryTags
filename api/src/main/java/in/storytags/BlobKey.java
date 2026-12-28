package in.storytags;

import java.util.UUID;

/** Object names never contain a filename or an unparsed path component. */
record BlobKey(UUID id, Kind kind) {
    enum Kind {
        meta(64 * 1024), audio(10 * 1024 * 1024), photo(3 * 1024 * 1024);

        static final int MIN_BYTES = 29;
        final int limit;

        Kind(int limit) {
            this.limit = limit;
        }

        static Kind parse(String value) {
            return switch (value) {
                case "meta" -> meta;
                case "audio" -> audio;
                case "photo" -> photo;
                default -> throw new ApiFailure(400);
            };
        }
    }

    static boolean isCanonical(String value) {
        return value != null && value.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    }

    static UUID parseId(String value) {
        if (!isCanonical(value)) throw new ApiFailure(400);
        return UUID.fromString(value);
    }

    String path() {
        return "v1/" + id + "/" + kind.name() + ".bin";
    }
}
