package in.storytags;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"storytags.storage=memory", "storytags.sweep=false"})
@Testcontainers
class OwnerTagIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired BlobStore store;
    @Autowired Cleanup cleanup;
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final String BINARY = "application/octet-stream";
    private static final String JSON = "application/json";

    private HttpRequest.Builder request(String suffix, String token) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + suffix))
                .timeout(Duration.ofSeconds(20));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return request;
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request, int status) throws Exception {
        var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(status, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(response.headers().firstValue("Set-Cookie").isEmpty());
        if (status >= 400) {
            assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
            JsonNode problem = json.readTree(response.body());
            assertEquals(3, problem.size());
            assertEquals("about:blank", problem.path("type").asText());
            assertEquals(status, problem.path("status").asInt());
            assertTrue(problem.hasNonNull("title"));
            if (status == 401) {
                assertEquals("Bearer realm=\"StoryTags\"", response.headers().firstValue("WWW-Authenticate").orElseThrow());
            }
        }
        return response;
    }

    private HttpRequest.Builder post(String path, String token, String body) {
        return request(path, token).header("Content-Type", JSON).POST(BodyPublishers.ofString(body));
    }

    private String owner() throws Exception {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String body = "{\"ownerDigest\":\"" + encoder.encodeToString(digest) + "\"}";
        send(post("/owners", null, body), 201);
        send(post("/owners", null, body), 204);
        assertArrayEquals(digest, db.queryForObject("select digest from owners where digest=?", byte[].class, digest));
        send(request("/owners/me/tags", encoder.encodeToString(digest)), 401);
        return encoder.encodeToString(raw);
    }

    private String draft(String token, boolean photo) throws Exception {
        var response = send(post("/tags", token, "{\"photo\":" + photo + "}"), 201);
        JsonNode draft = json.readTree(response.body());
        assertEquals("DRAFT", draft.path("state").asText());
        return "/tags/" + draft.path("id").asText();
    }

    private void put(String tag, String kind, String token, byte[] bytes, int status, String state) throws Exception {
        var response = send(request(tag + "/blobs/" + kind, token).header("Content-Type", BINARY)
                .PUT(BodyPublishers.ofByteArray(bytes)), status);
        if (state != null) assertEquals(state, response.headers().firstValue("StoryTags-State").orElseThrow());
    }

    @Test
    void publicationRetryCountsAndDeletionRemoveEveryObjectAndDependentRow() throws Exception {
        String token = owner();
        String tag = draft(token, true);
        UUID id = UUID.fromString(tag.substring(6));
        byte[] bytes = new byte[93];
        new SecureRandom().nextBytes(bytes);
        put(tag, "audio", token, bytes, 204, "DRAFT");
        put(tag, "photo", token, bytes, 204, "DRAFT");
        send(request(tag, null), 404);
        send(request(tag + "/blobs/photo", null), 404);
        put(tag, "meta", token, bytes, 204, "PUBLISHED");
        put(tag, "audio", token, bytes, 204, "PUBLISHED");
        put(tag, "audio", token, new byte[94], 409, null);
        var manifest = json.readTree(send(request(tag, "ignored"), 200).body());
        assertEquals(3, manifest.path("bytes").size());
        for (var kind : BlobKey.Kind.values()) {
            assertEquals(93, manifest.path("bytes").path(kind.name()).asInt());
            var response = send(request(tag + "/blobs/" + kind, null).header("Range", "bytes=0-1"), 200);
            assertArrayEquals(bytes, response.body());
            assertEquals(BINARY, response.headers().firstValue("Content-Type").orElseThrow());
        }
        send(request(tag + "/scan", null).POST(BodyPublishers.noBody()), 204);
        send(post(tag + "/report", null, "{\"category\":\"rights\"}"), 204);
        var page = json.readTree(send(request("/owners/me/tags", token), 200).body());
        assertEquals(1, page.at("/items/0/days/0/count").asInt());
        send(request(tag, token).DELETE(), 204);
        send(request(tag, token).DELETE(), 404);
        for (var kind : BlobKey.Kind.values()) {
            assertTrue(store.open(new BlobKey(id, kind)).isEmpty());
            send(request(tag + "/blobs/" + kind, null), 404);
        }
        for (String table : new String[] {"blobs", "scans", "reports"}) {
            assertEquals(0, db.queryForObject("select count(*) from " + table + " where tag_id=?", Integer.class, id));
        }
        send(request(tag, null), 404);
    }

    @Test
    void oversizeDeclaredAndChunkedInvalidKindsAndMissingTag() throws Exception {
        String token = owner();
        String tag = draft(token, false);
        String missing = "/tags/" + UUID.randomUUID();
        for (String kind : new String[] {"audio.bin", "video", "META", "unknown"}) {
            put(tag, kind, token, new byte[29], 400, null);
            send(request(tag + "/blobs/" + kind, null), 400);
        }
        put(tag, "photo", token, new byte[29], 409, null);
        put(tag, "meta", token, new byte[28], 400, null);
        put(tag, "meta", token, new byte[65537], 413, null);
        send(request(tag + "/blobs/meta", token).header("Content-Type", BINARY)
                .PUT(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[65537]))), 413);
        put(tag, "meta", token, new byte[65536], 204, "DRAFT");
        put(tag, "audio", token, new byte[29], 204, "PUBLISHED");
        send(request(tag + "/blobs/photo", null), 404);
        put(missing, "audio", token, new byte[29], 404, null);
        send(request(missing + "/blobs/meta", null), 404);
        send(request(missing, token).DELETE(), 404);
        send(request(missing + "/scan", null).POST(BodyPublishers.noBody()), 404);
        send(post(missing + "/report", null, "{\"category\":\"other\"}"), 404);
    }

    @Test
    void ownerIsolationStrictValidationAndPublicDraftProtection() throws Exception {
        String token = owner();
        String other = owner();
        String tag = draft(token, false);
        for (String credential : new String[] {null, "malformed", other}) {
            put(tag, "audio", credential, new byte[31], 401, null);
            send(request(tag, credential).DELETE(), 401);
        }
        send(request("/owners/me/tags", null), 401);
        send(post("/tags", null, "{\"photo\":false}"), 401);
        send(post("/owners", null, "{\"ownerDigest\":\"bad\"}"), 400);
        send(request("/owners/me/tags", token).header("StoryTags-After", "bad"), 400);
        send(request("/tags/not-a-uuid", null), 400);
        send(request("/tags/not-a-uuid", token).DELETE(), 400);
        send(request(tag + "?x=1", null), 400);
        for (String body : new String[] {"{}", "{\"photo\":1}", "{\"photo\":false,\"extra\":1}",
                "{\"photo\":true,\"photo\":false}", "{\"photo\":false} {}"}) {
            send(post("/tags", token, body), 400);
        }
        send(post(tag + "/report", null, "{\"category\":\"invalid\"}"), 400);
        send(post(tag + "/scan", null, "{}"), 400);
        send(request(tag + "/blobs/meta", token).header("Content-Type", JSON)
                .PUT(BodyPublishers.ofString("{}")), 415);
        assertTrue(json.readTree(send(request("/owners/me/tags", other), 200).body()).path("items").isEmpty());
        send(request(tag, token), 404);
    }

    @Test
    void overdueDraftCannotPublishAndSweepRemovesOrphanObjects() throws Exception {
        String owner = owner();
        String tag = draft(owner, false);
        UUID id = UUID.fromString(tag.substring(6));
        var orphan = new BlobKey(id, BlobKey.Kind.photo);
        store.create(orphan, new ByteArrayInputStream(new byte[29]), 29);
        db.update("update tags set draft_until=clock_timestamp() where id=?", id);
        put(tag, "meta", owner, new byte[29], 409, null);
        cleanup.sweep();
        assertTrue(store.open(orphan).isEmpty());
        put(tag, "meta", owner, new byte[29], 404, null);
    }
}
