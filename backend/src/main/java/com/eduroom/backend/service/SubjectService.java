package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.Subject;
import com.eduroom.backend.repository.CourseRepository;
import com.eduroom.backend.repository.SubjectRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Nghiệp vụ quản lý môn học theo tổ chức (FR-ACA-01). */
@Service
@Transactional
public class SubjectService {

    private final SubjectRepository subjectRepository;
    private final CourseRepository courseRepository;
    private final OrganizationService organizationService;
    private final AuditService auditService;

    public SubjectService(SubjectRepository subjectRepository,
                          CourseRepository courseRepository,
                          OrganizationService organizationService,
                          AuditService auditService) {
        this.subjectRepository = subjectRepository;
        this.courseRepository = courseRepository;
        this.organizationService = organizationService;
        this.auditService = auditService;
    }

    public record SubjectDto(
            Long id,
            Long organizationId,
            String code,
            String name,
            String gradeLevel,
            String grade,
            String description,
            boolean active,
            long courseCount,
            String createdAt) {
    }

    public record CreateSubjectCommand(
            String code,
            String name,
            String gradeLevel,
            String grade,
            String description,
            Boolean active) {
    }

    public record UpdateSubjectCommand(
            String code,
            String name,
            String gradeLevel,
            String grade,
            String description,
            Boolean active) {
    }

    @Transactional(readOnly = true)
    public List<SubjectDto> listByOrg(long orgId, AppUserPrincipal me) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireMember(org, me);
        return subjectRepository.findByOrganizationIdAndDeletedAtIsNullOrderByIdAsc(orgId).stream()
                .map(this::toDto)
                .toList();
    }

    public SubjectDto create(long orgId, AppUserPrincipal me, CreateSubjectCommand cmd) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireOrgStaff(org, me);
        if (cmd.name() == null || cmd.name().isBlank()) {
            throw ApiException.badRequest("NAME_REQUIRED", "Tên môn học không được để trống");
        }
        String code = generateUniqueCode(orgId, cmd.code(), cmd.name());
        if (subjectRepository.existsByOrganizationIdAndCodeIgnoreCaseAndDeletedAtIsNull(orgId, code)) {
            throw ApiException.conflict("SUBJECT_CODE_EXISTS", "Mã môn học đã tồn tại trong tổ chức: " + code);
        }

        Subject subject = new Subject();
        subject.setOrganization(org);
        subject.setCode(code);
        subject.setName(cmd.name().trim());
        String grade = !isBlank(cmd.gradeLevel()) ? cmd.gradeLevel().trim()
                : (!isBlank(cmd.grade()) ? cmd.grade().trim() : null);
        subject.setGradeLevel(grade);
        subject.setDescription(cmd.description());
        subject.setActive(cmd.active() == null || cmd.active());
        subjectRepository.save(subject);

        auditService.record(me.userId(), orgId, "SUBJECT_CREATED", "Subject", subject.getId(), subject.getName());
        return toDto(subject);
    }

    public SubjectDto update(long subjectId, AppUserPrincipal me, UpdateSubjectCommand cmd) {
        Subject subject = subjectRepository.findByIdAndDeletedAtIsNull(subjectId)
                .orElseThrow(() -> ApiException.notFound("Môn học", subjectId));
        organizationService.requireOrgStaff(subject.getOrganization(), me);

        if (!isBlank(cmd.name())) {
            subject.setName(cmd.name().trim());
        }
        if (!isBlank(cmd.code())) {
            String nextCode = cmd.code().trim().toUpperCase(Locale.ROOT);
            if (!nextCode.equalsIgnoreCase(subject.getCode())
                    && subjectRepository.existsByOrganizationIdAndCodeIgnoreCaseAndDeletedAtIsNull(
                            subject.getOrganization().getId(), nextCode)) {
                throw ApiException.conflict("SUBJECT_CODE_EXISTS", "Mã môn học đã tồn tại: " + nextCode);
            }
            subject.setCode(nextCode);
        }
        if (cmd.gradeLevel() != null || cmd.grade() != null) {
            String nextGrade = cmd.gradeLevel() != null ? cmd.gradeLevel().trim() : cmd.grade().trim();
            subject.setGradeLevel(nextGrade.isEmpty() ? null : nextGrade);
        }
        if (cmd.description() != null) {
            subject.setDescription(cmd.description());
        }
        if (cmd.active() != null) {
            subject.setActive(cmd.active());
        }
        subjectRepository.save(subject);
        auditService.record(me.userId(), subject.getOrganization().getId(),
                "SUBJECT_UPDATED", "Subject", subjectId, subject.getName());
        return toDto(subject);
    }

    public void delete(long subjectId, AppUserPrincipal me) {
        Subject subject = subjectRepository.findByIdAndDeletedAtIsNull(subjectId)
                .orElseThrow(() -> ApiException.notFound("Môn học", subjectId));
        organizationService.requireOrgAdmin(subject.getOrganization(), me);
        subject.markDeleted();
        subjectRepository.save(subject);
        auditService.record(me.userId(), subject.getOrganization().getId(),
                "SUBJECT_DELETED", "Subject", subjectId, subject.getName());
    }

    private SubjectDto toDto(Subject s) {
        long courseCount = courseRepository.findByOrganizationIdAndDeletedAtIsNullOrderByNameAsc(
                        s.getOrganization().getId()).stream()
                .filter(c -> c.getSubject() != null && c.getSubject().equalsIgnoreCase(s.getName()))
                .count();
        return new SubjectDto(
                s.getId(),
                s.getOrganization().getId(),
                s.getCode(),
                s.getName(),
                s.getGradeLevel(),
                s.getGradeLevel(),
                s.getDescription(),
                s.isActive(),
                courseCount,
                s.getCreatedAt() == null ? null : s.getCreatedAt().toString()
        );
    }

    private String generateUniqueCode(long orgId, String rawCode, String name) {
        if (!isBlank(rawCode)) {
            return rawCode.trim().toUpperCase(Locale.ROOT);
        }
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]+", "_")
                .replaceAll("(^_|_$)", "");
        String base = normalized.isBlank() ? "SUB" : normalized.substring(0, Math.min(normalized.length(), 16));
        String candidate = base;
        int idx = 2;
        while (subjectRepository.existsByOrganizationIdAndCodeIgnoreCaseAndDeletedAtIsNull(orgId, candidate)) {
            candidate = base + "_" + idx++;
        }
        return candidate;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
