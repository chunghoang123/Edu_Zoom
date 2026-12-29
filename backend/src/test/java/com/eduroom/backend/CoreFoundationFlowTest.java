package com.eduroom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.common.GlobalExceptionHandler;
import com.eduroom.backend.config.BackendProperties;
import com.eduroom.backend.mail.EmailMessage;
import com.eduroom.backend.mail.EmailService;
import com.eduroom.backend.realtime.ClassroomHandshakeInterceptor;
import com.eduroom.backend.realtime.ClassroomRealtimeHub;
import com.eduroom.backend.service.AuditService;
import com.eduroom.backend.storage.S3CompatibleStorageService;
import com.eduroom.backend.storage.StorageService;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * Kiểm thử tầng nền tảng (Core Foundation):
 * - Tải lên / tải xuống tệp nhị phân multipart, chống path traversal, kiểm tra cấu hình S3.
 * - Xác thực qua query param {@code ?token=} đúng danh sách cho phép.
 * - Nhật ký kiểm toán JSON diff (oldValue/newValue/ipAddress) và xuất CSV UTF-8 BOM.
 * - Dịch vụ Email dev outbox.
 * - Trung tâm WebSocket thời gian thực {@link ClassroomRealtimeHub} + Handshake auth.
 * - Giới hạn tần suất đăng nhập (rate limit 429) và xử lý lỗi vượt dung lượng tệp (413).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CoreFoundationFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StorageService storageService;

    @Autowired
    private EmailService emailService;

    @Autowired
    private AuditService auditService;

    @Autowired
    private ClassroomRealtimeHub realtimeHub;

    @Autowired
    private ClassroomHandshakeInterceptor handshakeInterceptor;

    @Autowired
    private BackendProperties properties;

    @Autowired
    private GlobalExceptionHandler globalExceptionHandler;

    @Test
    void multipartFileUploadDownload_queryTokenAllowlist_andStorageGuards() throws Exception {
        String teacherToken = login("chung@eduroom.vn", "Teacher123!");
        byte[] pdfContent = "%PDF-1.7 EduRoom Bai Giang Dai So".getBytes(StandardCharsets.UTF_8);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "bai-giang-dai-so.pdf",
                "application/pdf",
                pdfContent
        );

        MvcResult uploadRes = mockMvc.perform(multipart("/api/files/upload")
                        .file(file)
                        .param("folder", "materials/math10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("bai-giang-dai-so.pdf"))
                .andExpect(jsonPath("$.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.sizeBytes").value(pdfContent.length))
                .andReturn();

        String body = uploadRes.getResponse().getContentAsString();
        String storageKey = extractFirst(body, "\"storageKey\":\"([^\"]+)\"");
        assertThat(storageKey).startsWith("materials/math10/");
        assertThat(storageService.exists(storageKey)).isTrue();

        // 1. Tải xuống bằng query param ?token= (không gửi header Authorization) -> 200 OK
        MvcResult queryDownload = mockMvc.perform(get("/api/files/download")
                        .param("key", storageKey)
                        .param("inline", "true")
                        .param("token", teacherToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                .andReturn();
        assertThat(queryDownload.getResponse().getContentAsByteArray()).isEqualTo(pdfContent);
        assertThat(queryDownload.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION))
                .contains("inline")
                .contains("bai-giang-dai-so.pdf");

        // 2. ?token= KHÔNG được phép dùng cho API nghiệp vụ thông thường (ví dụ GET /api/classes)
        mockMvc.perform(get("/api/classes").param("token", teacherToken))
                .andExpect(status().isUnauthorized());

        // 3. Chống path traversal khi tải tệp
        mockMvc.perform(get("/api/files/download")
                        .param("key", "../../pom.xml")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STORAGE_KEY"));

        // 4. Xóa tệp xong tải lại trả 404 NOT_FOUND
        storageService.delete(storageKey);
        assertThat(storageService.exists(storageKey)).isFalse();
        mockMvc.perform(get("/api/files/download")
                        .param("key", storageKey)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isNotFound());

        // 5. S3CompatibleStorageService báo lỗi rõ ràng khi thiếu thông tin xác thực S3
        BackendProperties emptyS3Props = new BackendProperties();
        emptyS3Props.getStorage().setProvider("s3");
        S3CompatibleStorageService unconfiguredS3 = new S3CompatibleStorageService(emptyS3Props);
        assertThatThrownBy(() -> unconfiguredS3.storeBytes(pdfContent, "a.pdf", "application/pdf", "docs"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("S3_CREDENTIALS_MISSING"));

        // 6. GlobalExceptionHandler chuẩn hóa MaxUploadSizeExceededException -> 413 PAYLOAD_TOO_LARGE
        ResponseEntity<GlobalExceptionHandler.ErrorResponse> tooLarge =
                globalExceptionHandler.handleMaxUploadSize(new MaxUploadSizeExceededException(50L * 1024 * 1024));
        assertThat(tooLarge.getStatusCode().value()).isEqualTo(413);
        assertThat(tooLarge.getBody()).isNotNull();
        assertThat(tooLarge.getBody().code()).isEqualTo("PAYLOAD_TOO_LARGE");
    }

    @Test
    void auditDiffs_csvUtf8BomExport_andDevEmailOutbox() throws Exception {
        String adminToken = login("admin@eduroom.vn", "Admin123!");
        String studentToken = login("student01@eduroom.vn", "Student123!");

        // Ghi nhật ký kèm JSON diff oldValue / newValue và organizationId
        auditService.record(
                1L,
                777L,
                "SUBSCRIPTION_UPGRADED",
                "Subscription",
                88L,
                "Nâng cấp gói Trường học",
                Map.of("plan", "STARTER", "storageGb", 5),
                Map.of("plan", "SCHOOL_PRO", "storageGb", 100),
                "203.0.113.42"
        );

        mockMvc.perform(get("/api/audit-logs")
                        .param("organizationId", "777")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("SUBSCRIPTION_UPGRADED"))
                .andExpect(jsonPath("$[0].organizationId").value(777))
                .andExpect(jsonPath("$[0].ipAddress").value("203.0.113.42"))
                .andExpect(jsonPath("$[0].oldValue").exists())
                .andExpect(jsonPath("$[0].newValue").exists());

        // Xuất CSV có UTF-8 BOM (EF BB BF) cho ADMIN
        MvcResult csvRes = mockMvc.perform(get("/api/audit-logs/export")
                        .param("organizationId", "777")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();

        byte[] csvBytes = csvRes.getResponse().getContentAsByteArray();
        assertThat(csvBytes.length).isGreaterThan(3);
        assertThat(csvBytes[0]).isEqualTo((byte) 0xEF);
        assertThat(csvBytes[1]).isEqualTo((byte) 0xBB);
        assertThat(csvBytes[2]).isEqualTo((byte) 0xBF);

        String csvText = new String(csvBytes, StandardCharsets.UTF_8);
        assertThat(csvText)
                .contains("id,createdAt,organizationId,actorName,action,entityType,entityId,ipAddress,details,oldValue,newValue")
                .contains("SUBSCRIPTION_UPGRADED")
                .contains("SCHOOL_PRO")
                .contains("203.0.113.42");

        // Học sinh không được phép xuất CSV kiểm toán -> 403
        mockMvc.perform(get("/api/audit-logs/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        // Dịch vụ Email ở chế độ dev/test lưu vào bộ nhớ đệm outbox
        emailService.sendEmail(
                "student01@eduroom.vn",
                "[EduRoom] Khôi phục mật khẩu",
                "Nhấn vào liên kết để đặt lại mật khẩu: " + properties.getMail().getFrontendBaseUrl() + "/reset"
        );
        List<EmailMessage> outbox = emailService.getRecentDevOutbox();
        assertThat(outbox).isNotEmpty();
        assertThat(outbox.getFirst().to()).isEqualTo("student01@eduroom.vn");
        assertThat(outbox.getFirst().from()).isEqualTo("no-reply@eduroom.vn");
        assertThat(outbox.getFirst().subject()).contains("Khôi phục mật khẩu");
    }

    @Test
    void realtimeWebSocketHub_handshakeAuth_peerRelay_andAuthRateLimit() throws Exception {
        String teacherToken = login("chung@eduroom.vn", "Teacher123!");
        String studentToken = login("student01@eduroom.vn", "Student123!");

        MvcResult weekRes = mockMvc.perform(get("/api/sessions/week")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andReturn();
        long sessionId = Long.parseLong(extractFirst(weekRes.getResponse().getContentAsString(), "\"id\":\"(\\d+)\""));

        // 1. HandshakeInterceptor: xác thực bằng ?token= và ?sessionId=
        MockHttpServletRequest validWsReq = new MockHttpServletRequest("GET", "/ws/classroom");
        validWsReq.setQueryString("sessionId=" + sessionId + "&token=" + teacherToken);
        MockHttpServletResponse validWsResp = new MockHttpServletResponse();
        Map<String, Object> teacherAttrs = new HashMap<>();

        boolean allowed = handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(validWsReq),
                new ServletServerHttpResponse(validWsResp),
                null,
                teacherAttrs
        );
        assertThat(allowed).isTrue();
        assertThat(teacherAttrs.get(ClassroomHandshakeInterceptor.ATTR_SESSION_ID)).isEqualTo(sessionId);
        assertThat(teacherAttrs.get(ClassroomHandshakeInterceptor.ATTR_ROLE)).isEqualTo("TEACHER");

        // Handshake thiếu token -> 401
        MockHttpServletRequest unauthWsReq = new MockHttpServletRequest("GET", "/ws/classroom");
        unauthWsReq.setQueryString("sessionId=" + sessionId);
        MockHttpServletResponse unauthWsResp = new MockHttpServletResponse();
        boolean rejected = handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(unauthWsReq),
                new ServletServerHttpResponse(unauthWsResp),
                null,
                new HashMap<>()
        );
        assertThat(rejected).isFalse();
        assertThat(unauthWsResp.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        // 2. ClassroomRealtimeHub: chuyển tiếp whiteboard-stroke & rtc-offer đích danh
        Long teacherId = (Long) teacherAttrs.get(ClassroomHandshakeInterceptor.ATTR_USER_ID);
        List<String> teacherInbox = new ArrayList<>();
        List<String> studentInbox = new ArrayList<>();
        WebSocketSession teacherWs = stubWebSocketSession("ws-teacher-1", teacherInbox);
        WebSocketSession studentWs = stubWebSocketSession("ws-student-1", studentInbox);

        try {
            realtimeHub.register(501L, teacherWs, teacherId, "chung@eduroom.vn", "TEACHER");
            realtimeHub.register(501L, studentWs, 999L, "student01@eduroom.vn", "STUDENT");

            teacherInbox.clear();
            studentInbox.clear();

            // Giáo viên vẽ nét bảng trắng -> phát tới học sinh trong phòng, không dội ngược lại socket gửi
            realtimeHub.handleClientFrame(teacherWs,
                    "{\"type\":\"whiteboard-stroke\",\"payload\":{\"page\":1,\"points\":[[10,20],[30,40]]}}");
            assertThat(teacherInbox).isEmpty();
            assertThat(studentInbox).hasSize(1);
            assertThat(studentInbox.getFirst()).contains("\"type\":\"whiteboard-stroke\"").contains("\"points\"");

            studentInbox.clear();

            // Học sinh gửi rtc-offer đích danh tới teacherId
            realtimeHub.handleClientFrame(studentWs,
                    "{\"type\":\"rtc-offer\",\"targetUserId\":" + teacherId + ",\"payload\":{\"sdp\":\"v=0...\"}}");
            assertThat(teacherInbox).hasSize(1);
            assertThat(teacherInbox.getFirst()).contains("\"type\":\"rtc-offer\"").contains("\"sdp\":\"v=0...\"");
            assertThat(studentInbox).isEmpty();
        } finally {
            realtimeHub.unregister(teacherWs);
            realtimeHub.unregister(studentWs);
        }

        // 3. Rate limit theo IP riêng (X-Forwarded-For) để không ảnh hưởng ngân sách 127.0.0.1 của các test khác
        int limit = properties.getRateLimit().getAuthRequestsPerMinute();
        String dedicatedIp = "198.51.100.205";
        for (int i = 0; i < limit; i++) {
            mockMvc.perform(post("/api/auth/forgot-password")
                            .header("X-Forwarded-For", dedicatedIp)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"nobody@eduroom.vn\"}"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/auth/forgot-password")
                        .header("X-Forwarded-For", dedicatedIp)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@eduroom.vn\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));

        assertThat(studentToken).isNotBlank();
    }

    private static WebSocketSession stubWebSocketSession(String id, List<String> receivedPayloads) {
        Map<String, Object> attrs = new HashMap<>();
        return (WebSocketSession) Proxy.newProxyInstance(
                WebSocketSession.class.getClassLoader(),
                new Class<?>[]{WebSocketSession.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "isOpen" -> true;
                    case "getAttributes" -> attrs;
                    case "getUri" -> URI.create("ws://localhost:8080/ws/classroom?sessionId=501");
                    case "getHandshakeHeaders" -> new HttpHeaders();
                    case "sendMessage" -> {
                        WebSocketMessage<?> msg = (WebSocketMessage<?>) args[0];
                        if (msg instanceof TextMessage textMessage) {
                            receivedPayloads.add(textMessage.getPayload());
                        }
                        yield null;
                    }
                    case "close" -> null;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> id.hashCode();
                    case "toString" -> "StubWebSocketSession[" + id + "]";
                    default -> null;
                }
        );
    }

    private String login(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"accessToken\":\"([^\"]+)\"");
    }

    private static String extractFirst(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        if (!matcher.find()) {
            throw new AssertionError("Không tìm thấy mẫu " + regex + " trong: " + text);
        }
        return matcher.group(1);
    }
}
