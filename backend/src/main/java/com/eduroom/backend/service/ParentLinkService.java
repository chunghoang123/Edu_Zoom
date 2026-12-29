package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.ParentLink;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.repository.ParentLinkRepository;
import com.eduroom.backend.repository.UserRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Nghiệp vụ liên kết Phụ huynh – Học sinh (FR-ORG-08). */
@Service
@Transactional
public class ParentLinkService {

    private final ParentLinkRepository parentLinkRepository;
    private final UserRepository userRepository;
    private final OrganizationService organizationService;
    private final AuditService auditService;

    public ParentLinkService(ParentLinkRepository parentLinkRepository,
                             UserRepository userRepository,
                             OrganizationService organizationService,
                             AuditService auditService) {
        this.parentLinkRepository = parentLinkRepository;
        this.userRepository = userRepository;
        this.organizationService = organizationService;
        this.auditService = auditService;
    }

    public record ParentLinkDto(
            Long id,
            Long organizationId,
            Long parentId,
            String parentName,
            String parentEmail,
            Long studentId,
            String studentName,
            String studentEmail,
            String studentDateOfBirth,
            String relation,
            String status,
            String verifiedAt,
            String createdAt) {
    }

    public record CreateParentLinkCommand(
            String studentEmail,
            Long studentId,
            String parentEmail,
            Long parentId,
            String relation,
            Long organizationId) {
    }

    @Transactional(readOnly = true)
    public List<ParentLinkDto> mine(AppUserPrincipal me) {
        return parentLinkRepository
                .findByParentIdAndDeletedAtIsNullOrStudentIdAndDeletedAtIsNullOrderByIdDesc(me.userId(), me.userId())
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ParentLinkDto> listByOrg(long orgId, AppUserPrincipal me) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireOrgStaff(org, me);
        return parentLinkRepository.findByOrganizationIdAndDeletedAtIsNullOrderByIdDesc(orgId).stream()
                .map(this::toDto)
                .toList();
    }

    public ParentLinkDto create(AppUserPrincipal me, CreateParentLinkCommand cmd) {
        User caller = organizationService.loadUser(me.userId());
        Organization org = cmd.organizationId() != null ? organizationService.loadOrg(cmd.organizationId()) : null;

        boolean callerIsAdmin = me.isAdmin() || (org != null && organizationService.isOrgAdmin(org.getId(), me));

        User parent;
        User student;

        if (callerIsAdmin && (cmd.parentId() != null || !isBlank(cmd.parentEmail()))
                && (cmd.studentId() != null || !isBlank(cmd.studentEmail()))) {
            parent = resolveUser(cmd.parentId(), cmd.parentEmail(), "phụ huynh");
            student = resolveUser(cmd.studentId(), cmd.studentEmail(), "học sinh");
        } else if (cmd.studentId() != null || !isBlank(cmd.studentEmail())) {
            parent = caller;
            student = resolveUser(cmd.studentId(), cmd.studentEmail(), "học sinh");
        } else if (cmd.parentId() != null || !isBlank(cmd.parentEmail())) {
            student = caller;
            parent = resolveUser(cmd.parentId(), cmd.parentEmail(), "phụ huynh");
        } else {
            throw ApiException.badRequest("MISSING_LINK_TARGET",
                    "Vui lòng nhập email hoặc ID học sinh/phụ huynh cần liên kết");
        }

        if (parent.getId().equals(student.getId())) {
            throw ApiException.badRequest("SELF_LINK_NOT_ALLOWED", "Không thể tự liên kết với chính mình");
        }

        Optional<ParentLink> existingOpt = parentLinkRepository
                .findByParentIdAndStudentIdAndDeletedAtIsNull(parent.getId(), student.getId());
        ParentLink link;
        if (existingOpt.isPresent()) {
            link = existingOpt.get();
            if (link.getStatus() == ParentLink.Status.ACTIVE
                    || link.getStatus() == ParentLink.Status.APPROVED
                    || link.getStatus() == ParentLink.Status.PENDING) {
                throw ApiException.conflict("LINK_ALREADY_EXISTS", "Liên kết giữa phụ huynh và học sinh này đã tồn tại");
            }
        } else {
            link = new ParentLink();
            link.setParent(parent);
            link.setStudent(student);
        }

        link.setOrganization(org);
        link.setRelation(isBlank(cmd.relation()) ? "PHỤ HUYNH" : cmd.relation().trim());
        if (callerIsAdmin) {
            link.setStatus(ParentLink.Status.ACTIVE);
            link.setVerifiedAt(LocalDateTime.now());
        } else {
            link.setStatus(ParentLink.Status.PENDING);
            link.setVerifiedAt(null);
        }
        parentLinkRepository.save(link);

        auditService.record(caller, org != null ? org.getId() : null, "PARENT_LINK_CREATED",
                "ParentLink", link.getId(), parent.getEmail() + " -> " + student.getEmail());
        return toDto(link);
    }

