package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.AdminUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
@Tag(name = "Quản trị người dùng", description = "Danh sách và cập nhật tài khoản người dùng (Admin)")
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    public record UpdateUserRequest(
            String fullName,
            String role,
            Boolean enabled,
            LocalDate dateOfBirth,
            String phone,
            String bio) {
    }

    @GetMapping
    @Operation(summary = "Danh sách người dùng trong phạm vi quản trị")
    public List<AdminUserService.AdminUserDto> list() {
        return adminUserService.list(CurrentUser.require());
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Cập nhật thông tin/vai trò/trạng thái người dùng")
    public AdminUserService.AdminUserDto update(
            @PathVariable long id,
            @RequestBody UpdateUserRequest request) {
        return adminUserService.update(id, CurrentUser.require(), new AdminUserService.UpdateUserCommand(
                request.fullName(),
                request.role(),
                request.enabled(),
                request.dateOfBirth(),
                request.phone(),
                request.bio()
        ));
    }
}
