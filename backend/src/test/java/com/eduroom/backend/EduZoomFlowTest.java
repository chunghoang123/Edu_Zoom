package com.eduroom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduroom.backend.config.BackendProperties;
import com.eduroom.backend.security.AppUserPrincipal;
import com.eduroom.backend.service.AgoraService;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

/** Luồng tích hợp EduZoom: cấp Agora video-token, refresh token, và cổng ghi hình start/stop. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EduZoomFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void videoToken_onlyParticipantsCanGet_andRejectsEndedSession() throws Exception {
        String teacherToken = registerTeacher("zoom.token.teacher@eduroom.vn");
        String orgId = firstOrgId(teacherToken);
        String classId = createClass(teacherToken, orgId, "Lớp EduZoom Token");

        String studentId = registerStudent("zoom.token.student@eduroom.vn", "2008-03-15");
        addMember(teacherToken, orgId, "zoom.token.student@eduroom.vn", "STUDENT");
        enroll(teacherToken, classId, studentId);
        String studentToken = login("zoom.token.student@eduroom.vn", "Student123!");

        registerStudent("zoom.token.outsider@eduroom.vn", "2008-04-15");
        String outsiderToken = login("zoom.token.outsider@eduroom.vn", "Student123!");

        String sessionId = createSession(teacherToken, classId, "Buổi Video Token", 10);
        String expectedChannel = "eduroom-session-" + sessionId;

        // Giáo viên lấy token lần đầu -> tạo agoraChannelName trên session
        mockMvc.perform(post("/api/sessions/" + sessionId + "/video-token")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(Long.parseLong(sessionId)))
                .andExpect(jsonPath("$.channelName").value(expectedChannel))
                .andExpect(jsonPath("$.token").value(not(emptyOrNullString())))
                .andExpect(jsonPath("$.appId").value(not(emptyOrNullString())))
                .andExpect(jsonPath("$.expireAt").value(greaterThan(0)));

        // Học sinh đã ghi danh lấy token (và có thể gọi lại để refresh token) -> 200
        mockMvc.perform(post("/api/sessions/" + sessionId + "/video-token")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.channelName").value(expectedChannel))
                .andExpect(jsonPath("$.token").value(not(emptyOrNullString())));

        // Người ngoài lớp -> 403
        mockMvc.perform(post("/api/sessions/" + sessionId + "/video-token")
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());

        // Bắt đầu rồi kết thúc buổi học -> không cấp token nữa (409 INVALID_STATE)
        mockMvc.perform(post("/api/sessions/" + sessionId + "/start")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recording\":false}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/sessions/" + sessionId + "/end")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/sessions/" + sessionId + "/video-token")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
    }

    @Test
    void recordingStartStop_enforcesOwner_liveState_guardianConsent_andOrgFlag() throws Exception {
        String teacherToken = registerTeacher("zoom.rec.teacher@eduroom.vn");
        String orgId = firstOrgId(teacherToken);
        String classId = createClass(teacherToken, orgId, "Lớp EduZoom Recording");

        // Học sinh dưới 16 tuổi cần guardian consent
        String minorDob = LocalDate.now().minusYears(12).toString();
        String minorId = registerStudent("zoom.rec.minor@eduroom.vn", minorDob);
        addMember(teacherToken, orgId, "zoom.rec.minor@eduroom.vn", "STUDENT");
        enroll(teacherToken, classId, minorId);
        String minorToken = login("zoom.rec.minor@eduroom.vn", "Student123!");

        String sessionId = createSession(teacherToken, classId, "Buổi Ghi Hình", 11);

        // Chưa LIVE -> không thể start recording
        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/start")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));

        // Bắt đầu buổi học ở chế độ không ghi hình
        mockMvc.perform(post("/api/sessions/" + sessionId + "/start")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recording\":false}"))
                .andExpect(status().isOk());

        // Học sinh không phải chủ lớp -> 403
        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/start")
                        .header("Authorization", "Bearer " + minorToken))
                .andExpect(status().isForbidden());

        // Chưa có consent của học sinh <16 -> 400 CONSENT_REQUIRED
        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/start")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));

        // Học sinh <16 tự consent -> bị chặn GUARDIAN_CONSENT_REQUIRED
        mockMvc.perform(post("/api/consents")
                        .header("Authorization", "Bearer " + minorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"RECORDING\",\"granted\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GUARDIAN_CONSENT_REQUIRED"));

        // Org-ADMIN ghi nhận đồng thuận người giám hộ cho học sinh <16 -> mở cổng ghi hình
        mockMvc.perform(post("/api/consents")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectUserId\":" + minorId + ",\"purpose\":\"RECORDING\","
                                + "\"granted\":true,\"givenBy\":\"GUARDIAN\","
                                + "\"guardianName\":\"Phụ huynh B\",\"guardianRelation\":\"Bố\","
                                + "\"guardianContact\":\"0901234567\",\"childAssent\":true}"))
                .andExpect(status().isCreated());

        // Bắt đầu ghi hình -> 200 & state recording=true, recordingId/recordingStatus được lưu
        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/start")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/sessions/" + sessionId + "/state")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.recording").value(true))
                .andExpect(jsonPath("$.session.recordingId").value(not(emptyOrNullString())))
                .andExpect(jsonPath("$.session.recordingStatus").value("RECORDING_DEV"));

        // Dừng ghi hình -> 200 & state recording=false, recordingStatus=STOPPED
        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/stop")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/sessions/" + sessionId + "/state")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.recording").value(false))
                .andExpect(jsonPath("$.session.recordingStatus").value("STOPPED"));

        // Tổ chức tắt allowRecording -> 400 RECORDING_DISABLED_BY_ORG
        mockMvc.perform(patch("/api/organizations/" + orgId + "/settings")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"allowRecording\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/start")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RECORDING_DISABLED_BY_ORG"));
    }

    @Test
    void agoraAccessToken2_builds007ZlibTokenWhenCertificateConfigured() throws Exception {
        BackendProperties customProps = new BackendProperties();
        customProps.getAgora().setAppId("32740cef66e84119b01c70b562188b8e");
        customProps.getAgora().setAppCertificate("5cf8a1b2c3d4e5f60718293a4b5c6d7e");
        customProps.getAgora().setTokenTtlSeconds(1800);
        customProps.getJwt().setSecret("eduroom-test-jwt-secret-at-least-32-chars-long");

        AgoraService svc = new AgoraService(customProps, new ObjectMapper(), new org.springframework.mock.env.MockEnvironment());
        AgoraService.AgoraTokenDto dto = svc.createToken(
                42L,
                "eduroom-session-42",
                new AppUserPrincipal(7L, "t@eduroom.vn", List.of("TEACHER")));

        // AccessToken2 chuẩn: "007" + base64(zlib(signature + msg)); appId nằm trong msg đã nén, không nối trần phía sau "007".
        assertThat(dto.token()).startsWith("007");
        String encodedBody = dto.token().substring(3);
        byte[] compressed = Base64.getDecoder().decode(encodedBody);
        Inflater inflater = new Inflater();
        inflater.setInput(compressed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[256];
        while (!inflater.finished()) {
            out.write(buf, 0, inflater.inflate(buf));
        }
        inflater.end();
        assertThat(out.toByteArray().length).isGreaterThan(32);
        assertThat(new String(out.toByteArray(), java.nio.charset.StandardCharsets.ISO_8859_1))
                .contains("32740cef66e84119b01c70b562188b8e");
    }

    @Test
    void whiteboardGetAndPut_enforcesAccessAndDrawPermission() throws Exception {
        String teacherToken = registerTeacher("zoom.wb.teacher@eduroom.vn");
        String orgId = firstOrgId(teacherToken);
        String classId = createClass(teacherToken, orgId, "Lớp Whiteboard");

        String studentId = registerStudent("zoom.wb.student@eduroom.vn", "2008-05-10");
        addMember(teacherToken, orgId, "zoom.wb.student@eduroom.vn", "STUDENT");
        enroll(teacherToken, classId, studentId);
        String studentToken = login("zoom.wb.student@eduroom.vn", "Student123!");

        registerStudent("zoom.wb.outsider@eduroom.vn", "2008-06-10");
        String outsiderToken = login("zoom.wb.outsider@eduroom.vn", "Student123!");

        String sessionId = createSession(teacherToken, classId, "Buổi Whiteboard", 12);

        // Mặc định GET trả về state rỗng cho thành viên
        mockMvc.perform(get("/api/sessions/" + sessionId + "/whiteboard")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagesJson").value("[]"))
                .andExpect(jsonPath("$.allowStudentDraw").value(false));

        // Người ngoài -> 403
        mockMvc.perform(get("/api/sessions/" + sessionId + "/whiteboard")
                        .header("Authorization", "Bearer " + outsiderToken))
                .andExpect(status().isForbidden());

        // Học sinh PUT khi allowStudentDraw=false -> 403
        mockMvc.perform(put("/api/sessions/" + sessionId + "/whiteboard")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pagesJson\":\"[[1]]\",\"currentPage\":0}"))
                .andExpect(status().isForbidden());

        // Giáo viên lưu bảng trắng và bật allowStudentDraw=true -> 200
        mockMvc.perform(put("/api/sessions/" + sessionId + "/whiteboard")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pagesJson\":\"[{\\\"strokes\\\":[]}]\",\"currentPage\":1,\"allowStudentDraw\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPage").value(1))
                .andExpect(jsonPath("$.allowStudentDraw").value(true));

        // Học sinh giờ có thể PUT -> 200
        mockMvc.perform(put("/api/sessions/" + sessionId + "/whiteboard")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pagesJson\":\"[{\\\"strokes\\\":[1]}]\",\"currentPage\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagesJson").value("[{\"strokes\":[1]}]"));
    }

    private String registerTeacher(String email) throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Teacher123!\","
                                + "\"fullName\":\"Giáo Viên Zoom\",\"role\":\"TEACHER\"}"))
                .andExpect(status().isCreated());
        return login(email, "Teacher123!");
    }

    private String registerStudent(String email, String dateOfBirth) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Student123!\","
                                + "\"fullName\":\"Học Sinh Zoom\",\"role\":\"STUDENT\","
                                + "\"dateOfBirth\":\"" + dateOfBirth + "\"}"))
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
                                + "\"grade\":\"Lớp Zoom\",\"time\":\"08:00 – 09:00\",\"capacity\":30,"
                                + "\"organizationId\":" + orgId + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":\"(\\d+)\"");
    }

    private void addMember(String token, String orgId, String email, String role) throws Exception {
        mockMvc.perform(post("/api/organizations/" + orgId + "/members")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"fullName\":\"Thành viên Zoom\","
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
        String date = LocalDate.of(2033, 4, day).toString();
        MvcResult result = mockMvc.perform(post("/api/sessions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"classId\":" + classId + ",\"title\":\"" + title + "\","
                                + "\"startsAt\":\"" + date + "T08:00:00\","
                                + "\"endsAt\":\"" + date + "T09:00:00\",\"room\":\"Phòng Zoom-" + day + "\"}"))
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
