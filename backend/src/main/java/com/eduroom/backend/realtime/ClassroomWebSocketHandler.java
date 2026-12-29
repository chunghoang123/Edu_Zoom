package com.eduroom.backend.realtime;

import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/** Handler WebSocket JSON thuần cho phòng học trực tuyến tại {@code /ws/classroom}. */
@Component
public class ClassroomWebSocketHandler extends TextWebSocketHandler {

    private final ClassroomRealtimeHub realtimeHub;

    public ClassroomWebSocketHandler(ClassroomRealtimeHub realtimeHub) {
        this.realtimeHub = realtimeHub;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Map<String, Object> attrs = session.getAttributes();
        Long sessionId = (Long) attrs.get(ClassroomHandshakeInterceptor.ATTR_SESSION_ID);
        Long userId = (Long) attrs.get(ClassroomHandshakeInterceptor.ATTR_USER_ID);
        String email = (String) attrs.get(ClassroomHandshakeInterceptor.ATTR_EMAIL);
        String role = (String) attrs.get(ClassroomHandshakeInterceptor.ATTR_ROLE);
        if (sessionId == null || userId == null) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        realtimeHub.register(sessionId, session, userId, email, role);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        realtimeHub.handleClientFrame(session, message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        realtimeHub.unregister(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        realtimeHub.unregister(session);
        if (session.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR);
        }
    }
}
