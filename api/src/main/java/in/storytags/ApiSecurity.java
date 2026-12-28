package in.storytags;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
class ApiSecurity {
    @Bean
    Clock rateClock() {
        return Clock.systemUTC();
    }

    @Bean
    RequestRejectedHandler rejectedRequest() {
        return (request, response, reason) -> Problems.write(response, 400);
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, Owners owners, RateLimits limits) throws Exception {
        return http
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable())
                .csrf(c -> c.disable())
                .formLogin(c -> c.disable())
                .httpBasic(c -> c.disable())
                .logout(c -> c.disable())
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers(ApiSecurity::needsOwner).hasAuthority("OWNER")
                        .requestMatchers("/api/v1/**").permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> Problems.write(res, 401))
                        .accessDeniedHandler((req, res, ex) -> Problems.write(res, 401)))
                .addFilterBefore(new OwnerFilter(owners, limits), AnonymousAuthenticationFilter.class)
                .build();
    }

    private static boolean needsOwner(HttpServletRequest request) {
        return switch (request.getMethod()) {
            case "PUT", "DELETE" -> true;
            case "POST" -> request.getRequestURI().equals("/api/v1/tags");
            case "GET" -> request.getRequestURI().equals("/api/v1/owners/me/tags");
            default -> false;
        };
    }

    private static final class OwnerFilter extends OncePerRequestFilter {
        private final Owners owners;

        private final RateLimits limits;

        OwnerFilter(Owners owners, RateLimits limits) {
            this.owners = owners;
            this.limits = limits;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Problems.headers(response);
            try {
                limits.check(request);
                Inputs.checkRequest(request);
                if (needsOwner(request)) authenticate(request);
            } catch (ApiFailure failure) {
                Problems.write(response, failure);
                return;
            } catch (DataAccessException | org.springframework.transaction.TransactionException unavailable) {
                Problems.write(response, 503);
                return;
            }
            chain.doFilter(request, response);
        }

        private void authenticate(HttpServletRequest request) {
            String header = Inputs.single(request, "Authorization", 401);
            if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) throw new ApiFailure(401);
            byte[] token = Inputs.decode(header.substring(7), 401);
            byte[] digest = FrameStream.sha256().digest(token);
            Arrays.fill(token, (byte) 0);
            Owner owner = owners.findByDigest(digest).filter(candidate -> candidate.matches(digest))
                    .orElseThrow(() -> new ApiFailure(401));
            var auth = UsernamePasswordAuthenticationToken.authenticated(owner.id(), null,
                    List.of(new SimpleGrantedAuthority("OWNER")));
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
    }
}
