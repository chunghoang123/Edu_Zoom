package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.common.JsonListHelper;
import com.eduroom.backend.domain.Exam;
import com.eduroom.backend.domain.ExamAnswer;
import com.eduroom.backend.domain.ExamAttempt;
import com.eduroom.backend.domain.ExamQuestion;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.Question;
import com.eduroom.backend.domain.SchoolClass;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.repository.ClassEnrollmentRepository;
import com.eduroom.backend.repository.ExamAnswerRepository;
import com.eduroom.backend.repository.ExamAttemptRepository;
import com.eduroom.backend.repository.ExamQuestionRepository;
import com.eduroom.backend.repository.ExamRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Nghiệp vụ đề thi trực tuyến, lượt làm bài và chấm điểm (FR-LMS-06..09). */
@Service
@Transactional
public class ExamService {

    private final ExamRepository examRepository;
    private final ExamQuestionRepository examQuestionRepository;
    private final ExamAttemptRepository attemptRepository;
    private final ExamAnswerRepository answerRepository;
    private final ClassEnrollmentRepository enrollmentRepository;
    private final QuestionService questionService;
    private final ClassService classService;
    private final OrganizationService organizationService;
    private final AuditService auditService;

    public ExamService(ExamRepository examRepository,
                       ExamQuestionRepository examQuestionRepository,
                       ExamAttemptRepository attemptRepository,
                       ExamAnswerRepository answerRepository,
                       ClassEnrollmentRepository enrollmentRepository,
                       QuestionService questionService,
                       ClassService classService,
                       OrganizationService organizationService,
                       AuditService auditService) {
        this.examRepository = examRepository;
        this.examQuestionRepository = examQuestionRepository;
        this.attemptRepository = attemptRepository;
        this.answerRepository = answerRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.questionService = questionService;
        this.classService = classService;
        this.organizationService = organizationService;
        this.auditService = auditService;
    }

    public record ExamQuestionDto(
            Long id,
            Long questionId,
            int orderIndex,
            double points,
            QuestionService.QuestionDto question,
            String type,
            String content,
            String prompt,
            List<String> options,
            String correctAnswer,
            List<String> correctAnswers,
            String explanation) {
    }

    public record ExamAnswerDto(
            Long id,
            Long questionId,
            String answer,
            List<String> selectedOptions,
            String textAnswer,
            Boolean isCorrect,
            Double score,
            Double maxPoints,
            String feedback) {
    }

    public record ExamAttemptDto(
            Long id,
            Long examId,
            String examTitle,
            Long studentId,
            String studentName,
            String studentEmail,
            String status,
            String startedAt,
            String expiresAt,
            String submittedAt,
            Long remainingSeconds,
            Double objectiveScore,
            Double essayScore,
            Double totalScore,
            Double score,
            Double maxScore,
            boolean graded,
            boolean published,
            String feedback,
            List<ExamAnswerDto> answers,
            List<ExamQuestionDto> questions) {
    }

    public record ExamDto(
            Long id,
            Long organizationId,
            Long classId,
            String className,
            String title,
            String description,
            int durationMinutes,
            String startsAt,
            String endsAt,
            double totalPoints,
            int maxAttempts,
            boolean shuffleQuestions,
            String status,
            boolean resultsPublished,
            long questionCount,
            long attemptCount,
            List<ExamQuestionDto> questions,
            ExamAttemptDto myAttempt,
            String createdAt) {
    }

    public record ExamQuestionSpec(Long questionId, Double points, Integer orderIndex) {
    }

    public record SaveExamCommand(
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
            List<ExamQuestionSpec> questions) {
    }

    public record AnswerInput(Long questionId, String answer, List<String> selectedOptions, String textAnswer) {
    }

    public record EssayGradeInput(Long questionId, Double score, String feedback) {
    }

    public record GradeAttemptCommand(
            Map<Long, Double> essayScores,
            List<EssayGradeInput> grades,
            String feedback,
            Boolean publish) {
    }

