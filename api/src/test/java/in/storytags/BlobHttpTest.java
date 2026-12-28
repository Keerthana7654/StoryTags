package in.storytags;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "storytags.storage=memory", "storytags.sweep=false"
})
@AutoConfigureMockMvc(printOnlyOnFailure = false, print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class BlobHttpTest {
    @MockitoBean Owners owners;
    @MockitoBean TagService tags;
    @MockitoBean JdbcTemplate db;
    @MockitoBean PlatformTransactionManager tx;
    @Autowired MockMvc http;
    @Autowired BlobStore store;

    private static final String TAG = "/api/v1/tags/";
    private final UUID id = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final String route = TAG + id + "/blobs/";
    private final BlobKey key = new BlobKey(id, BlobKey.Kind.meta);

    private String authorize() {
        byte[] raw = new byte[32];
        new java.security.SecureRandom().nextBytes(raw);
        byte[] digest = FrameStream.sha256().digest(raw);
        var registered = mock(Owner.class);
        when(registered.id()).thenReturn(owner);
        when(registered.matches(digest)).thenReturn(true);
        when(owners.findByDigest(digest)).thenReturn(Optional.of(registered));
        when(tx.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(tags.lock(id)).thenReturn(new TagService.Locked(owner, false, "DRAFT", false, 10551296));
        return "Bearer " + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    @Test
    void streamsOpaqueBytesAndRemovesBothDeclaredAndOrphanedObjects() throws Exception {
        String bearer = authorize();
        byte[] payload = new byte[65536];
        new java.security.SecureRandom().nextBytes(payload);
        when(db.queryForObject(anyString(), eq(Long.class), eq(2), eq(id))).thenReturn(0L);
        http.perform(put(route + "meta").header("Authorization", bearer)
                        .contentType("application/octet-stream").content(payload))
                .andExpect(status().isNoContent()).andExpect(header().string("StoryTags-State", "DRAFT"));
        var expected = new FrameStream.Fingerprint(payload.length, FrameStream.sha256().digest(payload));
        when(db.query(startsWith("select bytes,digest"), org.mockito.ArgumentMatchers
                .<RowMapper<FrameStream.Fingerprint>>any(), eq(id), eq("meta"))).thenReturn(List.of(expected));
        http.perform(get(route + "meta")).andExpect(status().isOk()).andExpect(content().bytes(payload))
                .andExpect(header().string("Content-Length", "65536"));
        var orphan = new BlobKey(id, BlobKey.Kind.photo);
        store.create(orphan, new ByteArrayInputStream(payload), payload.length);
        when(tags.lock(id)).thenReturn(new TagService.Locked(owner, false, "DELETING", false, 10551296));
        http.perform(delete(TAG + id).header("Authorization", bearer)).andExpect(status().isNoContent());
        assertTrue(store.open(key).isEmpty());
        assertTrue(store.open(orphan).isEmpty());
    }

    @Test
    void rejectsUnauthenticatedInvalidOversizedAndMissingRequests() throws Exception {
        String bearer = authorize();
        http.perform(put(route + "meta")).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"StoryTags\""))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        http.perform(put(route + "unknown").header("Authorization", bearer)).andExpect(status().isBadRequest());
        http.perform(get(route + "video")).andExpect(status().isBadRequest());
        http.perform(put(route + "meta").header("Authorization", bearer)
                        .contentType("application/octet-stream").content(new byte[65537]))
                .andExpect(status().isPayloadTooLarge());
        assertTrue(store.open(key).isEmpty());
        when(tags.lock(id)).thenThrow(new ApiFailure(404));
        when(tags.publishedWithPhoto(id)).thenThrow(new ApiFailure(404));
        http.perform(put(route + "audio").header("Authorization", bearer)
                        .contentType("application/octet-stream").content(new byte[29]))
                .andExpect(status().isNotFound());
        http.perform(get(route + "audio")).andExpect(status().isNotFound());
    }
}
