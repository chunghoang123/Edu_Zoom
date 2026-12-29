package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.SubjectService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Môn học", description = "Danh mục môn học theo tổ chức")
public class SubjectController {

    private final SubjectService subjectService;

    public SubjectController(SubjectService subjectService) {
        this.subjectService = subjectService;
    }

    public record CreateSubjectRequest(
            String code,
            @NotBlank(message = "Tên môn học không được để trống") String name,
            String gradeLevel,
            String grade,
            String description,
            Boolean active) {
    }

    public record UpdateSubjectRequest(
            String code,
            String name,
            String gradeLevel,
            String grade,
            String description,
            Boolean active) {
    }

    @GetMapping("/organizations/{orgId}/subjects")
    @Operation(summary = "Danh sách môn học của tổ chức")
    public List<SubjectService.SubjectDto> listByOrg(@PathVariable long orgId) {
        return subjectService.listByOrg(orgId, CurrentUser.require());
    }

    @PostMapping("/organizations/{orgId}/subjects")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tạo môn học mới trong tổ chức")
    public SubjectService.SubjectDto create(
            @PathVariable long orgId,
            @Valid @RequestBody CreateSubjectRequest request) {
        return subjectService.create(orgId, CurrentUser.require(), new SubjectService.CreateSubjectCommand(
                request.code(),
                request.name(),
                request.gradeLevel(),
                request.grade(),
                request.description(),
                request.active()
        ));
    }

    @RequestMapping(value = {"/subjects/{subjectId}", "/organizations/subjects/{subjectId}"},
            method = {RequestMethod.PUT, RequestMethod.PATCH})
    @Operation(summary = "Cập nhật môn học")
    public SubjectService.SubjectDto update(
            @PathVariable long subjectId,
            @RequestBody UpdateSubjectRequest request) {
        return subjectService.update(subjectId, CurrentUser.require(), new SubjectService.UpdateSubjectCommand(
                request.code(),
                request.name(),
                request.gradeLevel(),
                request.grade(),
                request.description(),
                request.active()
        ));
    }

    @DeleteMapping({"/subjects/{subjectId}", "/organizations/subjects/{subjectId}"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Xóa mềm môn học")
    public void delete(@PathVariable long subjectId) {
        subjectService.delete(subjectId, CurrentUser.require());
    }
}
