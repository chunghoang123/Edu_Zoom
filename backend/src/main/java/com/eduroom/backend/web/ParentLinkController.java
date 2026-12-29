package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.ParentLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/parent-links")
@Tag(name = "Liên kết Phụ huynh – Học sinh", description = "Tạo, phê duyệt, từ chối và xóa liên kết phụ huynh/học sinh")
public class ParentLinkController {

    private final ParentLinkService parentLinkService;

    public ParentLinkController(ParentLinkService parentLinkService) {
        this.parentLinkService = parentLinkService;
    }

    public record CreateParentLinkRequest(
            String studentEmail,
            Long studentId,
            String parentEmail,
            Long parentId,
            String relation,
            Long organizationId) {
    }

    public record UpdateStatusRequest(@NotBlank(message = "Thiếu trạng thái") String status) {
    }

    @GetMapping("/mine")
    @Operation(summary = "Danh sách liên kết phụ huynh/học sinh của tôi")
    public List<ParentLinkService.ParentLinkDto> mine() {
        return parentLinkService.mine(CurrentUser.require());
    }

    @GetMapping
    @Operation(summary = "Danh sách liên kết trong một tổ chức (dành cho nhân sự/quản trị tổ chức)")
    public List<ParentLinkService.ParentLinkDto> listByOrg(@RequestParam long organizationId) {
        return parentLinkService.listByOrg(organizationId, CurrentUser.require());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tạo yêu cầu liên kết phụ huynh – học sinh")
    public ParentLinkService.ParentLinkDto create(@RequestBody CreateParentLinkRequest request) {
        return parentLinkService.create(CurrentUser.require(), new ParentLinkService.CreateParentLinkCommand(
                request.studentEmail(),
                request.studentId(),
                request.parentEmail(),
                request.parentId(),
                request.relation(),
                request.organizationId()
        ));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Cập nhật trạng thái liên kết (ACTIVE/APPROVED/REJECTED/REVOKED)")
    public ParentLinkService.ParentLinkDto updateStatus(
            @PathVariable long id,
            @Valid @RequestBody UpdateStatusRequest request) {
        return parentLinkService.updateStatus(id, CurrentUser.require(), request.status());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Xóa liên kết phụ huynh – học sinh")
    public void delete(@PathVariable long id) {
        parentLinkService.delete(id, CurrentUser.require());
    }
}