    public ParentLinkDto updateStatus(long id, AppUserPrincipal me, String rawStatus) {
        ParentLink link = parentLinkRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> ApiException.notFound("Liên kết phụ huynh", id));
        ParentLink.Status nextStatus = parseStatus(rawStatus);

        boolean isStudent = link.getStudent().getId().equals(me.userId());
        boolean isParent = link.getParent().getId().equals(me.userId());
        boolean isAdmin = me.isAdmin() || (link.getOrganization() != null
                && organizationService.isOrgAdmin(link.getOrganization().getId(), me));

        if (!isStudent && !isParent && !isAdmin) {
            throw ApiException.forbidden("Bạn không có quyền cập nhật liên kết này");
        }

        if ((nextStatus == ParentLink.Status.ACTIVE || nextStatus == ParentLink.Status.APPROVED)
                && !isStudent && !isAdmin) {
            throw ApiException.forbidden("Chỉ học sinh được liên kết hoặc quản trị viên mới có thể phê duyệt");
        }

        link.setStatus(nextStatus);
        if (nextStatus == ParentLink.Status.ACTIVE || nextStatus == ParentLink.Status.APPROVED) {
            link.setVerifiedAt(LocalDateTime.now());
        }
        parentLinkRepository.save(link);
        auditService.record(me.userId(),
                link.getOrganization() != null ? link.getOrganization().getId() : null,
                "PARENT_LINK_UPDATED", "ParentLink", id, nextStatus.name());
        return toDto(link);
    }

    public void delete(long id, AppUserPrincipal me) {
        ParentLink link = parentLinkRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> ApiException.notFound("Liên kết phụ huynh", id));
        boolean isParticipant = link.getStudent().getId().equals(me.userId())
                || link.getParent().getId().equals(me.userId());
        boolean isAdmin = me.isAdmin() || (link.getOrganization() != null
                && organizationService.isOrgAdmin(link.getOrganization().getId(), me));
        if (!isParticipant && !isAdmin) {
            throw ApiException.forbidden("Bạn không có quyền xóa liên kết này");
        }
        link.markDeleted();
        parentLinkRepository.save(link);
        auditService.record(me.userId(),
                link.getOrganization() != null ? link.getOrganization().getId() : null,
                "PARENT_LINK_DELETED", "ParentLink", id, link.getStudent().getEmail());
    }

    private User resolveUser(Long id, String email, String label) {
        if (id != null) {
            return userRepository.findByIdAndDeletedAtIsNull(id)
                    .orElseThrow(() -> ApiException.notFound("Tài khoản " + label, id));
        }
        if (!isBlank(email)) {
            return userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email.trim())
                    .orElseThrow(() -> ApiException.badRequest("USER_NOT_FOUND",
                            "Không tìm thấy tài khoản " + label + " với email: " + email.trim()));
        }
        throw ApiException.badRequest("MISSING_USER", "Thiếu thông tin tài khoản " + label);
    }

    private ParentLink.Status parseStatus(String raw) {
        if (isBlank(raw)) {
            throw ApiException.badRequest("INVALID_STATUS", "Thiếu trạng thái liên kết");
        }
        try {
            return ParentLink.Status.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_STATUS", "Trạng thái liên kết không hợp lệ: " + raw);
        }
    }

    private ParentLinkDto toDto(ParentLink link) {
        return new ParentLinkDto(
                link.getId(),
                link.getOrganization() == null ? null : link.getOrganization().getId(),
                link.getParent().getId(),
                link.getParent().getFullName(),
                link.getParent().getEmail(),
                link.getStudent().getId(),
                link.getStudent().getFullName(),
                link.getStudent().getEmail(),
                link.getStudent().getDateOfBirth() == null ? null : link.getStudent().getDateOfBirth().toString(),
                link.getRelation(),
                link.getStatus().name(),
                link.getVerifiedAt() == null ? null : link.getVerifiedAt().toString(),
                link.getCreatedAt() == null ? null : link.getCreatedAt().toString()
        );
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
