package in.storytags;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
final class RateLimits {
    private static final long WINDOW_MS = 60_000;
    private static final int MAX_BUCKETS = 4096;
    private final Clock clock;
    private final Mac pseudonym;
    private final EnumMap<Route, Budget> routes = new EnumMap<>(Route.class);

    private enum Route {
        REGISTER("POST", "/owners", 6, 0),
        CREATE("POST", "/tags", 6, 0),
        LIST("GET", "/owners/me/tags", 60, 0),
        UPLOAD("PUT", "/tags/([^/]+)/blobs/[^/]+", 30, 20),
        DOWNLOAD("GET", "/tags/([^/]+)/blobs/[^/]+", 360, 20),
        MANIFEST("GET", "/tags/([^/]+)", 120, 20),
        DELETE("DELETE", "/tags/([^/]+)", 60, 20),
        SCAN("POST", "/tags/([^/]+)/scan", 120, 20),
        REPORT("POST", "(?:/tags/([^/]+))?/report", 12, 3);

        final String method;
        final Pattern path;
        final int perIp;
        final int perTag;

        Route(String method, String path, int perIp, int perTag) {
            this.method = method;
            this.path = Pattern.compile("/api/v1" + path);
            this.perIp = perIp;
            this.perTag = perTag;
        }
    }

    RateLimits(Clock clock) throws GeneralSecurityException {
        this.clock = clock;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        pseudonym = Mac.getInstance("HmacSHA256");
        pseudonym.init(new SecretKeySpec(secret, "HmacSHA256"));
        for (Route route : Route.values()) routes.put(route, new Budget());
    }

    void check(HttpServletRequest request) {
        for (Route route : Route.values()) {
            if (!route.method.equals(request.getMethod())) continue;
            var match = route.path.matcher(request.getRequestURI());
            if (!match.matches()) continue;
            String candidate = route.perTag == 0 ? null : match.group(1);
            UUID tag = candidate != null && BlobKey.isCanonical(candidate) ? UUID.fromString(candidate) : null;
            charge(route, request.getRemoteAddr(), tag, true);
            return;
        }
    }

    // The short report route only learns the tag after its bounded JSON body is validated.
    void checkReportTag(HttpServletRequest request, UUID tag) {
        charge(Route.REPORT, request.getRemoteAddr(), tag, false);
    }

    private synchronized void charge(Route route, String address, UUID tag, boolean countRoute) {
        long now = clock.millis();
        String client = HexFormat.of().formatHex(pseudonym.doFinal(address.getBytes(StandardCharsets.UTF_8)));
        Budget budget = routes.get(route);
        long retry = countRoute ? budget.clients.charge(client, route.perIp, now) : 0;
        if (tag != null) {
            long tagWait = budget.tags.waitTime(new TagKey(client, tag), route.perTag, now, retry == 0);
            retry = Math.max(retry, tagWait);
        }
        if (retry > 0) throw new ApiFailure(429, (int) Math.ceilDiv(retry, 1000L));
    }

    @Scheduled(fixedDelay = WINDOW_MS)
    synchronized void evictIdle() {
        long now = clock.millis();
        for (Budget budget : routes.values()) {
            budget.clients.evict(now);
            budget.tags.evict(now);
        }
    }

    private record TagKey(String client, UUID tag) {}

    private static final class Budget {
        final Windows<String> clients = new Windows<>();
        final Windows<TagKey> tags = new Windows<>();
    }

    // Entries are ordered by their last admitted request. Never evict an active
    // bucket to admit a new key, which would allow churn to reset its limit.
    private static final class Windows<K> {
        private final LinkedHashMap<K, ArrayDeque<Long>> entries = new LinkedHashMap<>();

        void evict(long now) {
            while (!entries.isEmpty() && entries.firstEntry().getValue().getLast() <= now - WINDOW_MS) {
                entries.pollFirstEntry();
            }
        }

        long charge(K key, int limit, long now) {
            return waitTime(key, limit, now, true);
        }

        long waitTime(K key, int limit, long now, boolean admit) {
            evict(now);
            var times = entries.get(key);
            if (times == null) {
                if (entries.size() >= MAX_BUCKETS) return remaining(entries.firstEntry().getValue().getLast(), now);
                if (!admit) return 0;
                times = new ArrayDeque<>();
            }
            while (!times.isEmpty() && times.getFirst() <= now - WINDOW_MS) times.removeFirst();
            if (times.size() >= limit) return remaining(times.getFirst(), now);
            if (admit) {
                times.addLast(now);
                entries.putLast(key, times);
            }
            return 0;
        }

        private static long remaining(long stamp, long now) {
            return Math.min(WINDOW_MS, stamp + WINDOW_MS - now);
        }
    }
}
