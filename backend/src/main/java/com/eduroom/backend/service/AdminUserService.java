package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.domain.OrgMember;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.repository.OrgMemberRepository;
import com.eduroom.backend.repository.UserRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Quản trị tài khoản người dùng theo phạm vi hệ thống hoặc tổ chức. */
@Service
@Transactional
public class AdminUserService {

    private final UserRepository userRepository;
    private final OrgMemberRepository orgMemberRepository;
    private final AuditService auditService;

    public AdminUserService(UserRepository userRepository,
                            OrgMemberRepository orgMemberRepository,
                            AuditService auditService) {
        this.userRepository = userRepository;
        this.orgMemberRepository = orgMemberRepository;
        this.auditService = auditService;
    }

    public record AdminUserDto(
            Long id,
            String email,
            String fullName,
            String role,
            boolean enabled,
            String dateOfBirth,
            String phone,
            String bio,
            String avatarKey,
            String createdAt) {
    }

    public record UpdateUserCommand(
            String fullName,
            String role,
            Boolean enabled,
            LocalDate dateOfBirth,
            String phone,
            String bio) {
    }

    @Transactional(readOnly = true)
    public List<AdminUserDto> list(AppUserPrincipal me) {
        if (me.isAdmin()) {
            return userRepository.findByDeletedAtIsNullOrderByIdAsc().stream()
                    .map(this::toDto)
                    .toList();
        }
        Set<Long> adminOrgIds = adminOrgIdsOf(me);
        if (adminOrgIds.isEmpty()) {
            throw ApiException.forbidden("Chỉ quản trị viên mới có quyền xem danh sách người dùng");
        }
        Map<Long, User> scoped = new LinkedHashMap<>();
        for (Long orgId : adminOrgIds) {
            for (OrgMember member : orgMemberRepository.findByOrganizationIdAndDeletedAtIsNullOrderByIdAsc(orgId)) {
                User u = member.getUser();
                if (!u.isDeleted()) {
                    scoped.putIfAbsent(u.getId(), u);
                }
            }
        }
        return scoped.values().stream().map(this::toDto).toList();
    }

    public AdminUserDto update(long userId, AppUserPrincipal me, UpdateUserCommand cmd) {
        User target = userRepository.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> ApiException.notFound("Người dùng", userId));

        if (!me.isAdmin()) {
            Set<Long> adminOrgIds = adminOrgIdsOf(me);
            if (adminOrgIds.isEmpty()) {
                throw ApiException.forbidden("Chỉ quản trị viên mới có quyền cập nhật người dùng");
            }
            boolean inMyOrg = adminOrgIds.stream()
                    .anyMatch(orgId -> orgMemberRepository.existsByOrganizationIdAndUserIdAndDeletedAtIsNull(orgId, userId));
            if (!inMyOrg) {
                throw ApiException.forbidden("Người dùng này không thuộc tổ chức bạn quản trị");
            }
        }

        if (cmd.fullName() != null && !cmd.fullName().isBlank()) {
            target.setFullName(cmd.fullName().trim());
        }
        if (cmd.role() != null && !cmd.role().isBlank()) {
            User.Role nextRole = parseRole(cmd.role());
            if (nextRole == User.Role.ADMIN && !me.isAdmin()) {
                throw ApiException.forbidden("Chỉ quản trị viên hệ thống mới có thể cấp quyền ADMIN toàn cục");
            }
            target.setRole(nextRole);
        }
        if (cmd.enabled() != null) {
            if (!cmd.enabled() && target.getId().equals(me.userId())) {
                throw ApiException.badRequest("CANNOT_DISABLE_SELF", "Bạn không thể tự vô hiệu hóa tài khoản của mình");
            }
            target.setEnabled(cmd.enabled());
        }
        if (cmd.dateOfBirth() != null) {
            target.setDateOfBirth(cmd.dateOfBirth());
        }
        if (cmd.phone() != null) {
            target.setPhone(cmd.phone().isBlank() ? null : cmd.phone().trim());
        }
        if (cmd.bio() != null) {
            target.setBio(cmd.bio().isBlank() ? null : cmd.bio().trim());
        }

        userRepository.save(target);
        auditService.record(me.userId(), null, "ADMIN_USER_UPDATED", "User", userId, target.getEmail());
        return toDto(target);
    }

    private Set<Long> adminOrgIdsOf(AppUserPrincipal me) {
        return orgMemberRepository.findByUserIdAndDeletedAtIsNullOrderByIdAsc(me.userId()).stream()
                .filter(m -> m.getRole() == OrgMember.Role.ADMIN && m.getStatus() == OrgMember.Status.ACTIVE)
                .map(m -> m.getOrganization().getId())
                .collect(Collectors.toSet());
    }

    private User.Role parseRole(String raw) {
        try {
            return User.Role.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_ROLE", "Vai trò không hợp lệ: " + raw);
        }
    }

    private AdminUserDto toDto(User u) {
        return new AdminUserDto(
                u.getId(),
                u.getEmail(),
                u.getFullName(),
                u.getRole().name(),
                u.isEnabled(),
                u.getDateOfBirth() == null ? null : u.getDateOfBirth().toString(),
                u.getPhone(),
                u.getBio(),
                u.getAvatarKey(),
                u.getCreatedAt() == null ? null : u.getCreatedAt().toString()
        );
    }
}
