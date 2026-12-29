package com.eduroom.backend.config;

import com.eduroom.backend.security.JsonErrors;
import com.eduroom.backend.security.JwtAuthFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Cấu hình bảo mật: API stateless xác thực bằng JWT, hỗ trợ H2 console frame sameOrigin,
 * WebSocket handshake, cổng thanh toán webhook và giới hạn tần suất (rate limit) cho endpoint đăng nhập.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final BackendProperties properties;
    private final JwtAuthFilter jwtAuthFilter;

    public SecurityConfig(BackendProperties properties, JwtAuthFilter jwtAuthFilter) {
        this.properties = properties;
        this.jwtAuthFilter = jwtAuthFilter;
    }

    /**
     * Ngăn Spring Boot tự đăng ký JwtAuthFilter thành servlet filter độc lập:
     * filter chỉ chạy một lần duy nhất trong chuỗi bảo mật (addFilterBefore ở dưới).
     */
    @Bean
    public FilterRegistrationBean<JwtAuthFilter> jwtAuthFilterRegistration(JwtAuthFilter filter) {
        FilterRegistrationBean<JwtAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        AuthRateLimitFilter authRateLimitFilter = new AuthRateLimitFilter(properties);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/auth/**",
                                "/ws/**",
                                "/api/payments/webhook/**",
                                "/actuator/health",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/v3/api-docs/**",
                                "/h2-console/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/plans")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, exception) ->
                                JsonErrors.write(response, 401, "UNAUTHORIZED",
                                        "Chưa đăng nhập hoặc token hết hạn"))
                        .accessDeniedHandler((request, response, exception) ->
                                JsonErrors.write(response, 403, "FORBIDDEN",
                                        "Không có quyền truy cập")))
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(authRateLimitFilter, JwtAuthFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(properties.getCors().getAllowedOrigins());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("Authorization", "Content-Disposition"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    /**
     * Bộ lọc giới hạn tần suất cửa sổ trượt theo IP trong bộ nhớ (NFR-SEC-04)
     * cho {@code POST /api/auth/login} và {@code POST /api/auth/forgot-password}.
     */
    static final class AuthRateLimitFilter extends OncePerRequestFilter {

        private static final long WINDOW_MS = 60_000L;
        private static final int MAX_TRACKED_IPS = 10_000;

        private final BackendProperties properties;
        private final ConcurrentHashMap<String, Deque<Long>> ipWindows = new ConcurrentHashMap<>();

        AuthRateLimitFilter(BackendProperties properties) {
            this.properties = properties;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain filterChain) throws ServletException, IOException {
            int maxPerMinute = properties.getRateLimit().getAuthRequestsPerMinute();
            if (maxPerMinute > 0 && isRateLimitedAuthEndpoint(request)) {
                String clientIp = extractClientIp(request);
                long now = System.currentTimeMillis();
                if (!tryAcquire(clientIp, now, maxPerMinute)) {
                    response.setHeader("Retry-After", "60");
                    JsonErrors.write(response, 429, "RATE_LIMIT_EXCEEDED",
                            "Quá nhiều yêu cầu xác thực từ địa chỉ IP này, vui lòng thử lại sau 1 phút");
                    return;
                }
            }
            filterChain.doFilter(request, response);
        }

        private boolean tryAcquire(String ip, long now, int limit) {
            if (ipWindows.size() > MAX_TRACKED_IPS) {
                evictExpiredBuckets(now);
            }
            Deque<Long> timestamps = ipWindows.computeIfAbsent(ip, ignored -> new ArrayDeque<>());
            long cutoff = now - WINDOW_MS;
            synchronized (timestamps) {
                while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                    timestamps.pollFirst();
                }
                if (timestamps.size() >= limit) {
                    return false;
                }
                timestamps.addLast(now);
                return true;
            }
        }

        private void evictExpiredBuckets(long now) {
            long cutoff = now - WINDOW_MS;
            ipWindows.forEach((ip, deque) -> {
                synchronized (deque) {
                    while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                        deque.pollFirst();
                    }
                    if (deque.isEmpty()) {
                        ipWindows.remove(ip, deque);
                    }
                }
            });
        }

        private static boolean isRateLimitedAuthEndpoint(HttpServletRequest request) {
            if (!"POST".equalsIgnoreCase(request.getMethod())) {
                return false;
            }
            String path = request.getServletPath();
            if (path == null || path.isEmpty()) {
                path = request.getRequestURI();
            }
            return "/api/auth/login".equals(path) || "/api/auth/forgot-password".equals(path);
        }

        private static String extractClientIp(HttpServletRequest request) {
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                int comma = xff.indexOf(',');
                String first = (comma >= 0 ? xff.substring(0, comma) : xff).trim();
                if (!first.isEmpty()) {
                    return first;
                }
            }
            String remote = request.getRemoteAddr();
            return (remote == null || remote.isBlank()) ? "unknown" : remote;
        }
    }
}
