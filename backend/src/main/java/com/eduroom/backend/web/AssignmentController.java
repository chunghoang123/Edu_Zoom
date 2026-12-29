package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.AssignmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/assignments")
@Tag(name = "Bài tập", description = "Giao bài, nộp bài và chấm điểm")
public class AssignmentController {

    private final AssignmentService assignmentService;

    public AssignmentController(AssignmentService assignmentService) {
        this.assignmentService = assignmentService;
    }

    public record CreateAssignmentRequest(
            @NotNull(message = "Thiếu classId") Long classId,
            @NotBlank(message = "Tiêu đề bài tập không được để trống") String title,
            String type,
            String description,
            @NotNull(message = "Thiếu hạn nộp") LocalDateTime dueAt,
            @DecimalMin(value = "0.1", message = "Điểm tối đa phải lớn hơn 0")
            @DecimalMax(value = "1000", message = "Điểm tối đa không vượt quá 1000") Double maxScore) {
    }

    public record SubmitRequest(@NotBlank(message = "Nội dung bài nộp không được để trống") String content) {
    }

    public record GradeRequest(
            @NotNull(message = "Thiếu điểm số") @DecimalMin(value = "0.0", message = "Điểm tối thiểu là 0")
            Double score,
            String feedback) {
    }

    public record PublishGradesRequest(@NotNull(message = "Thiếu trạng thái công bố") Boolean published) {
    }

    @GetMapping
    @Operation(summary = "Danh sách bài tập (lọc theo từ khóa/trạng thái grading|open|closed)")
    public List<AssignmentService.AssignmentDto> list(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(required = false) String status) {
        return assignmentService.list(CurrentUser.require(), q != null ? q : search, status);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Chi tiết một bài tập")
    public AssignmentService.AssignmentDto get(@PathVariable long id) {
        return assignmentService.get(CurrentUser.require(), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tạo bài tập mới cho lớp")
    public AssignmentService.AssignmentDto create(@Valid @RequestBody CreateAssignmentRequest request) {
        return assignmentService.create(CurrentUser.require(), new AssignmentService.CreateAssignmentCommand(
                request.classId(), request.title(), request.type(), request.description(), request.dueAt(),
                request.maxScore()));
    }

    @PostMapping("/{id}/submissions")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Nộp bài (học sinh trong lớp)")
    public AssignmentService.SubmissionDto submit(@PathVariable long id, @Valid @RequestBody SubmitRequest request) {
        return assignmentService.submit(id, CurrentUser.require(), request.content());
    }

    @PostMapping(value = "/{id}/submissions/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Nộp bài kèm tệp nhị phân (học sinh trong lớp)")
    public AssignmentService.SubmissionDto submitFile(
            @PathVariable long id,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "content", required = false, defaultValue = "") String content) {
        return assignmentService.submitFile(id, CurrentUser.require(), file, content);
    }

    @GetMapping("/submissions/{submissionId}/download")
    @Operation(summary = "Tải xuống tệp đính kèm của bài nộp")
    public ResponseEntity<Resource> downloadSubmission(
            @PathVariable long submissionId,
            @RequestParam(value = "inline", defaultValue = "false") boolean inline) {
        AssignmentService.SubmissionDownload payload = assignmentService.loadSubmissionFile(submissionId, CurrentUser.require());
        ContentDisposition disposition = ContentDisposition.builder(inline ? "inline" : "attachment")
                .filename(payload.fileName(), StandardCharsets.UTF_8)
                .build();
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, payload.contentType())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        try {
            long len = payload.resource().contentLength();
            if (len >= 0) {
                builder.contentLength(len);
            }
        } catch (IOException ignored) {
        }
        return builder.body(payload.resource());
    }

    @GetMapping("/{id}/submissions")
    @Operation(summary = "Danh sách bài nộp (giáo viên của lớp; học sinh chỉ thấy bài của mình)")
    public List<AssignmentService.SubmissionDto> submissions(@PathVariable long id) {
        return assignmentService.submissions(id, CurrentUser.require());
    }

    @PatchMapping("/submissions/{submissionId}/grade")
    @Operation(summary = "Chấm điểm một bài nộp (0 đến điểm tối đa của bài)")
    public AssignmentService.SubmissionDto grade(@PathVariable long submissionId,
                                                 @Valid @RequestBody GradeRequest request) {
        return assignmentService.grade(submissionId, CurrentUser.require(), request.score(), request.feedback());
    }

    @PatchMapping("/{id}/publish")
    @Operation(summary = "Công bố/ẩn điểm cho học sinh (FR-LMS-04)")
    public AssignmentService.AssignmentDto publish(@PathVariable long id,
                                                   @Valid @RequestBody PublishGradesRequest request) {
        return assignmentService.publishGrades(id, CurrentUser.require(), request.published());
    }
}