    @Transactional(readOnly = true)
    public List<ExamDto> list(AppUserPrincipal me, Long classId, Long organizationId) {
        Set<Long> accessibleClassIds = me.isAdmin() ? Set.of()
                : classService.accessibleClasses(me).stream().map(SchoolClass::getId).collect(Collectors.toSet());
        boolean isStudent = me.hasRole("STUDENT");

        return examRepository.findByDeletedAtIsNullOrderByIdDesc().stream()
                .filter(e -> me.isAdmin() || accessibleClassIds.contains(e.getSchoolClass().getId()))
                .filter(e -> classId == null || e.getSchoolClass().getId().equals(classId))
                .filter(e -> organizationId == null
                        || (e.getOrganization() != null && e.getOrganization().getId().equals(organizationId)))
                .filter(e -> !isStudent || e.getStatus() != Exam.Status.DRAFT)
                .map(e -> toExamDto(e, me, false))
                .toList();
    }

    @Transactional(readOnly = true)
    public ExamDto get(long examId, AppUserPrincipal me) {
        Exam exam = loadActive(examId);
        classService.requireReadAccess(exam.getSchoolClass(), me);
        if (me.hasRole("STUDENT") && exam.getStatus() == Exam.Status.DRAFT) {
            throw ApiException.forbidden("Đề thi chưa được phát hành");
        }
        return toExamDto(exam, me, true);
    }

    public ExamDto create(AppUserPrincipal me, SaveExamCommand cmd) {
        if (cmd.classId() == null) {
            throw ApiException.badRequest("CLASS_REQUIRED", "Thiếu classId");
        }
        if (cmd.title() == null || cmd.title().isBlank()) {
            throw ApiException.badRequest("TITLE_REQUIRED", "Tiêu đề đề thi không được để trống");
        }
        SchoolClass schoolClass = classService.loadActive(cmd.classId());
        classService.requireClassStaff(schoolClass, me);

        // Tổ chức của đề suy ra từ lớp; organizationId client gửi (nếu có) phải khớp, tránh lệch tenant.
        Organization classOrganization = schoolClass.getOrganization();
        if (cmd.organizationId() != null && classOrganization != null
                && !cmd.organizationId().equals(classOrganization.getId())) {
            throw ApiException.badRequest("ORGANIZATION_MISMATCH",
                    "Tổ chức khai báo không khớp với tổ chức của lớp học");
        }

        Exam exam = new Exam();
        exam.setSchoolClass(schoolClass);
        exam.setOrganization(classOrganization != null ? classOrganization
                : (cmd.organizationId() != null ? organizationService.loadOrg(cmd.organizationId()) : null));
        exam.setTitle(cmd.title().trim());
        exam.setDescription(cmd.description() == null || cmd.description().isBlank() ? null : cmd.description().trim());
        exam.setDurationMinutes(cmd.durationMinutes() != null && cmd.durationMinutes() > 0 ? cmd.durationMinutes() : 45);
        exam.setStartsAt(cmd.startsAt());
        exam.setEndsAt(cmd.endsAt());
        exam.setMaxAttempts(cmd.maxAttempts() != null && cmd.maxAttempts() > 0 ? cmd.maxAttempts() : 1);
        exam.setShuffleQuestions(Boolean.TRUE.equals(cmd.shuffleQuestions()));
        exam.setStatus(cmd.status() == null || cmd.status().isBlank() ? Exam.Status.DRAFT : parseExamStatus(cmd.status()));
        exam.setResultsPublished(exam.getStatus() == Exam.Status.RESULTS_PUBLISHED || Boolean.TRUE.equals(cmd.resultsPublished()));
        examRepository.save(exam);

        replaceExamQuestions(exam, cmd);
        auditService.record(me.userId(), orgIdOf(exam), "EXAM_CREATED", "Exam", exam.getId(), exam.getTitle());
        return toExamDto(exam, me, true);
    }

    public ExamDto update(long examId, AppUserPrincipal me, SaveExamCommand cmd) {
        Exam exam = loadActive(examId);
        classService.requireClassStaff(exam.getSchoolClass(), me);

        if (cmd.title() != null && !cmd.title().isBlank()) exam.setTitle(cmd.title().trim());
        if (cmd.description() != null) exam.setDescription(cmd.description().isBlank() ? null : cmd.description().trim());
        if (cmd.durationMinutes() != null && cmd.durationMinutes() > 0) exam.setDurationMinutes(cmd.durationMinutes());
        if (cmd.startsAt() != null) exam.setStartsAt(cmd.startsAt());
        if (cmd.endsAt() != null) exam.setEndsAt(cmd.endsAt());
        if (cmd.maxAttempts() != null && cmd.maxAttempts() > 0) exam.setMaxAttempts(cmd.maxAttempts());
        if (cmd.shuffleQuestions() != null) exam.setShuffleQuestions(cmd.shuffleQuestions());
        if (cmd.status() != null && !cmd.status().isBlank()) exam.setStatus(parseExamStatus(cmd.status()));
        if (cmd.resultsPublished() != null) exam.setResultsPublished(cmd.resultsPublished());
        examRepository.save(exam);

        if (cmd.questions() != null || cmd.questionIds() != null) {
            replaceExamQuestions(exam, cmd);
        }
        return toExamDto(exam, me, true);
    }

