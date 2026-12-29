package com.eduroom.backend.realtime;

import com.eduroom.backend.config.BackendProperties;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Cấu hình endpoint WebSocket phòng học trực tuyến (/ws/classroom) đồng bộ CORS origins. */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final ClassroomWebSocketHandler classroomWebSocketHandler;
    private final ClassroomHandshakeInterceptor handshakeInterceptor;
    private final BackendProperties properties;

    public WebSocketConfig(ClassroomWebSocketHandler classroomWebSocketHandler,
                           ClassroomHandshakeInterceptor handshakeInterceptor,
                           BackendProperties properties) {
        this.classroomWebSocketHandler = classroomWebSocketHandler;
        this.handshakeInterceptor = handshakeInterceptor;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        List<String> origins = properties.getCors().getAllowedOrigins();
        String[] originPatterns = (origins == null || origins.isEmpty())
                ? new String[]{"*"}
                : origins.toArray(String[]::new);

        registry.addHandler(classroomWebSocketHandler, "/ws/classroom")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOriginPatterns(originPatterns);
    }
}
