package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.ExamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Thi trực tuyến", description = "Đề thi, lượt làm bài và chấm điểm")
public class ExamController {

    private final ExamService examService;

    public ExamController(ExamService examService) {
        this.examService = examService;
    }

    public record SaveExamRequest(
            Long organizationId,
            Long classId,
            String title,
            String description,
            Integer durationMinutes,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            Integer maxAttempts,
            Boolean shuffleQuestions,
            String status,
            Boolean resultsPublished,
            List<Long> questionIds,
            List<ExamService.ExamQuestionSpec> questions) {
    }

    public record UpdateExamStatusRequest(@NotBlank(message = "Thiếu trạng thái đề thi") String status) {
    }

    public record SaveAnswersRequest(List<ExamService.AnswerInput> answers) {
    }

    public record GradeAttemptRequest(
            Map<Long, Double> essayScores,
            List<ExamService.EssayGradeInput> grades,
            String feedback,
            Boolean publish) {
    }

    @GetMapping("/exams")
    @Operation(summary = "Danh sách đề thi theo lớp/tổ chức")
    public List<ExamService.ExamDto> list(
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) Long organizationId) {
        return examService.list(CurrentUser.require(), classId, organizationId);
    }

    @GetMapping("/exams/{examId}")
    @Operation(summary = "Chi tiết đề thi kèm danh sách câu hỏi")
    public ExamService.ExamDto detail(@PathVariable long examId) {
        return examService.get(examId, CurrentUser.require());
    }

    @PostMapping("/exams")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tạo đề thi mới")
    public ExamService.ExamDto create(@RequestBody SaveExamRequest request) {
        return examService.create(CurrentUser.require(), toCommand(request));
    }

    @PutMapping("/exams/{examId}")
    @Operation(summary = "Cập nhật đề thi")
    public ExamService.ExamDto update(@PathVariable long examId, @RequestBody SaveExamRequest request) {
        return examService.update(examId, CurrentUser.require(), toCommand(request));
    }

    @PatchMapping("/exams/{examId}/status")
    @Operation(summary = "Đổi trạng thái đề thi (DRAFT/PUBLISHED/OPEN/CLOSED/RESULTS_PUBLISHED/ARCHIVED)")
    public ExamService.ExamDto updateStatus(
            @PathVariable long examId,
            @Valid @RequestBody UpdateExamStatusRequest request) {
        return examService.updateStatus(examId, CurrentUser.require(), request.status());
    }

    @DeleteMapping("/exams/{examId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Xóa mềm đề thi")
    public void delete(@PathVariable long examId) {
        examService.delete(examId, CurrentUser.require());
    }

    @PostMapping("/exams/{examId}/attempts")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Bắt đầu (hoặc tiếp tục) lượt làm bài thi")
    public ExamService.ExamAttemptDto startAttempt(@PathVariable long examId) {
        return examService.startAttempt(examId, CurrentUser.require());
    }

    @GetMapping("/exams/{examId}/attempts")
    @Operation(summary = "Danh sách lượt làm bài của đề thi")
    public List<ExamService.ExamAttemptDto> listAttempts(@PathVariable long examId) {
        return examService.listAttempts(examId, CurrentUser.require());
    }

    @GetMapping("/exam-attempts/{attemptId}")
    @Operation(summary = "Chi tiết lượt làm bài")
    public ExamService.ExamAttemptDto attemptDetail(@PathVariable long attemptId) {
        return examService.getAttemptDetail(attemptId, CurrentUser.require());
    }

    @PutMapping("/exam-attempts/{attemptId}/answers")
    @Operation(summary = "Lưu tạm câu trả lời")
    public ExamService.ExamAttemptDto saveAnswers(
            @PathVariable long attemptId,
            @RequestBody SaveAnswersRequest request) {
        return examService.saveAnswers(attemptId, CurrentUser.require(),
                request == null ? List.of() : request.answers());
    }

    @PostMapping("/exam-attempts/{attemptId}/submit")
    @Operation(summary = "Nộp bài thi và tự động chấm các câu trắc nghiệm")
    public ExamService.ExamAttemptDto submitAttempt(
            @PathVariable long attemptId,
            @RequestBody(required = false) SaveAnswersRequest request) {
        return examService.submitAttempt(attemptId, CurrentUser.require(),
                request == null ? null : request.answers());
    }

    @PatchMapping("/exam-attempts/{attemptId}/grade")
    @Operation(summary = "Chấm điểm câu tự luận và công bố kết quả")
    public ExamService.ExamAttemptDto gradeAttempt(
            @PathVariable long attemptId,
            @RequestBody GradeAttemptRequest request) {
        return examService.gradeAttempt(attemptId, CurrentUser.require(),
                new ExamService.GradeAttemptCommand(
                        request.essayScores(), request.grades(), request.feedback(), request.publish()));
    }

    private ExamService.SaveExamCommand toCommand(SaveExamRequest r) {
        return new ExamService.SaveExamCommand(
                r.organizationId(), r.classId(), r.title(), r.description(),
                r.durationMinutes(), r.startsAt(), r.endsAt(), r.maxAttempts(),
                r.shuffleQuestions(), r.status(), r.resultsPublished(),
                r.questionIds(), r.questions());
    }
}