    public ExamDto updateStatus(long examId, AppUserPrincipal me, String rawStatus) {
        Exam exam = loadActive(examId);
        classService.requireClassStaff(exam.getSchoolClass(), me);
        Exam.Status next = parseExamStatus(rawStatus);
        exam.setStatus(next);
        if (next == Exam.Status.RESULTS_PUBLISHED) {
            exam.setResultsPublished(true);
            for (ExamAttempt attempt : attemptRepository.findByExamIdAndDeletedAtIsNullOrderByIdDesc(examId)) {
                if (attempt.getStatus() != ExamAttempt.Status.IN_PROGRESS) {
                    attempt.setPublished(true);
                    attempt.setStatus(ExamAttempt.Status.PUBLISHED);
                    attemptRepository.save(attempt);
                }
            }
        }
        examRepository.save(exam);
        auditService.record(me.userId(), orgIdOf(exam), "EXAM_STATUS_UPDATED", "Exam", examId, next.name());
        return toExamDto(exam, me, true);
    }

    public void delete(long examId, AppUserPrincipal me) {
        Exam exam = loadActive(examId);
        classService.requireClassStaff(exam.getSchoolClass(), me);
        exam.markDeleted();
        examRepository.save(exam);
        auditService.record(me.userId(), orgIdOf(exam), "EXAM_DELETED", "Exam", examId, exam.getTitle());
    }

    public ExamAttemptDto startAttempt(long examId, AppUserPrincipal me) {
        Exam exam = loadActive(examId);
        if (!enrollmentRepository.existsBySchoolClassIdAndStudentId(exam.getSchoolClass().getId(), me.userId())
                && !me.isAdmin()) {
            throw ApiException.forbidden("Bạn không thuộc lớp của bài thi này");
        }
        if (exam.getStatus() != Exam.Status.OPEN && exam.getStatus() != Exam.Status.PUBLISHED) {
            throw new ApiException(HttpStatus.CONFLICT, "EXAM_NOT_OPEN", "Bài thi hiện không mở để làm bài");
        }
        LocalDateTime now = LocalDateTime.now();
        if (exam.getStartsAt() != null && now.isBefore(exam.getStartsAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "EXAM_NOT_STARTED", "Chưa tới giờ mở đề thi");
        }
        if (exam.getEndsAt() != null && now.isAfter(exam.getEndsAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "EXAM_ENDED", "Đề thi đã hết hạn");
        }

        List<ExamAttempt> existing = attemptRepository
                .findByExamIdAndStudentIdAndDeletedAtIsNullOrderByIdDesc(examId, me.userId());
        for (ExamAttempt attempt : existing) {
            if (attempt.getStatus() != ExamAttempt.Status.IN_PROGRESS) {
                continue;
            }
            if (attempt.getExpiresAt() != null && now.isAfter(attempt.getExpiresAt())) {
                // Lượt đang làm đã hết giờ: tự động thu bài thay vì trả lại để làm tiếp.
                attempt.setStatus(ExamAttempt.Status.AUTO_SUBMITTED);
                attempt.setSubmittedAt(attempt.getExpiresAt());
                attemptRepository.save(attempt);
                continue;
            }
            return toAttemptDto(attempt, me, true);
        }
        if (existing.size() >= exam.getMaxAttempts()) {
            throw ApiException.conflict("MAX_ATTEMPTS_REACHED", "Bạn đã sử dụng hết số lần làm bài cho phép");
        }

        User student = classService.loadUser(me.userId());
        ExamAttempt attempt = new ExamAttempt();
        attempt.setExam(exam);
        attempt.setStudent(student);
        attempt.setStatus(ExamAttempt.Status.IN_PROGRESS);
        attempt.setStartedAt(now);
        LocalDateTime expiresAt = now.plusMinutes(exam.getDurationMinutes());
        if (exam.getEndsAt() != null && exam.getEndsAt().isBefore(expiresAt)) {
            expiresAt = exam.getEndsAt();
        }
        attempt.setExpiresAt(expiresAt);
        attempt.setMaxScore(exam.getTotalPoints());
        if (exam.isShuffleQuestions()) {
            attempt.setQuestionOrderJson(shuffledQuestionOrderJson(exam.getId()));
        }
        attemptRepository.save(attempt);

        auditService.record(student, orgIdOf(exam), "EXAM_ATTEMPT_STARTED", "ExamAttempt", attempt.getId(), exam.getTitle());
        return toAttemptDto(attempt, me, true);
    }

