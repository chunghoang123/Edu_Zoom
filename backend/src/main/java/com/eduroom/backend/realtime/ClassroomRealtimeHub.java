package com.eduroom.backend.realtime;

import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Trung tâm điều phối thời gian thực cho phòng học trực tuyến (&lt;300ms):
 * quản lý các phiên kết nối theo {@code sessionId}, phát tán sự kiện bảng trắng,
 * tín hiệu WebRTC, giơ tay, chat typing và thông báo từ tầng nghiệp vụ.
 */
@Component
public class ClassroomRealtimeHub {

    private static final Logger log = LoggerFactory.getLogger(ClassroomRealtimeHub.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 512 * 1024;

    private static final Set<String> SUPPORTED_CLIENT_TYPES = Set.of(
            "whiteboard-stroke",
            "whiteboard-clear",
            "slide-change",
            "draw-permission",
            "hand-raise",
            "rtc-join",
            "rtc-leave",
            "rtc-offer",
            "rtc-answer",
            "rtc-ice",
            "chat-typing",
            "stage-invite",
            "media-control",
            "trophy-award",
            "toolbox-timer",
            "random-pick",
            "responder-state",
            "responder-buzz",
            "board-theme",
            "screen-share-state",
            "screen-annotate",
            "screen-annotate-clear",
            "remote-control"
    );

    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<Long, ConcurrentHashMap<String, ConnectedPeer>> roomSessions =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConnectedPeer> peersBySocketId = new ConcurrentHashMap<>();

    public ClassroomRealtimeHub(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record ParticipantInfo(Long userId, String email, String role) {
    }

    public record RealtimeFrame(
            String type,
            Long sessionId,
            Long senderUserId,
            String senderEmail,
            String senderRole,
            Long targetUserId,
            Object payload,
            String timestamp
    ) {
    }

    private record ConnectedPeer(
            String socketId,
            Long sessionId,
            Long userId,
            String email,
            String role,
            WebSocketSession decoratedSession
    ) {
    }

    public void register(Long sessionId, WebSocketSession rawSession,
                         Long userId, String email, String role) {
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES);
        ConnectedPeer peer = new ConnectedPeer(
                rawSession.getId(), sessionId, userId, email, role, safeSession);

        peersBySocketId.put(peer.socketId(), peer);
        roomSessions.computeIfAbsent(sessionId, ignored -> new ConcurrentHashMap<>())
                .put(peer.socketId(), peer);

        List<ParticipantInfo> participants = getActiveParticipants(sessionId);
        RealtimeFrame welcome = new RealtimeFrame(
                "connected",
                sessionId,
                userId,
                email,
                role,
                userId,
                Map.of("participants", participants),
                Instant.now().toString()
        );
        sendFrame(peer, welcome);
    }

    public void unregister(WebSocketSession rawSession) {
        if (rawSession == null) {
            return;
        }
        ConnectedPeer removed = peersBySocketId.remove(rawSession.getId());
        if (removed == null) {
            return;
        }
        ConcurrentHashMap<String, ConnectedPeer> room = roomSessions.get(removed.sessionId());
        if (room != null) {
            room.remove(removed.socketId());
            if (room.isEmpty()) {
                roomSessions.remove(removed.sessionId(), room);
            }
        }
    }

    public List<ParticipantInfo> getActiveParticipants(Long sessionId) {
        ConcurrentHashMap<String, ConnectedPeer> room = roomSessions.get(sessionId);
        if (room == null || room.isEmpty()) {
            return List.of();
        }
        return room.values().stream()
                .map(p -> new ParticipantInfo(p.userId(), p.email(), p.role()))
                .distinct()
                .toList();
    }

    /** Phát sự kiện từ server tới toàn bộ thành viên đang mở kết nối trong buổi học. */
    public void broadcastToSession(Long sessionId, String type, Object payload) {
        if (sessionId == null || type == null || type.isBlank()) {
            return;
        }
        ConcurrentHashMap<String, ConnectedPeer> room = roomSessions.get(sessionId);
        if (room == null || room.isEmpty()) {
            return;
        }
        RealtimeFrame frame = new RealtimeFrame(
                type, sessionId, null, null, "SYSTEM", null, payload, Instant.now().toString());
        sendToCollection(room.values(), frame, null);
    }

    /** Gửi sự kiện đích danh tới một người dùng cụ thể trong buổi học. */
    public void sendToUser(Long sessionId, Long targetUserId, String type, Object payload) {
        if (sessionId == null || targetUserId == null || type == null || type.isBlank()) {
            return;
        }
        ConcurrentHashMap<String, ConnectedPeer> room = roomSessions.get(sessionId);
        if (room == null || room.isEmpty()) {
            return;
        }
        RealtimeFrame frame = new RealtimeFrame(
                type, sessionId, null, null, "SYSTEM", targetUserId, payload, Instant.now().toString());
        String json = serializeFrame(frame);
        if (json == null) {
            return;
        }
        TextMessage textMessage = new TextMessage(json);
        for (ConnectedPeer peer : room.values()) {
            if (targetUserId.equals(peer.userId())) {
                deliverText(peer, textMessage);
            }
        }
    }

    /** Xử lý frame JSON từ client và chuyển tiếp tức thời (&lt;300ms) tới các peer trong phòng. */
    public void handleClientFrame(WebSocketSession senderRawSession, String rawPayload) {
        ConnectedPeer sender = peersBySocketId.get(senderRawSession.getId());
        if (sender == null) {
            return;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (JacksonException e) {
            sendError(sender, "INVALID_JSON", "Khung dữ liệu WebSocket không phải JSON hợp lệ");
            return;
        }
        if (root == null || !root.isObject()) {
            sendError(sender, "INVALID_FRAME", "Khung dữ liệu WebSocket phải là JSON object");
            return;
        }

        String type = root.path("type").asString("").trim();
        if ("ping".equalsIgnoreCase(type)) {
            sendFrame(sender, new RealtimeFrame(
                    "pong", sender.sessionId(), sender.userId(), sender.email(), sender.role(),
                    sender.userId(), null, Instant.now().toString()));
            return;
        }
        if (type.isEmpty() || !SUPPORTED_CLIENT_TYPES.contains(type)) {
            sendError(sender, "UNSUPPORTED_EVENT_TYPE", "Loại sự kiện không được hỗ trợ: " + type);
            return;
        }

        Long targetUserId = parseOptionalLong(root.get("targetUserId"));
        Object payload = root.has("payload") && !root.get("payload").isNull()
                ? root.get("payload")
                : null;

        RealtimeFrame outbound = new RealtimeFrame(
                type,
                sender.sessionId(),
                sender.userId(),
                sender.email(),
                sender.role(),
                targetUserId,
                payload,
                Instant.now().toString()
        );

        ConcurrentHashMap<String, ConnectedPeer> room = roomSessions.get(sender.sessionId());
        if (room == null || room.isEmpty()) {
            return;
        }

        if (targetUserId != null) {
            String json = serializeFrame(outbound);
            if (json == null) {
                return;
            }
            TextMessage msg = new TextMessage(json);
            for (ConnectedPeer peer : room.values()) {
                if (targetUserId.equals(peer.userId())) {
                    deliverText(peer, msg);
                }
            }
        } else {
            sendToCollection(room.values(), outbound, sender.socketId());
        }
    }

    private void sendToCollection(Collection<ConnectedPeer> peers, RealtimeFrame frame, String excludeSocketId) {
        String json = serializeFrame(frame);
        if (json == null) {
            return;
        }
        TextMessage textMessage = new TextMessage(json);
        for (ConnectedPeer peer : peers) {
            if (excludeSocketId != null && excludeSocketId.equals(peer.socketId())) {
                continue;
            }
            deliverText(peer, textMessage);
        }
    }

    private void sendError(ConnectedPeer target, String code, String message) {
        sendFrame(target, new RealtimeFrame(
                "error", target.sessionId(), null, null, "SYSTEM", target.userId(),
                Map.of("code", code, "message", message), Instant.now().toString()));
    }

    private void sendFrame(ConnectedPeer target, RealtimeFrame frame) {
        String json = serializeFrame(frame);
        if (json != null) {
            deliverText(target, new TextMessage(json));
        }
    }

    private String serializeFrame(RealtimeFrame frame) {
        try {
            return objectMapper.writeValueAsString(frame);
        } catch (JacksonException e) {
            log.warn("Không tuần tự hóa được RealtimeFrame type={}", frame.type(), e);
            return null;
        }
    }

    private void deliverText(ConnectedPeer peer, TextMessage message) {
        WebSocketSession ws = peer.decoratedSession();
        if (!ws.isOpen()) {
            return;
        }
        try {
            ws.sendMessage(message);
        } catch (IOException | IllegalStateException e) {
            log.debug("Không gửi được tin WebSocket tới socketId={}: {}", peer.socketId(), e.getMessage());
        }
    }

    private static Long parseOptionalLong(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.asLong();
        }
        String text = node.asString("").trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
