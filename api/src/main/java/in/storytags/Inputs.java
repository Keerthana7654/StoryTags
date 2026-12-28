package in.storytags;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import org.springframework.http.MediaType;

final class Inputs {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private Inputs() {}

    static String single(HttpServletRequest request, String name, int status) {
        var headers = request.getHeaders(name);
        if (!headers.hasMoreElements()) return null;
        String value = headers.nextElement();
        if (headers.hasMoreElements()) throw new ApiFailure(status);
        return value;
    }

    static void checkRequest(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String query = request.getQueryString();
        if ((uri + (query == null ? "" : "?" + query)).getBytes(StandardCharsets.UTF_8).length > 512) {
            throw new ApiFailure(414);
        }
        if (query != null || uri.contains("%") || uri.contains(";")) throw new ApiFailure(400);
        int size = 0;
        for (String name : Collections.list(request.getHeaderNames())) {
            for (String value : Collections.list(request.getHeaders(name))) {
                size += name.length() + 4 + value.getBytes(StandardCharsets.ISO_8859_1).length;
                if (size > 8192) throw new ApiFailure(431);
            }
        }
        if (request.getHeader("Content-Encoding") != null) throw new ApiFailure(415);
        if (request.getMethod().equals("HEAD")) throw new ApiFailure(405);
        if (request.getMethod().equals("GET") || request.getMethod().equals("DELETE") || uri.endsWith("/scan")) {
            try {
                if (request.getContentLengthLong() > 0 || request.getInputStream().read() != -1) {
                    throw new ApiFailure(400);
                }
            } catch (IOException invalid) {
                throw new ApiFailure(400);
            }
        }
    }

    static byte[] decode(String value, int status) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]")) {
            throw new ApiFailure(status);
        }
        return Base64.getUrlDecoder().decode(value);
    }

    static void requireMediaType(HttpServletRequest request, MediaType expected) {
        String header = single(request, "Content-Type", 415);
        if (header == null) throw new ApiFailure(415);
        try {
            MediaType type = MediaType.parseMediaType(header);
            if (!expected.equalsTypeAndSubtype(type)
                    || (type.getCharset() != null && !StandardCharsets.UTF_8.equals(type.getCharset()))
                    || type.getParameters().keySet().stream().anyMatch(k -> !"charset".equalsIgnoreCase(k))) {
                throw new ApiFailure(415);
            }
        } catch (IllegalArgumentException invalid) {
            throw new ApiFailure(415);
        }
    }

    static JsonNode field(HttpServletRequest request, String name) {
        return fields(request, name).get(name);
    }

    static JsonNode fields(HttpServletRequest request, String... names) {
        requireMediaType(request, MediaType.APPLICATION_JSON);
        if (request.getContentLengthLong() > 1024) throw new ApiFailure(413);
        try {
            byte[] bytes = request.getInputStream().readNBytes(1025);
            if (bytes.length > 1024) throw new ApiFailure(413);
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            JsonNode root = JSON.readTree(text);
            if (root == null || !root.isObject() || root.size() != names.length) {
                throw new ApiFailure(400);
            }
            for (String name : names) {
                if (!root.hasNonNull(name)) throw new ApiFailure(400);
            }
            return root;
        } catch (IOException invalid) {
            throw new ApiFailure(400);
        }
    }
}