    public ExamAttemptDto saveAnswers(long attemptId, AppUserPrincipal me, List<AnswerInput> answers) {
        ExamAttempt attempt = loadAttempt(attemptId);
        requireAttemptOwner(attempt, me);
        if (attempt.getStatus() != ExamAttempt.Status.IN_PROGRESS) {
            throw ApiException.conflict("ATTEMPT_CLOSED", "Bài thi đã nộp, không thể chỉnh sửa đáp án");
        }
        if (attempt.getExpiresAt() != null && LocalDateTime.now().isAfter(attempt.getExpiresAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "ATTEMPT_EXPIRED",
                    "Đã hết thời gian làm bài, không thể lưu thêm đáp án");
        }
        upsertAnswers(attempt, answers);
        return toAttemptDto(attempt, me, true);
    }

    /** Sinh thứ tự câu hỏi đã xáo trộn (lưu theo lượt làm bài) cho đề bật shuffleQuestions. */
    private String shuffledQuestionOrderJson(long examId) {
        List<Long> questionIds = examQuestionRepository
                .findByExamIdAndDeletedAtIsNullOrderByOrderIndexAscIdAsc(examId).stream()
                .map(eq -> eq.getQuestion().getId())
                .collect(Collectors.toCollection(ArrayList::new));
        Collections.shuffle(questionIds);
        return JsonListHelper.toJson(questionIds.stream().map(String::valueOf).toList());
    }

    public ExamAttemptDto submitAttempt(long attemptId, AppUserPrincipal me, List<AnswerInput> answers) {
        ExamAttempt attempt = loadAttempt(attemptId);
        requireAttemptOwner(attempt, me);
        if (attempt.getStatus() != ExamAttempt.Status.IN_PROGRESS) {
            return toAttemptDto(attempt, me, true);
        }
        if (answers != null && !answers.isEmpty()) {
            upsertAnswers(attempt, answers);
        }

        LocalDateTime now = LocalDateTime.now();
        boolean expired = attempt.getExpiresAt() != null && now.isAfter(attempt.getExpiresAt());
        attempt.setSubmittedAt(now);

        List<ExamQuestion> examQuestions = examQuestionRepository
                .findByExamIdAndDeletedAtIsNullOrderByOrderIndexAscIdAsc(attempt.getExam().getId());
        Map<Long, ExamAnswer> answerByQ = answerRepository
                .findByAttemptIdAndDeletedAtIsNullOrderByIdAsc(attemptId).stream()
                .collect(Collectors.toMap(a -> a.getQuestion().getId(), a -> a, (a, b) -> a));

        double objectiveScore = 0.0;
        boolean hasEssay = false;
        for (ExamQuestion eq : examQuestions) {
            Question q = eq.getQuestion();
            ExamAnswer ans = answerByQ.get(q.getId());
            if (q.getType() == Question.QuestionType.ESSAY) {
                hasEssay = true;
                if (ans != null) {
                    ans.setMaxPoints(eq.getPoints());
                    answerRepository.save(ans);
                }
                continue;
            }
            if (ans == null) {
                continue;
            }
            boolean correct = isObjectiveCorrect(q, ans);
            double pts = correct ? eq.getPoints() : 0.0;
            ans.setIsCorrect(correct);
            ans.setScore(pts);
            ans.setMaxPoints(eq.getPoints());
            answerRepository.save(ans);
            objectiveScore += pts;
        }

        attempt.setObjectiveScore(objectiveScore);
        attempt.setMaxScore(attempt.getExam().getTotalPoints());
        if (!hasEssay) {
            attempt.setEssayScore(0.0);
            attempt.setTotalScore(objectiveScore);
            attempt.setGraded(true);
            if (attempt.getExam().isResultsPublished()) {
                attempt.setPublished(true);
                attempt.setStatus(ExamAttempt.Status.PUBLISHED);
            } else {
                attempt.setStatus(ExamAttempt.Status.GRADED);
            }
        } else {
            attempt.setGraded(false);
            attempt.setStatus(expired ? ExamAttempt.Status.AUTO_SUBMITTED : ExamAttempt.Status.SUBMITTED);
        }
        attemptRepository.save(attempt);

        auditService.record(me.userId(), orgIdOf(attempt.getExam()), "EXAM_ATTEMPT_SUBMITTED",
                "ExamAttempt", attemptId, attempt.getStatus().name());
        return toAttemptDto(attempt, me, true);
    }

