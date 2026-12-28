package in.storytags;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.scheduling.annotation.Scheduled;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RateLimitsTest {
    private final Clock clock = mock(Clock.class);

    private MockHttpServletRequest request(String address, String path) {
        var request = new MockHttpServletRequest("POST", "/api/v1" + path);
        request.setRemoteAddr(address);
        return request;
    }

    @Test
    void concurrentRequestsShareSixSlotsAndExpireIndividually() throws Exception {
        var limits = new RateLimits(clock);
        var request = request("192.0.2.1", "/owners");
        limits.check(request);
        when(clock.millis()).thenReturn(500L);
        long accepted = IntStream.range(0, 40).parallel().filter(i -> {
            try {
                limits.check(request("192.0.2.1", "/owners"));
                return true;
            } catch (ApiFailure failure) {
                assertEquals(429, failure.status);
                return false;
            }
        }).count();
        assertEquals(5, accepted);
        limits.check(request("192.0.2.2", "/owners"));
        when(clock.millis()).thenReturn(59_999L);
        assertEquals(1, assertThrows(ApiFailure.class, () -> limits.check(request)).retryAfter);
        when(clock.millis()).thenReturn(60_000L);
        limits.check(request);
        assertEquals(1, assertThrows(ApiFailure.class, () -> limits.check(request)).retryAfter);
        when(clock.millis()).thenReturn(60_500L);
        limits.check(request);
    }

    @Test
    void saturationPreservesLiveBucketsAndReclaimsSpaceAfterOneWindow() throws Exception {
        var limits = new RateLimits(clock);
        for (int i = 0; i < 4096; i++) limits.check(request("2001:db8::" + Integer.toHexString(i), "/owners"));
        var extra = request("192.0.2.1", "/owners");
        assertEquals(429, assertThrows(ApiFailure.class, () -> limits.check(extra)).status);
        limits.check(request("2001:db8::0", "/owners"));
        when(clock.millis()).thenReturn(60_000L);
        limits.evictIdle();
        limits.check(extra);
    }

    @Test
    void rotatingTagsCannotBypassTheSharedReportBudget() throws Exception {
        var limits = new RateLimits(clock);
        for (int i = 0; i < 12; i++) {
            limits.check(request("192.0.2.1", "/tags/" + UUID.randomUUID() + "/report"));
        }
        var extra = request("192.0.2.1", "/report");
        assertEquals(429, assertThrows(ApiFailure.class, () -> limits.check(extra)).status);
    }

    @Test
    void sweepIsScheduledHourly() throws Exception {
        Scheduled schedule = Cleanup.class.getMethod("sweep").getAnnotation(Scheduled.class);
        assertEquals(TimeUnit.HOURS.toSeconds(1), schedule.timeUnit().toSeconds(schedule.fixedRate()));
    }
}
