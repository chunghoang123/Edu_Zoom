package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.common.TimeFormatter;
import com.eduroom.backend.domain.Attendance;
import com.eduroom.backend.domain.ChatMessage;
import com.eduroom.backend.domain.ClassSession;
import com.eduroom.backend.domain.Consent;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.SchoolClass;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.realtime.ClassroomRealtimeHub;
import com.eduroom.backend.realtime.WhiteboardState;
import com.eduroom.backend.realtime.WhiteboardStateRepository;
import com.eduroom.backend.repository.AttendanceRepository;
import com.eduroom.backend.repository.ChatMessageRepository;
import com.eduroom.backend.repository.ClassEnrollmentRepository;
import com.eduroom.backend.repository.ClassSessionRepository;
import com.eduroom.backend.repository.ConsentRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import com.eduroom.backend.storage.StorageService;
import com.eduroom.backend.storage.StoredFile;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Buổi học theo lịch tuần, vòng đời buổi học (SCHEDULED → LIVE → ENDED, có thể CANCELLED),
 * điểm danh/giơ tay/micro/camera, chat trong lớp và trạng thái phòng học trực tuyến.
 * Trước khi bật ghi hình có kiểm tra đồng thuận của học sinh (BR-10).
 */
@Service
@Transactional
public class SessionService {

    private static final int LATE_AFTER_MINUTES = 10;

    private final ClassSessionRepository sessionRepository;
    private final AttendanceRepository attendanceRepository;
    private final ClassEnrollmentRepository enrollmentRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ConsentRepository consentRepository;
    private final ClassService classService;
    private final OrganizationService organizationService;
    private final PollService pollService;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final AgoraService agoraService;
    private final ClassroomRealtimeHub realtimeHub;
    private final WhiteboardStateRepository whiteboardStateRepository;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;

    public SessionService(ClassSessionRepository sessionRepository,
                          AttendanceRepository attendanceRepository,
                          ClassEnrollmentRepository enrollmentRepository,
                          ChatMessageRepository chatMessageRepository,
                          ConsentRepository consentRepository,
                          ClassService classService,
                          OrganizationService organizationService,
                          PollService pollService,
                          AuditService auditService,
                          NotificationService notificationService,
                          AgoraService agoraService,
                          ClassroomRealtimeHub realtimeHub,
                          WhiteboardStateRepository whiteboardStateRepository,
                          StorageService storageService,
                          ObjectMapper objectMapper) {
        this.sessionRepository = sessionRepository;
        this.attendanceRepository = attendanceRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.consentRepository = consentRepository;
        this.classService = classService;
        this.organizationService = organizationService;
        this.pollService = pollService;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.agoraService = agoraService;
        this.realtimeHub = realtimeHub;
        this.whiteboardStateRepository = whiteboardStateRepository;
        this.storageService = storageService;
        this.objectMapper = objectMapper;
    }

    /** Định dạng khớp ScheduleItem của giao diện (ngày Thứ 2 = 0). */
    public record ScheduleDto(String id, String title, String className, String start, String end,
                              int day, String room, String color, String status) {
    }

    public record SessionDto(Long id, Long classId, String title, String startsAt, String endsAt,
                             String room, String status, boolean recording, String agoraChannelName,
                             String recordingId, String recordingStatus) {
    }

    public record WhiteboardStateDto(Long id, Long sessionId, String pagesJson, int currentPage,
                                     boolean allowStudentDraw, List<Long> allowedStudentIds,
                                     String snapshotKey, String snapshotUrl, String updatedAt) {
    }

    public record SaveWhiteboardCommand(String pagesJson, Integer currentPage,
                                        Boolean allowStudentDraw, List<Long> allowedStudentIds) {
    }

    public record ParticipantDto(String id, String name, String role, boolean mic, boolean hand,
                                 boolean camera, String attendanceStatus, long durationMinutes) {
    }

    public record AttendanceDto(Long id, Long sessionId, Long userId, boolean mic, boolean camera,
                                boolean hand, String status, long durationSeconds) {
    }

