package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.QuestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/questions")
@Tag(name = "Ngân hàng câu hỏi", description = "CRUD câu hỏi trắc nghiệm và tự luận")
public class QuestionController {

    private final QuestionService questionService;

    public QuestionController(QuestionService questionService) {
        this.questionService = questionService;
    }

    public record SaveQuestionRequest(
            Long organizationId,
            Long classId,
            String subject,
            String grade,
            String topic,
            String type,
            String difficulty,
            String content,
            String prompt,
            List<String> options,
            String correctAnswer,
            List<String> correctAnswers,
            String explanation,
            Double points) {
    }

    @GetMapping
    @Operation(summary = "Danh sách câu hỏi theo lớp/tổ chức/môn/loại")
    public List<QuestionService.QuestionDto> list(
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String subject,
            @RequestParam(required = false) String type) {
        return questionService.list(CurrentUser.require(), classId, organizationId, subject, type);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tạo câu hỏi mới")
    public QuestionService.QuestionDto create(@RequestBody SaveQuestionRequest request) {
        return questionService.create(CurrentUser.require(), toCommand(request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Cập nhật câu hỏi")
    public QuestionService.QuestionDto update(
            @PathVariable long id,
            @RequestBody SaveQuestionRequest request) {
        return questionService.update(id, CurrentUser.require(), toCommand(request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Xóa mềm câu hỏi")
    public void delete(@PathVariable long id) {
        questionService.delete(id, CurrentUser.require());
    }

    private QuestionService.SaveQuestionCommand toCommand(SaveQuestionRequest r) {
        return new QuestionService.SaveQuestionCommand(
                r.organizationId(), r.classId(), r.subject(), r.grade(), r.topic(),
                r.type(), r.difficulty(), r.content(), r.prompt(), r.options(),
                r.correctAnswer(), r.correctAnswers(), r.explanation(), r.points());
    }
}
