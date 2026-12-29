package com.eduroom.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduroom.backend.domain.Consent;
import com.eduroom.backend.domain.ExamAttempt;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.mail.EmailService;
import com.eduroom.backend.repository.ConsentRepository;
import com.eduroom.backend.repository.ExamAttemptRepository;
import com.eduroom.backend.repository.OrganizationRepository;
import com.eduroom.backend.repository.UserRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Kiểm thử các bản vá cứng hóa (hardening): token bị khóa phải bị từ chối ngay,
 * consent khác tổ chức không mở được ghi hình, webhook ký không hợp lệ bị chặn,
 * sandbox-confirm bắt buộc khai báo success, gói hết hạn ở chế độ chỉ đọc,
 * reset mật khẩu gửi email, upload loại file nguy hiểm bị chặn, thi xáo trộn bền theo lượt.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HardeningFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ConsentRepository consentRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private ExamAttemptRepository examAttemptRepository;

    @Autowired
    private EmailService emailService;

    @Test
    void disabledAccount_accessTokenRejectedImmediately() throws Exception {
        String email = "hardening.disabled@test.vn";
        registerTeacher(email);
        String token = login(email, "Teacher123!");

        mockMvc.perform(get("/api/classes").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        User user = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).orElseThrow();
        user.setEnabled(false);
        userRepository.save(user);

        mockMvc.perform(get("/api/classes").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void crossOrgConsent_doesNotUnlockRecording() throws Exception {
        registerTeacher("hardening.rec.teacher@test.vn");
        String teacherToken = login("hardening.rec.teacher@test.vn", "Teacher123!");
        String orgId = firstOrgId(teacherToken);
        String classId = createClass(teacherToken, orgId, "Lớp Hardening Recording");

        String minorDob = LocalDate.now().minusYears(12).toString();
        String studentId = registerStudent("hardening.rec.minor@test.vn", minorDob);
        addMember(teacherToken, orgId, "hardening.rec.minor@test.vn", "STUDENT");
        enroll(teacherToken, classId, studentId);

        // Consent hợp lệ nhưng thuộc TỔ CHỨC KHÁC (tạo qua DB vì API không cho ghi chéo tổ chức)
        registerTeacher("hardening.rec.other@test.vn");
        String otherTeacherToken = login("hardening.rec.other@test.vn", "Teacher123!");
        Organization otherOrg = organizationRepository.findById(Long.parseLong(firstOrgId(otherTeacherToken)))
                .orElseThrow();
        User student = userRepository.findById(Long.parseLong(studentId)).orElseThrow();
        Consent foreign = new Consent();
        foreign.setUser(student);
        foreign.setPurpose("RECORDING");
        foreign.setGranted(true);
        foreign.setDecidedAt(LocalDateTime.now());
        foreign.setOrganization(otherOrg);
        foreign.setGivenBy(Consent.GivenBy.GUARDIAN);
        foreign.setChildAssent(true);
        foreign.setStatus(Consent.ConsentStatus.VALID);
        consentRepository.save(foreign);

        String sessionId = createSession(teacherToken, classId, "Buổi Hardening", 21);
        mockMvc.perform(post("/api/sessions/" + sessionId + "/start")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recording\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/sessions/" + sessionId + "/recording/start")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
    }

    @Test
    void paymentWebhook_unsignedRealProvider_rejected() throws Exception {
        mockMvc.perform(post("/api/payments/webhook/VNPAY")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":1,\"status\":\"SUCCEEDED\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("WEBHOOK_NOT_CONFIGURED"));
    }

    @Test
    void sandboxConfirm_requiresExplicitSuccess() throws Exception {
        // Dùng tổ chức riêng của giáo viên mới đăng ký để không làm bẩn dữ liệu dùng chung với các test khác.
        registerTeacher("hardening.bill.sandbox@test.vn");
        String adminToken = login("hardening.bill.sandbox@test.vn", "Teacher123!");
        String orgId = firstOrgId(adminToken);

        MvcResult checkout = mockMvc.perform(post("/api/organizations/" + orgId + "/subscription/checkout")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"PRO\",\"billingCycle\":\"MONTHLY\",\"provider\":\"SANDBOX\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String paymentId = extractFirst(checkout.getResponse().getContentAsString(), "\"id\":(\\d+)");

        mockMvc.perform(post("/api/payments/" + paymentId + "/sandbox-confirm")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SUCCESS_REQUIRED"));
    }

    @Test
    void subscriptionPastExpiry_reportsReadOnly() throws Exception {
        registerTeacher("hardening.bill.expiry@test.vn");
        String adminToken = login("hardening.bill.expiry@test.vn", "Teacher123!");
        String orgId = firstOrgId(adminToken);

        mockMvc.perform(post("/api/organizations/" + orgId + "/subscription/activate")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"PRO\",\"expiresAt\":\"2020-01-01T00:00:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"))
                .andExpect(jsonPath("$.readOnlyMode").value(true));
    }

    @Test
    void forgotPassword_sendsResetEmailToOutbox() throws Exception {
        registerTeacher("hardening.reset@test.vn");

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"hardening.reset@test.vn\"}"))
                .andExpect(status().isOk());

        assertThat(emailService.getRecentDevOutbox()).anyMatch(mail ->
                mail.to().equals("hardening.reset@test.vn")
                        && mail.textBody().contains("resetToken="));
    }

    @Test
    void fileUpload_executableExtension_rejected() throws Exception {
        String token = login("chung@eduroom.vn", "Teacher123!");
        MockMultipartFile exe = new MockMultipartFile(
                "file", "evil.exe", "application/octet-stream", new byte[] {1, 2, 3});

        mockMvc.perform(multipart("/api/files/upload").file(exe)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILE_TYPE_NOT_ALLOWED"));
    }

    @Test
    void conversationMarkRead_endpointClearsUnread() throws Exception {
        String token = login("chung@eduroom.vn", "Teacher123!");
        MvcResult threads = mockMvc.perform(get("/api/conversations")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String threadId = extractFirst(threads.getResponse().getContentAsString(), "\"id\":\"(\\d+)\"");

        mockMvc.perform(patch("/api/conversations/" + threadId + "/read")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value(0));
    }

    @Test
    void examCreate_organizationIdMismatch_classOrgRejected() throws Exception {
        String teacherToken = login("chung@eduroom.vn", "Teacher123!");
        String classId = firstClassId(teacherToken);

        mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"organizationId":999999,"classId":%s,"title":"Đề lệch tổ chức",
                                 "durationMinutes":30,"status":"DRAFT","questionIds":[]}
                                """.formatted(classId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ORGANIZATION_MISMATCH"));
    }

    @Test
    void examShuffle_orderPersistedPerAttempt_andSaveAfterExpiryRejected() throws Exception {
        String teacherToken = login("chung@eduroom.vn", "Teacher123!");
        String studentToken = login("student01@eduroom.vn", "Student123!");
        String classId = firstClassId(teacherToken);

        List<Long> questionIds = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            MvcResult q = mockMvc.perform(post("/api/questions")
                            .header("Authorization", "Bearer " + teacherToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"classId":%s,"type":"SINGLE_CHOICE","content":"Hardening Q%d?",
                                     "options":["A","B"],"correctAnswer":"A","points":1}
                                    """.formatted(classId, i)))
                    .andExpect(status().isCreated())
                    .andReturn();
            questionIds.add(Long.parseLong(extractFirst(q.getResponse().getContentAsString(), "\"id\":(\\d+)")));
        }

        MvcResult examRes = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"classId":%s,"title":"Đề xáo trộn hardening","durationMinutes":30,
                                 "status":"OPEN","shuffleQuestions":true,"questionIds":%s}
                                """.formatted(classId, questionIds)))
                .andExpect(status().isCreated())
                .andReturn();
        String examId = extractFirst(examRes.getResponse().getContentAsString(), "\"id\":(\\d+)");

        MvcResult attemptRes = mockMvc.perform(post("/api/exams/" + examId + "/attempts")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isCreated())
                .andReturn();
        List<String> firstOrder = extractQuestionOrder(attemptRes.getResponse().getContentAsString());
        assertThat(firstOrder).containsExactlyInAnyOrderElementsOf(
                questionIds.stream().map(String::valueOf).toList());
        String attemptId = extractFirst(attemptRes.getResponse().getContentAsString(), "\"id\":(\\d+)");

        MvcResult againRes = mockMvc.perform(get("/api/exam-attempts/" + attemptId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(extractQuestionOrder(againRes.getResponse().getContentAsString())).containsExactlyElementsOf(firstOrder);

        ExamAttempt attempt = examAttemptRepository.findById(Long.parseLong(attemptId)).orElseThrow();
        attempt.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        examAttemptRepository.save(attempt);

        mockMvc.perform(put("/api/exam-attempts/" + attemptId + "/answers")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[{\"questionId\":" + questionIds.get(0) + ",\"answer\":\"A\"}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_EXPIRED"));
    }

    // ------------------------------------------------------------------ helpers

    private List<String> extractQuestionOrder(String json) {
        List<String> ids = new ArrayList<>();
        Matcher matcher = Pattern.compile("\"questionId\":(\\d+)").matcher(json);
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    private String firstClassId(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/classes").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":\"(\\d+)\"");
    }

    private String registerTeacher(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Teacher123!\","
                                + "\"fullName\":\"Giáo Viên Hardening\",\"role\":\"TEACHER\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":(\\d+)");
    }

    private String registerStudent(String email, String dateOfBirth) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Student123!\","
                                + "\"fullName\":\"Học Sinh Hardening\",\"role\":\"STUDENT\","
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
                                + "\"grade\":\"Lớp Hardening\",\"time\":\"08:00 – 09:00\",\"capacity\":30,"
                                + "\"organizationId\":" + orgId + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return extractFirst(result.getResponse().getContentAsString(), "\"id\":\"(\\d+)\"");
    }

    private void addMember(String token, String orgId, String email, String role) throws Exception {
        mockMvc.perform(post("/api/organizations/" + orgId + "/members")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"fullName\":\"Thành viên Hardening\","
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
                                + "\"endsAt\":\"" + date + "T09:00:00\",\"room\":\"Phòng Hardening-" + day + "\"}"))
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