    public record SessionMessageDto(String id, String author, String text, String time, boolean mine) {
    }

    public record SessionStateDto(SessionDto session, List<ParticipantDto> participants,
                                  List<SessionMessageDto> messages, PollService.PollDto poll) {
    }

    public record CreateSessionCommand(Long classId, String title, LocalDateTime startsAt,
                                       LocalDateTime endsAt, String room) {
    }

    @Transactional(readOnly = true)
    public List<ScheduleDto> week(AppUserPrincipal me, LocalDate date) {
        LocalDate monday = date.with(java.time.DayOfWeek.MONDAY);
        LocalDateTime from = monday.atStartOfDay();
        LocalDateTime to = monday.plusDays(7).atStartOfDay().minusNanos(1);
        Set<Long> accessibleClassIds = classService.accessibleClasses(me).stream()
                .map(SchoolClass::getId)
                .collect(Collectors.toSet());
        return sessionRepository.findByStartsAtBetweenAndDeletedAtIsNullOrderByStartsAtAsc(from, to).stream()
                .filter(session -> me.isAdmin() || accessibleClassIds.contains(session.getSchoolClass().getId()))
                .map(this::toScheduleDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SessionDto> listByClass(AppUserPrincipal me, long classId) {
        SchoolClass schoolClass = classService.loadActive(classId);
        classService.requireReadAccess(schoolClass, me);
        return sessionRepository.findBySchoolClassIdAndDeletedAtIsNullOrderByStartsAtAsc(classId).stream()
                .map(this::toDto)
                .toList();
    }

    public SessionDto create(AppUserPrincipal me, CreateSessionCommand command) {
        SchoolClass schoolClass = classService.loadActive(command.classId());
        classService.requireClassOwner(schoolClass, me);
        if (command.startsAt() == null || command.endsAt() == null
                || !command.endsAt().isAfter(command.startsAt())) {
            throw ApiException.badRequest("INVALID_TIME_RANGE", "Thời gian kết thúc phải sau thời gian bắt đầu");
        }
        ensureNoConflict(schoolClass, command.startsAt(), command.endsAt(), command.room(), null);

        ClassSession session = new ClassSession();
        session.setSchoolClass(schoolClass);
        session.setTitle(isBlank(command.title()) ? schoolClass.getTitle() : command.title().trim());
        session.setStartsAt(command.startsAt());
        session.setEndsAt(command.endsAt());
        session.setRoom(isBlank(command.room()) ? null : command.room().trim());
        session.setStatus(ClassSession.SessionStatus.SCHEDULED);
        session.setRecording(false);
        sessionRepository.save(session);
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "SESSION_CREATED", "Session", session.getId(), session.getTitle());
        notificationService.notifyStudents(me, schoolClass.getOrganization(), enrolledStudents(schoolClass.getId()),
                "SESSION_CREATED", "Buổi học mới", session.getTitle(), "Session", session.getId());
        return toDto(session);
    }

    public SessionDto start(long sessionId, AppUserPrincipal me, boolean recordingRequested) {
        ClassSession session = loadSession(sessionId);
        classService.requireClassOwner(session.getSchoolClass(), me);
        if (session.getStatus() != ClassSession.SessionStatus.SCHEDULED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Buổi học không ở trạng thái chờ bắt đầu");
        }
        if (recordingRequested) {
            requireRecordingConsents(session);
            startCloudRecordingForSession(session, me);
        }
        session.setStatus(ClassSession.SessionStatus.LIVE);
        session.setStartedAt(LocalDateTime.now());
        sessionRepository.save(session);
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "SESSION_STARTED", "Session", session.getId(),
                session.isRecording() ? "recording=on" : "recording=off");
        SessionDto dto = toDto(session);
        realtimeHub.broadcastToSession(session.getId(), "session-updated", dto);
        return dto;
    }

