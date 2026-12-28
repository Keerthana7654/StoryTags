package in.storytags;

import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "storytags.storage=memory", "storytags.sweep=false"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RateLimitHttpTest {
    @MockitoBean Owners owners;
    @MockitoBean TagService tags;
    @MockitoBean JdbcTemplate db;
    @MockitoBean PlatformTransactionManager tx;
    @MockitoBean(name = "rateClock") Clock clock;
    @Autowired MockMvc http;

    @Test
    void allRoutesChargeFailedAttemptsBeforeAuthenticationAndValidation() throws Exception {
        String tag = "/tags/" + UUID.randomUUID();
        exhaust("POST", "/owners", 6);
        exhaust("POST", "/tags", 6);
        exhaust("GET", "/owners/me/tags", 60);
        exhaust("GET", tag, 20);
        exhaust("GET", tag + "/blobs/photo", 20);
        exhaust("PUT", tag + "/blobs/audio", 20);
        exhaust("DELETE", tag, 20);
        exhaust("POST", tag + "/scan", 20);
        exhaust("POST", tag + "/report", 3);
        exhaust("POST", "/report", 8); // The rejected fourth tag attempt also used a route slot.
        verifyNoInteractions(owners, tags, db);
    }

    private void exhaust(String method, String path, int allowed) throws Exception {
        for (int i = 0; i <= allowed; i++) {
            var result = http.perform(request(HttpMethod.valueOf(method), "/api/v1" + path + "?invalid=1")
                    .header("X-Forwarded-For", "192.0.2." + i));
            if (i < allowed) {
                result.andExpect(status().isBadRequest());
            } else {
                result.andExpect(status().isTooManyRequests())
                        .andExpect(header().string("Retry-After", "60"))
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                        .andExpect(jsonPath("$.status").value(429));
            }
        }
    }

    @Test
    void bothReportPathsShareTagBudgetAndOnlyAcceptedRequestsReachService() throws Exception {
        UUID id = UUID.randomUUID();
        String nested = "/api/v1/tags/" + id + "/report";
        String body = "{\"tagId\":\"" + id + "\",\"category\":\"privacy\"}";
        for (int i = 0; i < 3; i++) {
            http.perform(post(nested).contentType("application/json").content("{\"category\":\"privacy\"}")
                    .with(req -> { req.setRemoteAddr("192.0.2.3"); return req; }))
                    .andExpect(status().isNoContent());
        }
        var shortReport = post("/api/v1/report").contentType("application/json").content(body)
                .with(req -> { req.setRemoteAddr("192.0.2.3"); return req; });
        http.perform(shortReport).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60")).andExpect(jsonPath("$.status").value(429));
        verify(tags, times(3)).report(id, "privacy");
        http.perform(post("/api/v1/report").contentType("application/json").content(body)
                .with(req -> { req.setRemoteAddr("192.0.2.4"); return req; }))
                .andExpect(status().isNoContent());
        verify(tags, times(4)).report(id, "privacy");
    }
}