    @Transactional(readOnly = true)
    public List<ExamAttemptDto> listAttempts(long examId, AppUserPrincipal me) {
        Exam exam = loadActive(examId);
        if (me.hasRole("STUDENT")) {
            return attemptRepository.findByExamIdAndStudentIdAndDeletedAtIsNullOrderByIdDesc(examId, me.userId())
                    .stream()
                    .map(a -> toAttemptDto(a, me, false))
                    .toList();
        }
        classService.requireClassStaff(exam.getSchoolClass(), me);
        return attemptRepository.findByExamIdAndDeletedAtIsNullOrderByIdDesc(examId).stream()
                .map(a -> toAttemptDto(a, me, false))
                .toList();
    }

    @Transactional(readOnly = true)
    public ExamAttemptDto getAttemptDetail(long attemptId, AppUserPrincipal me) {
        ExamAttempt attempt = loadAttempt(attemptId);
        if (me.hasRole("STUDENT")) {
            requireAttemptOwner(attempt, me);
        } else {
            classService.requireClassStaff(attempt.getExam().getSchoolClass(), me);
        }
        return toAttemptDto(attempt, me, true);
    }

    public ExamAttemptDto gradeAttempt(long attemptId, AppUserPrincipal me, GradeAttemptCommand cmd) {
        ExamAttempt attempt = loadAttempt(attemptId);
        classService.requireClassStaff(attempt.getExam().getSchoolClass(), me);

        List<ExamQuestion> examQuestions = examQuestionRepository
                .findByExamIdAndDeletedAtIsNullOrderByOrderIndexAscIdAsc(attempt.getExam().getId());
        Map<Long, Double> maxPointsByQ = examQuestions.stream()
                .collect(Collectors.toMap(eq -> eq.getQuestion().getId(), ExamQuestion::getPoints, (a, b) -> a));

        if (cmd.essayScores() != null) {
            for (Map.Entry<Long, Double> entry : cmd.essayScores().entrySet()) {
                applyQuestionGrade(attempt, entry.getKey(), entry.getValue(), null, maxPointsByQ.get(entry.getKey()));
            }
        }
        if (cmd.grades() != null) {
            for (EssayGradeInput g : cmd.grades()) {
                if (g.questionId() != null && g.score() != null) {
                    applyQuestionGrade(attempt, g.questionId(), g.score(), g.feedback(), maxPointsByQ.get(g.questionId()));
                }
            }
        }

        double objScore = attempt.getObjectiveScore() != null ? attempt.getObjectiveScore() : 0.0;
        double essayScore = 0.0;
        for (ExamAnswer ans : answerRepository.findByAttemptIdAndDeletedAtIsNullOrderByIdAsc(attemptId)) {
            if (ans.getQuestion().getType() == Question.QuestionType.ESSAY && ans.getScore() != null) {
                essayScore += ans.getScore();
            }
        }
        attempt.setEssayScore(essayScore);
        attempt.setTotalScore(objScore + essayScore);
        attempt.setGraded(true);
        if (cmd.feedback() != null) {
            attempt.setFeedback(cmd.feedback());
        }
        if (Boolean.TRUE.equals(cmd.publish())) {
            attempt.setPublished(true);
            attempt.setStatus(ExamAttempt.Status.PUBLISHED);
        } else {
            attempt.setStatus(ExamAttempt.Status.GRADED);
        }
        attemptRepository.save(attempt);

        auditService.record(me.userId(), orgIdOf(attempt.getExam()), "EXAM_ATTEMPT_GRADED",
                "ExamAttempt", attemptId, String.valueOf(attempt.getTotalScore()));
        return toAttemptDto(attempt, me, true);
    }