    public SessionDto end(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        classService.requireClassOwner(session.getSchoolClass(), me);
        if (session.getStatus() != ClassSession.SessionStatus.LIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Buổi học chưa bắt đầu");
        }
        closeSession(session, LocalDateTime.now());
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "SESSION_ENDED", "Session", session.getId(), session.getTitle());
        SessionDto dto = toDto(session);
        realtimeHub.broadcastToSession(session.getId(), "session-updated", dto);
        return dto;
    }

    /** Hủy buổi học đã lên lịch (BR-02: buổi CANCELLED không chặn lịch mới). */
    public SessionDto cancel(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        classService.requireClassOwner(session.getSchoolClass(), me);
        if (session.getStatus() != ClassSession.SessionStatus.SCHEDULED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Chỉ có thể hủy buổi học đang ở trạng thái chờ bắt đầu");
        }
        session.setStatus(ClassSession.SessionStatus.CANCELLED);
        sessionRepository.save(session);
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "SESSION_CANCELLED", "Session", session.getId(), session.getTitle());
        notificationService.notifyStudents(me, session.getSchoolClass().getOrganization(),
                enrolledStudents(session.getSchoolClass().getId()),
                "SESSION_CANCELLED", "Buổi học đã hủy", session.getTitle(), "Session", session.getId());
        return toDto(session);
    }

    public AttendanceDto join(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        if (session.getStatus() != ClassSession.SessionStatus.LIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "SESSION_NOT_LIVE",
                    "Buổi học chưa bắt đầu hoặc đã kết thúc");
        }
        User user = classService.loadUser(me.userId());
        LocalDateTime now = LocalDateTime.now();
        Attendance attendance = attendanceRepository.findBySessionIdAndUserId(sessionId, me.userId())
                .orElseGet(() -> {
                    Attendance created = new Attendance();
                    created.setSession(session);
                    created.setUser(user);
                    return created;
                });
        boolean firstJoin = attendance.getJoinedAt() == null;
        if (firstJoin) {
            attendance.setJoinedAt(now);
            attendance.setStatus(now.isAfter(session.getStartsAt().plusMinutes(LATE_AFTER_MINUTES))
                    ? Attendance.Status.LATE
                    : Attendance.Status.PRESENT);
        } else if (attendance.getStatus() == Attendance.Status.ABSENT
                || attendance.getStatus() == Attendance.Status.EXCUSED) {
            attendance.setStatus(now.isAfter(session.getStartsAt().plusMinutes(LATE_AFTER_MINUTES))
                    ? Attendance.Status.LATE
                    : Attendance.Status.PRESENT);
        }
        attendance.setLastJoinedAt(now);
        attendance.setLeftAt(null);
        if (firstJoin && session.getSchoolClass().getTeacher().getId().equals(me.userId())) {
            attendance.setMicOn(true);
            attendance.setCameraOn(true);
        }
        attendanceRepository.save(attendance);
        AttendanceDto dto = toAttendanceDto(attendance);
        realtimeHub.broadcastToSession(sessionId, "attendance-updated", dto);
        return dto;
    }

    public AttendanceDto leave(long sessionId, AppUserPrincipal me) {
        loadSession(sessionId);
        Attendance attendance = attendanceRepository.findBySessionIdAndUserId(sessionId, me.userId())
                .orElseThrow(() -> ApiException.notFound("Bản ghi điểm danh của bạn trong buổi học", sessionId));
        closeAttendance(attendance, LocalDateTime.now());
        AttendanceDto dto = toAttendanceDto(attendance);
        realtimeHub.broadcastToSession(sessionId, "attendance-updated", dto);
        return dto;
    }

    public AttendanceDto updateMyAttendance(long sessionId, AppUserPrincipal me,
                                            Boolean mic, Boolean camera, Boolean hand) {
        loadSession(sessionId);
        Attendance attendance = attendanceRepository.findBySessionIdAndUserId(sessionId, me.userId())
                .orElseThrow(() -> ApiException.notFound("Bản ghi điểm danh của bạn trong buổi học", sessionId));
        if (mic != null) attendance.setMicOn(mic);
        if (camera != null) attendance.setCameraOn(camera);
        if (hand != null) attendance.setHandRaised(hand);
        attendanceRepository.save(attendance);
        AttendanceDto dto = toAttendanceDto(attendance);
        realtimeHub.broadcastToSession(sessionId, "attendance-updated", dto);
        return dto;
    }

    /** Giáo viên/trợ giảng đánh dấu thủ công có phép/vắng cho một học sinh. */
    public AttendanceDto markAttendance(long sessionId, long userId, AppUserPrincipal me, String rawStatus) {
        ClassSession session = loadSession(sessionId);
        classService.requireClassStaff(session.getSchoolClass(), me);
        Attendance.Status status;
        try {
            status = Attendance.Status.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw ApiException.badRequest("INVALID_ATTENDANCE_STATUS",
                    "Trạng thái điểm danh không hợp lệ: " + rawStatus);
        }
        User user = classService.loadUser(userId);
        classService.requireAttendanceRecorder(session.getSchoolClass(), userId, me);
        Attendance attendance = attendanceRepository.findBySessionIdAndUserId(sessionId, userId)
                .orElseGet(() -> {
                    Attendance created = new Attendance();
                    created.setSession(session);
                    created.setUser(user);
                    return created;
                });
        attendance.setStatus(status);
        if (status == Attendance.Status.ABSENT || status == Attendance.Status.EXCUSED) {
            closeAttendance(attendance, LocalDateTime.now());
        }
        attendanceRepository.save(attendance);
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "ATTENDANCE_MARKED", "Session", sessionId,
                user.getEmail() + " → " + status);
        return toAttendanceDto(attendance);
    }

    @Transactional(readOnly = true)
    public List<ParticipantDto> participants(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        return attendanceRepository.findBySessionIdOrderByJoinedAtAsc(sessionId).stream()
                .sorted(Comparator
                        .comparing((Attendance a) -> !isStaff(a.getUser()))
                        .thenComparing(Attendance::getJoinedAt,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .map(a -> new ParticipantDto(
                        String.valueOf(a.getUser().getId()),
                        a.getUser().getFullName(),
                        a.getUser().getRole().name().toLowerCase(Locale.ROOT),
                        a.isMicOn(),
                        a.isHandRaised(),
                        a.isCameraOn(),
                        a.getStatus().name().toLowerCase(Locale.ROOT),
                        a.getDurationSeconds() / 60))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SessionMessageDto> messages(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        return chatMessageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId).stream()
                .map(message -> toMessageDto(message, me))
                .toList();
    }

    public SessionMessageDto postMessage(long sessionId, AppUserPrincipal me, String body) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        ChatMessage message = new ChatMessage();
        message.setSession(session);
        message.setSender(classService.loadUser(me.userId()));
        message.setBody(body.trim());
        chatMessageRepository.save(message);
        SessionMessageDto dto = toMessageDto(message, me);
        realtimeHub.broadcastToSession(sessionId, "chat-message", dto);
        return dto;
    }

    @Transactional(readOnly = true)
    public SessionStateDto state(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        return new SessionStateDto(
                toDto(session),
                participants(sessionId, me),
                messages(sessionId, me),
                pollService.latestForSession(sessionId, me));
    }

    @Transactional(readOnly = true)
    public boolean canAccessSession(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        return canAccess(session, me);
    }

    public boolean canAccess(ClassSession session, AppUserPrincipal me) {
        if (me.isAdmin()) {
            return true;
        }
        SchoolClass schoolClass = session.getSchoolClass();
        if (schoolClass.getTeacher().getId().equals(me.userId())) {
            return true;
        }
        if (enrollmentRepository.existsBySchoolClassIdAndStudentId(schoolClass.getId(), me.userId())) {
            return true;
        }
        if (schoolClass.getOrganization() != null
                && organizationService.isOrgStaff(schoolClass.getOrganization().getId(), me)) {
            return true;
        }
        return false;
    }

    private void requireAccess(ClassSession session, AppUserPrincipal me) {
        if (!canAccess(session, me)) {
            throw ApiException.forbidden("Bạn không tham gia buổi học này");
        }
    }

    private void ensureNoConflict(SchoolClass schoolClass, LocalDateTime startsAt, LocalDateTime endsAt,
                                  String room, Long excludeId) {
        Long orgId = schoolClass.getOrganization() == null ? null : schoolClass.getOrganization().getId();
        List<ClassSession> conflicts = sessionRepository.findConflicts(
                schoolClass.getTeacher().getId(),
                orgId,
                isBlank(room) ? null : room.trim(),
                startsAt, endsAt, excludeId, ClassSession.SessionStatus.CANCELLED);
        if (!conflicts.isEmpty()) {
            ClassSession first = conflicts.get(0);
            throw new ApiException(HttpStatus.CONFLICT, "SCHEDULE_CONFLICT",
                    "Trùng lịch với buổi \"" + first.getTitle() + "\" ("
                            + TimeFormatter.clockLabel(first.getStartsAt()) + " – "
                            + TimeFormatter.clockLabel(first.getEndsAt())
                            + (first.getRoom() == null ? "" : ", " + first.getRoom()) + ") — BR-02");
        }
    }

    private List<User> enrolledStudents(long classId) {
        return enrollmentRepository.findBySchoolClassIdOrderByIdAsc(classId).stream()
                .map(enrollment -> enrollment.getStudent())
                .toList();
    }

    private void requireRecordingConsents(ClassSession session) {
        // Cờ của tổ chức chặn cứng trước cả kiểm tra đồng thuận từng học sinh (FR-ORG-11).
        Organization organization = session.getSchoolClass().getOrganization();
        if (organization != null && Boolean.FALSE.equals(organization.isAllowRecording())) {
            throw ApiException.badRequest("RECORDING_DISABLED_BY_ORG",
                    "Tổ chức đã tắt tính năng ghi hình (FR-ORG-11)");
        }
        Long organizationId = organization == null ? null : organization.getId();
        List<Long> missingStudentIds = enrollmentRepository
                .findBySchoolClassIdOrderByIdAsc(session.getSchoolClass().getId()).stream()
                .map(e -> e.getStudent().getId())
                .filter(studentId -> !hasValidRecordingConsent(studentId, session.getId(), organizationId))
                .toList();
        if (!missingStudentIds.isEmpty()) {
            throw ApiException.badRequest("CONSENT_REQUIRED",
                    "Còn " + missingStudentIds.size() + " học sinh chưa đồng thuận ghi hình buổi học này (BR-10)");
        }
    }

    /**
     * Ưu tiên theo buổi: bản ghi theo đúng buổi học (kể cả WITHDRAWN) quyết định kết quả;
     * chưa có bản theo buổi thì consent toàn cục VALID phải thuộc ĐÚNG tổ chức của buổi học
     * mới tính là đạt (BR-10, cô lập đa tổ chức). Bản ghi cũ chưa có tổ chức (org=null,
     * từ trước khi có cột org_id) vẫn được chấp nhận để tương thích dữ liệu cũ.
     */
    private boolean hasValidRecordingConsent(long studentId, long sessionId, Long organizationId) {
        Optional<Consent> perSession = consentRepository
                .findFirstByUserIdAndSessionIdAndPurposeOrderByDecidedAtDesc(studentId, sessionId, "RECORDING");
        if (perSession.isPresent()) {
            return perSession.get().isGranted();
        }
        if (organizationId == null) {
            return consentRepository.existsByUserIdAndPurposeAndGrantedTrueAndSessionIsNull(studentId, "RECORDING");
        }
        return consentRepository.existsByUserIdAndOrganizationIdAndPurposeAndGrantedTrueAndSessionIsNull(
                        studentId, organizationId, "RECORDING")
                || consentRepository.existsByUserIdAndPurposeAndGrantedTrueAndSessionIsNullAndOrganizationIsNull(
                        studentId, "RECORDING");
    }

    /**
     * Lấy hoặc tạo Agora token cho buổi học. Tự tạo channel_name nếu chưa có.
     * Chỉ thành viên buổi học mới được lấy token.
     */
    public AgoraService.AgoraTokenDto getOrCreateAgoraToken(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        if (session.getStatus() == ClassSession.SessionStatus.ENDED
                || session.getStatus() == ClassSession.SessionStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Buổi học đã kết thúc hoặc bị hủy");
        }

        String channelName = session.getAgoraChannelName();
        if (channelName == null || channelName.isBlank()) {
            channelName = "eduroom-session-" + sessionId;
            session.setAgoraChannelName(channelName);
            sessionRepository.save(session);
        }

        return agoraService.createToken(sessionId, channelName, me);
    }

    /**
     * Bắt đầu ghi hình cho buổi học. Chỉ giáo viên lớp và chỉ khi đã có Consent hợp lệ.
     */
    public void startRecording(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        classService.requireClassOwner(session.getSchoolClass(), me);
        if (session.getStatus() != ClassSession.SessionStatus.LIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Buổi học chưa bắt đầu");
        }
        requireRecordingConsents(session);

        startCloudRecordingForSession(session, me);
        sessionRepository.save(session);
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "SESSION_RECORDING_START", "Session", session.getId(),
                "Ghi hình bắt đầu: " + session.getTitle() + " (recordingId=" + session.getRecordingId() + ")");
        realtimeHub.broadcastToSession(session.getId(), "session-updated", toDto(session));
    }

    /**
     * Dừng ghi hình cho buổi học. Chỉ giáo viên lớp.
     */
    public void stopRecording(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        classService.requireClassOwner(session.getSchoolClass(), me);
        if (session.getStatus() != ClassSession.SessionStatus.LIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Buổi học chưa bắt đầu");
        }
        stopCloudRecordingForSession(session);
        sessionRepository.save(session);
        auditService.record(me.userId(), orgIdOf(session.getSchoolClass()), "SESSION_RECORDING_STOP", "Session", session.getId(),
                "Ghi hình kết thúc: " + session.getTitle() + " (recordingId=" + session.getRecordingId() + ")");
        realtimeHub.broadcastToSession(session.getId(), "session-updated", toDto(session));
    }

    @Transactional(readOnly = true)
    public WhiteboardStateDto getWhiteboard(long sessionId, AppUserPrincipal me) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        return whiteboardStateRepository.findBySessionIdAndDeletedAtIsNull(sessionId)
                .map(this::toWhiteboardDto)
                .orElseGet(() -> new WhiteboardStateDto(
                        null,
                        sessionId,
                        "[]",
                        0,
                        false,
                        List.of(),
                        null,
                        null,
                        null));
    }

    public WhiteboardStateDto saveWhiteboard(long sessionId, AppUserPrincipal me, SaveWhiteboardCommand command) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        WhiteboardState state = whiteboardStateRepository.findBySessionIdAndDeletedAtIsNull(sessionId)
                .orElseGet(() -> {
                    WhiteboardState created = new WhiteboardState();
                    created.setSession(session);
                    return created;
                });

        boolean isStaff = isClassStaff(session.getSchoolClass(), me);
        List<Long> currentAllowed = parseAllowedIds(state.getAllowedStudentIdsJson());
        if (!isStaff && !state.isAllowStudentDraw() && !currentAllowed.contains(me.userId())) {
            throw ApiException.forbidden("Bạn không có quyền chỉnh sửa bảng trắng trong buổi học này");
        }

        if (command != null) {
            if (command.pagesJson() != null) {
                state.setPagesJson(command.pagesJson());
            }
            if (command.currentPage() != null && command.currentPage() >= 0) {
                state.setCurrentPage(command.currentPage());
            }
            if (isStaff) {
                if (command.allowStudentDraw() != null) {
                    state.setAllowStudentDraw(command.allowStudentDraw());
                }
                if (command.allowedStudentIds() != null) {
                    state.setAllowedStudentIdsJson(serializeAllowedIds(command.allowedStudentIds()));
                }
            }
        }
        whiteboardStateRepository.save(state);
        WhiteboardStateDto dto = toWhiteboardDto(state);
        realtimeHub.broadcastToSession(sessionId, "whiteboard-updated", dto);
        return dto;
    }

    public WhiteboardStateDto saveWhiteboardSnapshot(long sessionId, AppUserPrincipal me, MultipartFile file) {
        ClassSession session = loadSession(sessionId);
        requireAccess(session, me);
        WhiteboardState state = whiteboardStateRepository.findBySessionIdAndDeletedAtIsNull(sessionId)
                .orElseGet(() -> {
                    WhiteboardState created = new WhiteboardState();
                    created.setSession(session);
                    return created;
                });

        boolean isStaff = isClassStaff(session.getSchoolClass(), me);
        List<Long> currentAllowed = parseAllowedIds(state.getAllowedStudentIdsJson());
        if (!isStaff && !state.isAllowStudentDraw() && !currentAllowed.contains(me.userId())) {
            throw ApiException.forbidden("Bạn không có quyền lưu ảnh bảng trắng trong buổi học này");
        }

        StoredFile stored = storageService.store(file, "whiteboard/session-" + sessionId);
        state.setSnapshotKey(stored.storageKey());
        whiteboardStateRepository.save(state);
        WhiteboardStateDto dto = toWhiteboardDto(state);
        realtimeHub.broadcastToSession(sessionId, "whiteboard-updated", dto);
        return dto;
    }

    private void startCloudRecordingForSession(ClassSession session, AppUserPrincipal me) {
        String channelName = session.getAgoraChannelName();
        if (channelName == null || channelName.isBlank()) {
            channelName = "eduroom-session-" + session.getId();
            session.setAgoraChannelName(channelName);
        }
        AgoraService.CloudRecordingStartResult result = agoraService.startCloudRecording(session.getId(), channelName);
        session.setRecording(true);
        session.setRecordingResourceId(result.resourceId());
        session.setRecordingId(result.recordingId());
        session.setRecordingStatus(result.status());
    }

    private void stopCloudRecordingForSession(ClassSession session) {
        if (session.getRecordingId() != null && !session.getRecordingId().isBlank()) {
            String channelName = session.getAgoraChannelName();
            if (channelName == null || channelName.isBlank()) {
                channelName = "eduroom-session-" + session.getId();
            }
            AgoraService.CloudRecordingStopResult result = agoraService.stopCloudRecording(
                    channelName, session.getRecordingResourceId(), session.getRecordingId());
            session.setRecordingStatus(result.status());
        } else {
            session.setRecordingStatus("STOPPED");
        }
        session.setRecording(false);
    }

    private void closeSession(ClassSession session, LocalDateTime now) {
        session.setStatus(ClassSession.SessionStatus.ENDED);
        session.setEndedAt(now);
        if (session.isRecording()) {
            try {
                stopCloudRecordingForSession(session);
            } catch (RuntimeException ignored) {
                session.setRecording(false);
                session.setRecordingStatus("STOPPED");
            }
        } else {
            session.setRecording(false);
        }
        sessionRepository.save(session);
        attendanceRepository.findBySessionIdOrderByJoinedAtAsc(session.getId()).forEach(attendance ->
                closeAttendance(attendance, now));
    }

    private void closeAttendance(Attendance attendance, LocalDateTime now) {
        if (attendance.getLastJoinedAt() != null) {
            long seconds = Math.max(0, Duration.between(attendance.getLastJoinedAt(), now).getSeconds());
            attendance.setDurationSeconds(attendance.getDurationSeconds() + seconds);
            attendance.setLastJoinedAt(null);
        }
        if (attendance.getLeftAt() == null) {
            attendance.setLeftAt(now);
        }
        attendanceRepository.save(attendance);
    }

    private boolean isStaff(User user) {
        return user.getRole() == User.Role.TEACHER
                || user.getRole() == User.Role.ASSISTANT
                || user.getRole() == User.Role.ADMIN;
    }

    private ScheduleDto toScheduleDto(ClassSession session) {
        SchoolClass schoolClass = session.getSchoolClass();
        String displayStatus = switch (session.getStatus()) {
            case LIVE -> "live";
            case CANCELLED -> "cancelled";
            default -> null;
        };
        return new ScheduleDto(
                String.valueOf(session.getId()),
                session.getTitle(),
                schoolClass.getGrade(),
                TimeFormatter.clockLabel(session.getStartsAt()),
                TimeFormatter.clockLabel(session.getEndsAt()),
                session.getStartsAt().getDayOfWeek().getValue() - 1,
                session.getRoom(),
                schoolClass.getAccent(),
                displayStatus);
    }

    private SessionDto toDto(ClassSession session) {
        return new SessionDto(
                session.getId(),
                session.getSchoolClass().getId(),
                session.getTitle(),
                session.getStartsAt() == null ? null : session.getStartsAt().toString(),
                session.getEndsAt() == null ? null : session.getEndsAt().toString(),
                session.getRoom(),
                session.getStatus().name().toLowerCase(Locale.ROOT),
                session.isRecording(),
                session.getAgoraChannelName(),
                session.getRecordingId(),
                session.getRecordingStatus());
    }

    private WhiteboardStateDto toWhiteboardDto(WhiteboardState state) {
        String snapshotKey = state.getSnapshotKey();
        String snapshotUrl = (snapshotKey == null || snapshotKey.isBlank())
                ? null
                : "/api/files/download?key=" + URLEncoder.encode(snapshotKey, StandardCharsets.UTF_8);
        return new WhiteboardStateDto(
                state.getId(),
                state.getSession().getId(),
                state.getPagesJson() == null ? "[]" : state.getPagesJson(),
                state.getCurrentPage(),
                state.isAllowStudentDraw(),
                parseAllowedIds(state.getAllowedStudentIdsJson()),
                snapshotKey,
                snapshotUrl,
                state.getUpdatedAt() == null ? null : state.getUpdatedAt().toString());
    }

    private boolean isClassStaff(SchoolClass schoolClass, AppUserPrincipal me) {
        if (me.isAdmin() || schoolClass.getTeacher().getId().equals(me.userId())) {
            return true;
        }
        return schoolClass.getOrganization() != null
                && organizationService.isOrgStaff(schoolClass.getOrganization().getId(), me);
    }

    private List<Long> parseAllowedIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> parsed = objectMapper.readValue(json, new TypeReference<List<Long>>() {});
            return parsed == null ? List.of() : parsed;
        } catch (JacksonException e) {
            return List.of();
        }
    }

    private String serializeAllowedIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(new ArrayList<>(ids.stream().distinct().toList()));
        } catch (JacksonException e) {
            return "[]";
        }
    }

    private AttendanceDto toAttendanceDto(Attendance attendance) {
        return new AttendanceDto(
                attendance.getId(),
                attendance.getSession().getId(),
                attendance.getUser().getId(),
                attendance.isMicOn(),
                attendance.isCameraOn(),
                attendance.isHandRaised(),
                attendance.getStatus().name().toLowerCase(Locale.ROOT),
                attendance.getDurationSeconds());
    }

    private SessionMessageDto toMessageDto(ChatMessage message, AppUserPrincipal me) {
        return new SessionMessageDto(
                String.valueOf(message.getId()),
                message.getSender().getFullName(),
                message.getBody(),
                TimeFormatter.clockLabel(message.getCreatedAt()),
                message.getSender().getId().equals(me.userId()));
    }

    private ClassSession loadSession(long sessionId) {
        return sessionRepository.findByIdAndDeletedAtIsNull(sessionId)
                .orElseThrow(() -> ApiException.notFound("Buổi học", sessionId));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static Long orgIdOf(com.eduroom.backend.domain.SchoolClass schoolClass) {
        return schoolClass == null || schoolClass.getOrganization() == null
                ? null : schoolClass.getOrganization().getId();
    }
}
