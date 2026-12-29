package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.common.JsonListHelper;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.Question;
import com.eduroom.backend.domain.SchoolClass;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.repository.QuestionRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Nghiệp vụ ngân hàng câu hỏi (FR-LMS-05). */
@Service
@Transactional
public class QuestionService {

    private final QuestionRepository questionRepository;
    private final ClassService classService;
    private final OrganizationService organizationService;
    private final AuditService auditService;

    public QuestionService(QuestionRepository questionRepository,
                           ClassService classService,
                           OrganizationService organizationService,
                           AuditService auditService) {
        this.questionRepository = questionRepository;
        this.classService = classService;
        this.organizationService = organizationService;
        this.auditService = auditService;
    }

    public record QuestionDto(
            Long id,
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
            double points,
            String createdBy,
            String createdAt) {
    }

    public record SaveQuestionCommand(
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

    @Transactional(readOnly = true)
    public List<QuestionDto> list(AppUserPrincipal me, Long classId, Long organizationId,
                                  String subject, String type) {
        classService.requireTeacherOrAdmin(me);
        Question.QuestionType parsedType = isBlank(type) ? null : parseType(type);
        Set<Long> accessibleClassIds = me.isAdmin() ? Set.of()
                : classService.accessibleClasses(me).stream().map(SchoolClass::getId).collect(Collectors.toSet());

        return questionRepository.findByDeletedAtIsNullOrderByIdDesc().stream()
                .filter(q -> me.isAdmin()
                        || (q.getCreatedBy() != null && q.getCreatedBy().getId().equals(me.userId()))
                        || (q.getSchoolClass() != null && accessibleClassIds.contains(q.getSchoolClass().getId()))
                        || (q.getOrganization() != null && organizationService.isOrgStaff(q.getOrganization().getId(), me)))
                .filter(q -> classId == null || (q.getSchoolClass() != null && q.getSchoolClass().getId().equals(classId)))
                .filter(q -> organizationId == null
                        || (q.getOrganization() != null && q.getOrganization().getId().equals(organizationId)))
                .filter(q -> isBlank(subject)
                        || (q.getSubject() != null && q.getSubject().equalsIgnoreCase(subject.trim())))
                .filter(q -> parsedType == null || q.getType() == parsedType)
                .map(this::toDto)
                .toList();
    }

    public QuestionDto create(AppUserPrincipal me, SaveQuestionCommand cmd) {
        classService.requireTeacherOrAdmin(me);
        String text = !isBlank(cmd.content()) ? cmd.content().trim()
                : (!isBlank(cmd.prompt()) ? cmd.prompt().trim() : null);
        if (text == null) {
            throw ApiException.badRequest("CONTENT_REQUIRED", "Nội dung câu hỏi không được để trống");
        }
        SchoolClass schoolClass = cmd.classId() != null ? classService.loadActive(cmd.classId()) : null;
        if (schoolClass != null) {
            classService.requireClassStaff(schoolClass, me);
        }
        Organization org = cmd.organizationId() != null
                ? organizationService.loadOrg(cmd.organizationId())
                : (schoolClass != null ? schoolClass.getOrganization() : null);
        if (org != null) {
            organizationService.requireOrgStaff(org, me);
        }

        User creator = classService.loadUser(me.userId());
        Question q = new Question();
        q.setOrganization(org);
        q.setSchoolClass(schoolClass);
        q.setSubject(trimOrNull(cmd.subject()));
        q.setGrade(trimOrNull(cmd.grade()));
        q.setTopic(trimOrNull(cmd.topic()));
        q.setType(isBlank(cmd.type()) ? Question.QuestionType.SINGLE_CHOICE : parseType(cmd.type()));
        q.setDifficulty(isBlank(cmd.difficulty()) ? Question.Difficulty.MEDIUM : parseDifficulty(cmd.difficulty()));
        q.setContent(text);
        q.setOptionsJson(JsonListHelper.toJson(cmd.options()));
        q.setCorrectAnswer(trimOrNull(cmd.correctAnswer()));
        q.setCorrectAnswersJson(JsonListHelper.toJson(cmd.correctAnswers()));
        q.setExplanation(trimOrNull(cmd.explanation()));
        q.setPoints(cmd.points() != null && cmd.points() > 0 ? cmd.points() : 1.0);
        q.setCreatedBy(creator);
        questionRepository.save(q);

        auditService.record(creator, org != null ? org.getId() : null, "QUESTION_CREATED",
                "Question", q.getId(), q.getType().name());
        return toDto(q);
    }

    public QuestionDto update(long id, AppUserPrincipal me, SaveQuestionCommand cmd) {
        Question q = loadActive(id);
        requireEditAccess(q, me);

        String text = !isBlank(cmd.content()) ? cmd.content().trim()
                : (!isBlank(cmd.prompt()) ? cmd.prompt().trim() : null);
        if (text != null) {
            q.setContent(text);
        }
        if (cmd.subject() != null) q.setSubject(trimOrNull(cmd.subject()));
        if (cmd.grade() != null) q.setGrade(trimOrNull(cmd.grade()));
        if (cmd.topic() != null) q.setTopic(trimOrNull(cmd.topic()));
        if (!isBlank(cmd.type())) q.setType(parseType(cmd.type()));
        if (!isBlank(cmd.difficulty())) q.setDifficulty(parseDifficulty(cmd.difficulty()));
        if (cmd.options() != null) q.setOptionsJson(JsonListHelper.toJson(cmd.options()));
        if (cmd.correctAnswer() != null) q.setCorrectAnswer(trimOrNull(cmd.correctAnswer()));
        if (cmd.correctAnswers() != null) q.setCorrectAnswersJson(JsonListHelper.toJson(cmd.correctAnswers()));
        if (cmd.explanation() != null) q.setExplanation(trimOrNull(cmd.explanation()));
        if (cmd.points() != null && cmd.points() > 0) q.setPoints(cmd.points());

        questionRepository.save(q);
        return toDto(q);
    }

    public void delete(long id, AppUserPrincipal me) {
        Question q = loadActive(id);
        requireEditAccess(q, me);
        q.markDeleted();
        questionRepository.save(q);
    }

    @Transactional(readOnly = true)
    public Question loadActive(long id) {
        return questionRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> ApiException.notFound("Câu hỏi", id));
    }