    private void applyQuestionGrade(ExamAttempt attempt, Long questionId, Double score,
                                    String feedback, Double maxPoints) {
        if (score == null || score < 0) {
            throw ApiException.badRequest("INVALID_SCORE", "Điểm câu tự luận không hợp lệ");
        }
        if (maxPoints != null && score > maxPoints) {
            throw ApiException.badRequest("INVALID_SCORE", "Điểm vượt quá điểm tối đa (" + maxPoints + ")");
        }
        Question q = questionService.loadActive(questionId);
        ExamAnswer ans = answerRepository.findByAttemptIdAndQuestionIdAndDeletedAtIsNull(attempt.getId(), questionId)
                .orElseGet(() -> {
                    ExamAnswer created = new ExamAnswer();
                    created.setAttempt(attempt);
                    created.setQuestion(q);
                    return created;
                });
        ans.setScore(score);
        ans.setMaxPoints(maxPoints);
        if (feedback != null) {
            ans.setFeedback(feedback);
        }
        answerRepository.save(ans);
    }

    private void upsertAnswers(ExamAttempt attempt, List<AnswerInput> inputs) {
        if (inputs == null) return;
        for (AnswerInput input : inputs) {
            if (input.questionId() == null) continue;
            Question q = questionService.loadActive(input.questionId());
            ExamAnswer ans = answerRepository
                    .findByAttemptIdAndQuestionIdAndDeletedAtIsNull(attempt.getId(), input.questionId())
                    .orElseGet(() -> {
                        ExamAnswer created = new ExamAnswer();
                        created.setAttempt(attempt);
                        created.setQuestion(q);
                        return created;
                    });
            ans.setAnswer(input.answer());
            ans.setSelectedOptionsJson(JsonListHelper.toJson(input.selectedOptions()));
            ans.setTextAnswer(input.textAnswer());
            answerRepository.save(ans);
        }
    }

    private boolean isObjectiveCorrect(Question q, ExamAnswer ans) {
        return switch (q.getType()) {
            case SINGLE_CHOICE, TRUE_FALSE, FILL_IN_BLANK -> {
                String expected = q.getCorrectAnswer() == null ? "" : q.getCorrectAnswer().trim();
                String actual = ans.getAnswer() != null ? ans.getAnswer().trim()
                        : (ans.getTextAnswer() != null ? ans.getTextAnswer().trim() : "");
                yield !expected.isEmpty() && expected.equalsIgnoreCase(actual);
            }
            case MULTIPLE_CHOICE -> {
                Set<String> expected = new HashSet<>(JsonListHelper.fromJson(q.getCorrectAnswersJson()).stream()
                        .map(s -> s.trim().toLowerCase(Locale.ROOT)).toList());
                Set<String> actual = new HashSet<>(JsonListHelper.fromJson(ans.getSelectedOptionsJson()).stream()
                        .map(s -> s.trim().toLowerCase(Locale.ROOT)).toList());
                yield !expected.isEmpty() && expected.equals(actual);
            }
            case ESSAY -> false;
        };
    }

    private void replaceExamQuestions(Exam exam, SaveExamCommand cmd) {
        examQuestionRepository.deleteByExamId(exam.getId());
        List<ExamQuestion> toSave = new ArrayList<>();
        double total = 0.0;
        if (cmd.questions() != null && !cmd.questions().isEmpty()) {
            int idx = 0;
            for (ExamQuestionSpec spec : cmd.questions()) {
                if (spec.questionId() == null) continue;
                Question q = questionService.loadActive(spec.questionId());
                double pts = spec.points() != null && spec.points() > 0 ? spec.points() : q.getPoints();
                ExamQuestion eq = new ExamQuestion();
                eq.setExam(exam);
                eq.setQuestion(q);
                eq.setOrderIndex(spec.orderIndex() != null ? spec.orderIndex() : idx);
                eq.setPoints(pts);
                toSave.add(eq);
                total += pts;
                idx++;
            }
        } else if (cmd.questionIds() != null && !cmd.questionIds().isEmpty()) {
            int idx = 0;
            for (Long qId : cmd.questionIds()) {
                if (qId == null) continue;
                Question q = questionService.loadActive(qId);
                ExamQuestion eq = new ExamQuestion();
                eq.setExam(exam);
                eq.setQuestion(q);
                eq.setOrderIndex(idx++);
                eq.setPoints(q.getPoints());
                toSave.add(eq);
                total += q.getPoints();
            }
        }
        examQuestionRepository.saveAll(toSave);
        exam.setTotalPoints(total);
        examRepository.save(exam);
    }

