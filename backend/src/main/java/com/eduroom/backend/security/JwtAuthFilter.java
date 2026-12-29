package com.eduroom.backend.security;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Đọc JWT từ header {@code Authorization: Bearer ...}, hoặc từ query param {@code ?token=<jwt>}
 * CHỈ cho các request GET tải/phát tệp media, báo cáo và WebSocket handshake được phép.
 * Token hỏng hoặc hết hạn → trả 401 JSON ngay.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();
    private static final List<String> QUERY_TOKEN_GET_PATTERNS = List.of(
            "/api/files/download",
            "/api/materials/*/download",
            "/api/assignments/submissions/*/download",
            "/api/recordings/*/stream",
            "/api/reports/**",
            "/api/audit-logs/export",
            "/ws/**"
    );

    private final JwtService jwtService;
    private final UserRepository userRepository;

    public JwtAuthFilter(JwtService jwtService, UserRepository userRepository) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String rawToken = resolveToken(request);
        if (rawToken != null && !rawToken.isBlank()) {
            try {
                JwtService.Claims claims = jwtService.parse(rawToken);
                // Chặn ngay access token của tài khoản đã bị khóa/xóa (trừ luồng /api/auth tự kiểm tra enabled).
                String servletPath = request.getServletPath();
                boolean authPath = servletPath != null && servletPath.startsWith("/api/auth/");
                if (!authPath) {
                    boolean activeAccount = userRepository.findByIdAndDeletedAtIsNull(claims.userId())
                            .map(u -> u.isEnabled())
                            .orElse(false);
                    if (!activeAccount) {
                        JsonErrors.write(response, 401, "ACCOUNT_DISABLED",
                                "Tài khoản đã bị khóa hoặc không tồn tại");
                        return;
                    }
                }
                var principal = new AppUserPrincipal(claims.userId(), claims.email(), claims.roles());
                var authorities = claims.roles().stream()
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                        .toList();
                var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (ApiException e) {
                JsonErrors.write(response, e.getStatus().value(), e.getCode(), e.getMessage());
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private static String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            String queryToken = request.getParameter("token");
            if (queryToken != null && !queryToken.isBlank() && isQueryTokenAllowedPath(extractPath(request))) {
                return queryToken.trim();
            }
        }
        return null;
    }

    private static String extractPath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (servletPath != null && !servletPath.isEmpty()) {
            String pathInfo = request.getPathInfo();
            return pathInfo == null ? servletPath : servletPath + pathInfo;
        }
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private static boolean isQueryTokenAllowedPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        for (String pattern : QUERY_TOKEN_GET_PATTERNS) {
            if (PATH_MATCHER.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }
}
