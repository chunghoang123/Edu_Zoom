package com.eduroom.backend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NewModulesFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void parentLink_subject_planPayment_and_adminUsers_flowsWork() throws Exception {
        String adminToken = login("admin@eduroom.vn", "Admin123!");
        String teacherToken = login("chung@eduroom.vn", "Teacher123!");
        String studentToken = login("student01@eduroom.vn", "Student123!");

        // 1. ParentLink: teacher (acting as parent) requests link to student01, student01 approves
        MvcResult linkRes = mockMvc.perform(post("/api/parent-links")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentEmail\":\"student01@eduroom.vn\",\"relation\":\"PHỤ HUYNH\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        long linkId = extractLongField(linkRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(patch("/api/parent-links/" + linkId)
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mockMvc.perform(get("/api/parent-links/mine")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(Matchers.hasItem((int) linkId)));

        mockMvc.perform(delete("/api/parent-links/" + linkId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isNoContent());

        // 2. Subject CRUD under teacher's org
        MvcResult orgsRes = mockMvc.perform(get("/api/organizations/mine")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andReturn();
        long orgId = extractLongField(orgsRes.getResponse().getContentAsString(), "id");

        MvcResult subjectRes = mockMvc.perform(post("/api/organizations/" + orgId + "/subjects")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tin học ứng dụng\",\"gradeLevel\":\"Khối 10\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Tin học ứng dụng"))
                .andReturn();
        long subjectId = extractLongField(subjectRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(put("/api/subjects/" + subjectId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Tin học 10 nâng cao\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Tin học 10 nâng cao"));

        // 3. Plans & Subscription Checkout & Sandbox Confirm
        mockMvc.perform(get("/api/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code").value(Matchers.hasItems("FREE", "PRO", "ENTERPRISE")));

        mockMvc.perform(get("/api/organizations/" + orgId + "/subscription")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.planCode").value("FREE"));

        MvcResult checkoutRes = mockMvc.perform(post("/api/organizations/" + orgId + "/subscription/checkout")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planCode\":\"PRO\",\"billingCycle\":\"MONTHLY\",\"provider\":\"SANDBOX\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        long paymentId = extractLongField(checkoutRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(post("/api/payments/" + paymentId + "/sandbox-confirm")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"success\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        mockMvc.perform(get("/api/organizations/" + orgId + "/subscription")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.planCode").value("PRO"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // 4. Admin users (student forbidden, admin allowed)
        mockMvc.perform(get("/api/admin/users")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        MvcResult usersRes = mockMvc.perform(get("/api/admin/users")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].email").exists())
                .andReturn();
        long firstUserId = extractLongField(usersRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(patch("/api/admin/users/" + firstUserId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"0901234567\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("0901234567"));
    }

    @Test
    void examFlow_and_binaryMaterialAndSubmissionUploadDownload_work() throws Exception {
        String teacherToken = login("chung@eduroom.vn", "Teacher123!");
        String studentToken = login("student01@eduroom.vn", "Student123!");

        MvcResult classesRes = mockMvc.perform(get("/api/classes")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andReturn();
        long classId = Long.parseLong(extractStringField(classesRes.getResponse().getContentAsString(), "id"));

        // 1. Question bank + Exam + Attempt + Auto/Essay grading
        MvcResult q1Res = mockMvc.perform(post("/api/questions")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "classId": %d,
                                  "type": "SINGLE_CHOICE",
                                  "content": "2 + 2 = ?",
                                  "options": ["3", "4", "5"],
                                  "correctAnswer": "4",
                                  "points": 2
                                }
                                """.formatted(classId)))
                .andExpect(status().isCreated())
                .andReturn();
        long q1Id = extractLongField(q1Res.getResponse().getContentAsString(), "id");

        MvcResult q2Res = mockMvc.perform(post("/api/questions")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "classId": %d,
                                  "type": "ESSAY",
                                  "content": "Giải thích định lý Pytago",
                                  "points": 3
                                }
                                """.formatted(classId)))
                .andExpect(status().isCreated())
                .andReturn();
        long q2Id = extractLongField(q2Res.getResponse().getContentAsString(), "id");

        MvcResult examRes = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "classId": %d,
                                  "title": "Kiểm tra giữa kỳ",
                                  "durationMinutes": 30,
                                  "status": "OPEN",
                                  "questionIds": [%d, %d]
                                }
                                """.formatted(classId, q1Id, q2Id)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalPoints").value(5.0))
                .andReturn();
        long examId = extractLongField(examRes.getResponse().getContentAsString(), "id");

        // Student views exam: correctAnswer must be hidden
        mockMvc.perform(get("/api/exams/" + examId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[0].correctAnswer").value(Matchers.nullValue()));

        // Student starts & submits attempt
        MvcResult attemptRes = mockMvc.perform(post("/api/exams/" + examId + "/attempts")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andReturn();
        long attemptId = extractLongField(attemptRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(put("/api/exam-attempts/" + attemptId + "/answers")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"answers":[{"questionId":%d,"answer":"4"},{"questionId":%d,"textAnswer":"a^2 + b^2 = c^2"}]}
                                """.formatted(q1Id, q2Id)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/exam-attempts/" + attemptId + "/submit")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        // Teacher grades essay and publishes
        mockMvc.perform(patch("/api/exam-attempts/" + attemptId + "/grade")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"essayScores":{"%d":3.0},"feedback":"Tốt","publish":true}
                                """.formatted(q2Id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalScore").value(5.0))
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        mockMvc.perform(get("/api/exam-attempts/" + attemptId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalScore").value(5.0));

        // 2. Material binary upload & download
        byte[] pdfBytes = "%PDF-1.4 sample content".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile materialFile = new MockMultipartFile(
                "file", "tai-lieu.pdf", "application/pdf", pdfBytes);
        MvcResult matRes = mockMvc.perform(multipart("/api/materials/upload")
                        .file(materialFile)
                        .param("classId", String.valueOf(classId))
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("pdf"))
                .andExpect(jsonPath("$.storageKey").isNotEmpty())
                .andReturn();
        String matId = extractStringField(matRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(get("/api/materials/" + matId + "/download")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(content().bytes(pdfBytes));

        // 3. Assignment submission binary upload & download (create a fresh open assignment)
        MvcResult assignRes = mockMvc.perform(post("/api/assignments")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "classId": %d,
                                  "title": "Bài tập nộp tệp",
                                  "type": "Bài tập",
                                  "dueAt": "2027-12-31T23:59:00",
                                  "maxScore": 10.0
                                }
                                """.formatted(classId)))
                .andExpect(status().isCreated())
                .andReturn();
        String assignId = extractStringField(assignRes.getResponse().getContentAsString(), "id");

        byte[] subBytes = "Bai lam cua student01".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile subFile = new MockMultipartFile(
                "file", "bai-lam.txt", "text/plain", subBytes);
        MvcResult subRes = mockMvc.perform(multipart("/api/assignments/" + assignId + "/submissions/upload")
                        .file(subFile)
                        .param("content", "Em nộp bài đính kèm")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("bai-lam.txt"))
                .andReturn();
        long subId = extractLongField(subRes.getResponse().getContentAsString(), "id");

        mockMvc.perform(get("/api/assignments/submissions/" + subId + "/download")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(content().bytes(subBytes));
    }

    private String login(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return extractStringField(result.getResponse().getContentAsString(), "accessToken");
    }

    private static String extractStringField(String json, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("Missing string field '" + field + "' in: " + json);
        }
        return matcher.group(1);
    }

    private static long extractLongField(String json, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*(\\d+)").matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("Missing numeric field '" + field + "' in: " + json);
        }
        return Long.parseLong(matcher.group(1));
    }
}