    private ExamDto toExamDto(Exam e, AppUserPrincipal me, boolean includeQuestions) {
        boolean isStudent = me.hasRole("STUDENT");
        boolean showAnswers = !isStudent || e.isResultsPublished();
        long qCount = examQuestionRepository.countByExamIdAndDeletedAtIsNull(e.getId());
        long aCount = attemptRepository.countByExamIdAndDeletedAtIsNull(e.getId());
        List<ExamQuestionDto> questions = includeQuestions
                ? examQuestionRepository.findByExamIdAndDeletedAtIsNullOrderByOrderIndexAscIdAsc(e.getId()).stream()
                        .map(eq -> toExamQuestionDto(eq, showAnswers))
                        .toList()
                : null;
        ExamAttemptDto myAttempt = isStudent
                ? attemptRepository.findByExamIdAndStudentIdAndDeletedAtIsNullOrderByIdDesc(e.getId(), me.userId())
                        .stream().findFirst().map(a -> toAttemptDto(a, me, false)).orElse(null)
                : null;
        return new ExamDto(
                e.getId(),
                orgIdOf(e),
                e.getSchoolClass().getId(),
                e.getSchoolClass().getTitle(),
                e.getTitle(),
                e.getDescription(),
                e.getDurationMinutes(),
                e.getStartsAt() == null ? null : e.getStartsAt().toString(),
                e.getEndsAt() == null ? null : e.getEndsAt().toString(),
                e.getTotalPoints(),
                e.getMaxAttempts(),
                e.isShuffleQuestions(),
                e.getStatus().name(),
                e.isResultsPublished(),
                qCount,
                aCount,
                questions,
                myAttempt,
                e.getCreatedAt() == null ? null : e.getCreatedAt().toString()
        );
    }

    private ExamQuestionDto toExamQuestionDto(ExamQuestion eq, boolean showAnswers) {
        Question q = eq.getQuestion();
        QuestionService.QuestionDto qDto = questionService.toDto(q);
        if (!showAnswers) {
            qDto = new QuestionService.QuestionDto(
                    qDto.id(), qDto.organizationId(), qDto.classId(), qDto.subject(), qDto.grade(), qDto.topic(),
                    qDto.type(), qDto.difficulty(), qDto.content(), qDto.prompt(), qDto.options(),
                    null, null, null, eq.getPoints(), qDto.createdBy(), qDto.createdAt());
        }
        return new ExamQuestionDto(
                eq.getId(),
                q.getId(),
                eq.getOrderIndex(),
                eq.getPoints(),
                qDto,
                q.getType().name(),
                q.getContent(),
                q.getContent(),
                JsonListHelper.fromJson(q.getOptionsJson()),
                showAnswers ? q.getCorrectAnswer() : null,
                showAnswers ? JsonListHelper.fromJson(q.getCorrectAnswersJson()) : null,
                showAnswers ? q.getExplanation() : null
        );
    }