    public QuestionDto toDto(Question q) {
        return new QuestionDto(
                q.getId(),
                q.getOrganization() == null ? null : q.getOrganization().getId(),
                q.getSchoolClass() == null ? null : q.getSchoolClass().getId(),
                q.getSubject(),
                q.getGrade(),
                q.getTopic(),
                q.getType().name(),
                q.getDifficulty().name(),
                q.getContent(),
                q.getContent(),
                JsonListHelper.fromJson(q.getOptionsJson()),
                q.getCorrectAnswer(),
                JsonListHelper.fromJson(q.getCorrectAnswersJson()),
                q.getExplanation(),
                q.getPoints(),
                q.getCreatedBy() == null ? null : q.getCreatedBy().getFullName(),
                q.getCreatedAt() == null ? null : q.getCreatedAt().toString()
        );
    }

    private void requireEditAccess(Question q, AppUserPrincipal me) {
        if (me.isAdmin()) return;
        if (q.getCreatedBy() != null && q.getCreatedBy().getId().equals(me.userId())) return;
        if (q.getSchoolClass() != null) {
            classService.requireClassStaff(q.getSchoolClass(), me);
            return;
        }
        if (q.getOrganization() != null) {
            organizationService.requireOrgStaff(q.getOrganization(), me);
            return;
        }
        throw ApiException.forbidden("Bạn không có quyền chỉnh sửa câu hỏi này");
    }

    private static Question.QuestionType parseType(String raw) {
        try {
            return Question.QuestionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_QUESTION_TYPE", "Loại câu hỏi không hợp lệ: " + raw);
        }
    }

    private static Question.Difficulty parseDifficulty(String raw) {
        try {
            return Question.Difficulty.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_DIFFICULTY", "Độ khó không hợp lệ: " + raw);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimOrNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
