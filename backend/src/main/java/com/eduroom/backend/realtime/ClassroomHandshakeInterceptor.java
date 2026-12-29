package com.eduroom.backend.realtime;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.security.AppUserPrincipal;
import com.eduroom.backend.security.JwtService;
import com.eduroom.backend.service.SessionService;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Xác thực kết nối WebSocket phòng học trực tuyến qua header {@code Authorization: Bearer <jwt>}
 * hoặc query param {@code ?token=<jwt>}, đồng thời gắn {@code sessionId} và thông tin người dùng.
 */
@Component
public class ClassroomHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_SESSION_ID = "sessionId";
    public static final String ATTR_USER_ID = "userId";
    public static final String ATTR_EMAIL = "email";
    public static final String ATTR_ROLE = "role";
    public static final String ATTR_ROLES = "roles";

    private final JwtService jwtService;
    private final SessionService sessionService;

    public ClassroomHandshakeInterceptor(JwtService jwtService, SessionService sessionService) {
        this.jwtService = jwtService;
        this.sessionService = sessionService;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        Map<String, String> queryParams = parseQueryParams(request.getURI().getRawQuery());

        String rawSessionId = queryParams.get("sessionId");
        Long sessionId = parsePositiveLong(rawSessionId);
        if (sessionId == null) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }

        String token = extractBearerHeader(request);
        if (token == null || token.isBlank()) {
            token = queryParams.get("token");
        }
        if (token == null || token.isBlank()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        try {
            JwtService.Claims claims = jwtService.parse(token.trim());
            AppUserPrincipal principal = new AppUserPrincipal(claims.userId(), claims.email(), claims.roles());
            if (!sessionService.canAccessSession(sessionId, principal)) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            attributes.put(ATTR_SESSION_ID, sessionId);
            attributes.put(ATTR_USER_ID, claims.userId());
            attributes.put(ATTR_EMAIL, claims.email());
            attributes.put(ATTR_ROLE, primaryRole(claims.roles()));
            attributes.put(ATTR_ROLES, claims.roles());
            return true;
        } catch (ApiException e) {
            response.setStatusCode(e.getStatus() != null ? e.getStatus() : HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // Không cần xử lý hậu handshake
    }

    private static String extractBearerHeader(ServerHttpRequest request) {
        String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            return authHeader.substring(7).trim();
        }
        return null;
    }

    private static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> map = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                map.putIfAbsent(k, v);
            } else {
                map.putIfAbsent(URLDecoder.decode(pair, StandardCharsets.UTF_8), "");
            }
        }
        return map;
    }

    private static Long parsePositiveLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String primaryRole(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            return "STUDENT";
        }
        if (roles.contains("ADMIN")) {
            return "ADMIN";
        }
        if (roles.contains("TEACHER")) {
            return "TEACHER";
        }
        if (roles.contains("ASSISTANT")) {
            return "ASSISTANT";
        }
        return roles.getFirst();
    }
}
