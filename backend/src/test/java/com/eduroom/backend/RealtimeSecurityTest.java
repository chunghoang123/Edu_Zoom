package com.eduroom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduroom.backend.realtime.ClassroomHandshakeInterceptor;
import com.eduroom.backend.realtime.ClassroomWebSocketHandler;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Kiểm thử bảo mật WebSocket handshake (/ws/classroom) và tải tệp (/api/files/download). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RealtimeSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ClassroomHandshakeInterceptor handshakeInterceptor;

    @Autowired
    private ClassroomWebSocketHandler webSocketHandler;

    @Test
    void websocketHandshake_rejectsUnauthorizedAndAllowsParticipants() throws Exception {
        String teacherToken = registerTeacher("ws.sec.teacher@eduroom.vn");
        String orgId = firstOrgId(teacherToken);
        String classId = createClass(teacherToken, orgId, "Lớp WS Security");

        String studentId = registerStudent("ws.sec.student@eduroom.vn");
        addMember(teacherToken, orgId, "ws.sec.student@eduroom.vn", "STUDENT");
        enroll(teacherToken, classId, studentId);
        String studentToken = login("ws.sec.student@eduroom.vn", "Student123!");

        registerStudent("ws.sec.outsider@eduroom.vn");
        String outsiderToken = login("ws.sec.outsider@eduroom.vn", "Student123!");

        String sessionId = createSession(teacherToken, classId, "Buổi WS", 14);

        // Thiếu sessionId -> 400
        MockHttpServletResponse badResp = runHandshake(null, teacherToken, new HashMap<>());
        assertThat(badResp.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());

        // Thiếu token -> 401
        MockHttpServletResponse unauthResp = runHandshake("sessionId=" + sessionId, null, new HashMap<>());
        assertThat(unauthResp.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        // Token sai -> 401
        MockHttpServletResponse invalidTokenResp = runHandshake(
                "sessionId=" + sessionId + "&token=bad.jwt.token", null, new HashMap<>());
        assertThat(invalidTokenResp.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        // Session không tồn tại -> 404
        MockHttpServletResponse notFoundResp = runHandshake(
                "sessionId=999999&token=" + teacherToken, null, new HashMap<>());
        assertThat(notFoundResp.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());

        // Người ngoài lớp -> 403 FORBIDDEN
        MockHttpServletResponse outsiderResp = runHandshake(
                "sessionId=" + sessionId + "&token=" + outsiderToken, null, new HashMap<>());
        assertThat(outsiderResp.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());

        // Học sinh đã ghi danh -> cho phép handshake
        Map<String, Object> studentAttrs = new HashMap<>();
        MockHttpServletRequest studentReq = new MockHttpServletRequest("GET", "/ws/classroom");
        studentReq.setQueryString("sessionId=" + sessionId + "&token=" + studentToken);
        MockHttpServletResponse studentResp = new MockHttpServletResponse();
        boolean studentAllowed = handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(studentReq),
                new ServletServerHttpResponse(studentResp),
                webSocketHandler,
                studentAttrs);
        assertThat(studentAllowed).isTrue();
        assertThat(studentAttrs.get(ClassroomHandshakeInterceptor.ATTR_SESSION_ID))
                .isEqualTo(Long.parseLong(sessionId));
        assertThat(studentAttrs.get(ClassroomHandshakeInterceptor.ATTR_USER_ID))
                .isEqualTo(Long.parseLong(studentId));

        // Giáo viên chủ lớp (Bearer header) -> cho phép handshake
        Map<String, Object> teacherAttrs = new HashMap<>();
        MockHttpServletRequest teacherReq = new MockHttpServletRequest("GET", "/ws/classroom");
        teacherReq.setQueryString("sessionId=" + sessionId);
        teacherReq.addHeader("Authorization", "Bearer " + teacherToken);
        MockHttpServletResponse teacherResp = new MockHttpServletResponse();
        boolean teacherAllowed = handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(teacherReq),
                new ServletServerHttpResponse(teacherResp),
                webSocketHandler,
                teacherAttrs);
        assertThat(teacherAllowed).isTrue();
        assertThat(teacherAttrs.get(ClassroomHandshakeInterceptor.ATTR_ROLE)).isEqualTo("TEACHER");
    }

    @Test
    void fileDownload_enforcesOwnershipOrgAndSessionAccess() throws Exception {
        String teacherToken = registerTeacher("file.sec.teacher@eduroom.vn");
        String orgId = firstOrgId(teacherToken);
        String classId = createClass(teacherToken, orgId, "Lớp File Security");

        String student1Id = registerStudent("file.sec.s1@eduroom.vn");
        addMember(teacherToken, orgId, "file.sec.s1@eduroom.vn", "STUDENT");
        enroll(teacherToken, classId, student1Id);
        String student1Token = login("file.sec.s1@eduroom.vn", "Student123!");

        String student2Id = registerStudent("file.sec.s2@eduroom.vn");
        addMember(teacherToken, orgId, "file.sec.s2@eduroom.vn", "STUDENT");
        enroll(teacherToken, classId, student2Id);
        String student2Token = login("file.sec.s2@eduroom.vn", "Student123!");

        registerTeacher("file.sec.other.teacher@eduroom.vn");
        String outsiderToken = login("file.sec.other.teacher@eduroom.vn", "Teacher123!");

        // 1. Giáo viên upload học liệu (folder=materials)
        MockMultipartFile matFile = new MockMultipartFile(
                "file", "lecture.txt", "text/plain", "Noi dung bai giang".getBytes(StandardCharsets.UTF_8));
        MvcResult matUpload = mockMvc.perform(multipart("/api/files/upload")
                        .file(matFile)
                        .param("folder", "materials")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isCreated())
                .andReturn();
        String matKey = extractFirst(matUpload.getResponse().getContentAsString(), "\"storageKey\":\"([^\"]+)\"");

        // Cùng tổ chức (student1) tải được học liệu -> 200; ngoài tổ chức (outsider) -> 403
        mockMvc.perform(get("/api/files/download")
                        .param("key", matKey)
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/files/download")
                        .param("key", matKey)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());

        // 2. Học sinh 1 upload bài nộp (folder=submissions)
        MockMultipartFile subFile = new MockMultipartFile(
                "file", "homework.txt", "text/plain", "Bai lam cua S1".getBytes(StandardCharsets.UTF_8));
        MvcResult subUpload = mockMvc.perform(multipart("/api/files/upload")
                        .file(subFile)
                        .param("folder", "submissions")
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isCreated())
                .andReturn();
        String subKey = extractFirst(subUpload.getResponse().getContentAsString(), "\"storageKey\":\"([^\"]+)\"");

        // Chủ sở hữu (student1) và giáo viên cùng tổ chức tải được -> 200; học sinh khác (student2) & outsider -> 403
        mockMvc.perform(get("/api/files/download")
                        .param("key", subKey)
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/files/download")
                        .param("key", subKey)
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/files/download")
                        .param("key", subKey)
                        .header("Authorization", "Bearer " + student2Token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/files/download")
                        .param("key", subKey)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());

        // 3. Snapshot bảng trắng theo sessionId -> thành viên lớp tải được (200), outsider bị chặn (403)
        String sessionId = createSession(teacherToken, classId, "Buổi Snapshot", 15);
        MockMultipartFile snapFile = new MockMultipartFile(
                "file", "board.png", "image/png", new byte[]{1, 2, 3, 4});
        MvcResult snapRes = mockMvc.perform(multipart("/api/sessions/" + sessionId + "/whiteboard/snapshot")
                        .file(snapFile)
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotUrl").exists())
                .andReturn();
        String snapKey = extractFirst(snapRes.getResponse().getContentAsString(), "\"snapshotKey\":\"([^\"]+)\"");

        mockMvc.perform(get("/api/files/download")
                        .param("key", snapKey)
                        .header("Authorization", "Bearer " + student1Token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/files/download")
                        .param("key", snapKey)
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());
    }

    private MockHttpServletResponse runHandshake(String query, String bearerToken, Map<String, Object> attrs) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ws/classroom");
        if (query != null) {
            req.setQueryString(query);
        }
        if (bearerToken != null) {
            req.addHeader("Authorization", "Bearer " + bearerToken);
        }
        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean allowed = handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(req),
                new ServletServerHttpResponse(resp),
                webSocketHandler,
                attrs);
        assertThat(allowed).isFalse();
        return resp;
    }

    private String registerTeacher(String email) throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Teacher123!\","
                                + "\"fullName\":\"Giáo Viên Sec\",\"role\":\"TEACHER\"}"))
                .andExpect(status().isCreated());
        return login(email, "Teacher123!");
    }

    private String registerStudent(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Student123!\","
                                + "\"fullName\":\"Học Sinh Sec\",\"role\":\"STUDENT\",\"dateOfBirth\":\"2008-05-15\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":(\\d+)");
    }

    private String firstOrgId(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/organizations/mine")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":(\\d+)");
    }

    private String createClass(String token, String orgId, String title) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/classes")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"subject\":\"Toán học\","
                                + "\"grade\":\"Lớp Sec\",\"time\":\"08:00 – 09:00\",\"capacity\":30,"
                                + "\"organizationId\":" + orgId + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":\"(\\d+)\"");
    }

    private void addMember(String token, String orgId, String email, String role) throws Exception {
        mockMvc.perform(post("/api/organizations/" + orgId + "/members")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"fullName\":\"Thành viên Sec\","
                                + "\"role\":\"" + role + "\"}"))
                .andExpect(status().isCreated());
    }

    private void enroll(String token, String classId, String studentId) throws Exception {
        mockMvc.perform(post("/api/classes/" + classId + "/enrollments")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentId\":" + studentId + "}"))
                .andExpect(status().isCreated());
    }

    private String createSession(String token, String classId, String title, int day) throws Exception {
        String date = LocalDate.of(2033, 5, day).toString();
        MvcResult result = mockMvc.perform(post("/api/sessions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"classId\":" + classId + ",\"title\":\"" + title + "\","
                                + "\"startsAt\":\"" + date + "T08:00:00\","
                                + "\"endsAt\":\"" + date + "T09:00:00\",\"room\":\"Phòng Sec-" + day + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":(\\d+)");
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