    private ExamAttemptDto toAttemptDto(ExamAttempt a, AppUserPrincipal me, boolean includeDetails) {
        boolean isStudent = me.hasRole("STUDENT");
        boolean showResults = !isStudent || a.isPublished() || a.getExam().isResultsPublished();
        Long remaining = null;
        if (a.getStatus() == ExamAttempt.Status.IN_PROGRESS && a.getExpiresAt() != null) {
            remaining = Math.max(0L, Duration.between(LocalDateTime.now(), a.getExpiresAt()).getSeconds());
        }
        List<ExamAnswerDto> answers = includeDetails
                ? answerRepository.findByAttemptIdAndDeletedAtIsNullOrderByIdAsc(a.getId()).stream()
                        .map(ans -> new ExamAnswerDto(
                                ans.getId(),
                                ans.getQuestion().getId(),
                                ans.getAnswer(),
                                JsonListHelper.fromJson(ans.getSelectedOptionsJson()),
                                ans.getTextAnswer(),
                                showResults ? ans.getIsCorrect() : null,
                                showResults ? ans.getScore() : null,
                                ans.getMaxPoints(),
                                showResults ? ans.getFeedback() : null))
                        .toList()
                : null;
        List<ExamQuestion> orderedQuestions = includeDetails
                ? orderExamQuestionsForAttempt(a)
                : List.of();
        List<ExamQuestionDto> questions = includeDetails
                ? orderedQuestions.stream()
                        .map(eq -> toExamQuestionDto(eq, showResults && a.getStatus() != ExamAttempt.Status.IN_PROGRESS))
                        .toList()
                : null;

        Double totalScore = showResults ? a.getTotalScore() : null;
        return new ExamAttemptDto(
                a.getId(),
                a.getExam().getId(),
                a.getExam().getTitle(),
                a.getStudent().getId(),
                a.getStudent().getFullName(),
                a.getStudent().getEmail(),
                a.getStatus().name(),
                a.getStartedAt().toString(),
                a.getExpiresAt() == null ? null : a.getExpiresAt().toString(),
                a.getSubmittedAt() == null ? null : a.getSubmittedAt().toString(),
                remaining,
                showResults ? a.getObjectiveScore() : null,
                showResults ? a.getEssayScore() : null,
                totalScore,
                totalScore,
                a.getMaxScore(),
                showResults && a.isGraded(),
                a.isPublished() || a.getExam().isResultsPublished(),
                showResults ? a.getFeedback() : null,
                answers,
                questions
        );
    }

    /**
     * Thứ tự câu hỏi hiển thị cho một lượt làm bài: dùng order đã xáo trộn lưu theo lượt
     * (nếu đề bật shuffle), câu hỏi mới thêm vào đề sau khi lượt bắt đầu được giữ ở cuối.
     */
    private List<ExamQuestion> orderExamQuestionsForAttempt(ExamAttempt attempt) {
        List<ExamQuestion> base = examQuestionRepository
                .findByExamIdAndDeletedAtIsNullOrderByOrderIndexAscIdAsc(attempt.getExam().getId());
        if (attempt.getQuestionOrderJson() == null || attempt.getQuestionOrderJson().isBlank()) {
            return base;
        }
        Map<Long, Integer> positionByQuestionId = new HashMap<>();
        List<String> order = JsonListHelper.fromJson(attempt.getQuestionOrderJson());
        for (int i = 0; i < order.size(); i++) {
            try {
                positionByQuestionId.put(Long.parseLong(order.get(i)), i);
            } catch (NumberFormatException ignored) {
                // Bỏ qua phần tử lỗi định dạng trong dữ liệu cũ.
            }
        }
        if (positionByQuestionId.isEmpty()) {
            return base;
        }
        List<ExamQuestion> sorted = new ArrayList<>(base);
        sorted.sort((left, right) -> {
            int lp = positionByQuestionId.getOrDefault(left.getQuestion().getId(), Integer.MAX_VALUE);
            int rp = positionByQuestionId.getOrDefault(right.getQuestion().getId(), Integer.MAX_VALUE);
            if (lp != rp) {
                return Integer.compare(lp, rp);
            }
            return Integer.compare(left.getOrderIndex(), right.getOrderIndex());
        });
        return sorted;
    }

    private Exam loadActive(long examId) {
        return examRepository.findByIdAndDeletedAtIsNull(examId)
                .orElseThrow(() -> ApiException.notFound("Đề thi", examId));
    }

    private ExamAttempt loadAttempt(long attemptId) {
        return attemptRepository.findByIdAndDeletedAtIsNull(attemptId)
                .orElseThrow(() -> ApiException.notFound("Lượt làm bài", attemptId));
    }

    private void requireAttemptOwner(ExamAttempt attempt, AppUserPrincipal me) {
        if (!attempt.getStudent().getId().equals(me.userId()) && !me.isAdmin()) {
            throw ApiException.forbidden("Bạn không phải chủ sở hữu của lượt làm bài này");
        }
    }

    private static Exam.Status parseExamStatus(String raw) {
        try {
            return Exam.Status.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_EXAM_STATUS", "Trạng thái đề thi không hợp lệ: " + raw);
        }
    }

    private static Long orgIdOf(Exam exam) {
        if (exam.getOrganization() != null) return exam.getOrganization().getId();
        return exam.getSchoolClass().getOrganization() == null ? null : exam.getSchoolClass().getOrganization().getId();
    }
}
