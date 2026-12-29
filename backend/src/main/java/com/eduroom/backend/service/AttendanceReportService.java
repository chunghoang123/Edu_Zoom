package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.domain.Attendance;
import com.eduroom.backend.domain.ClassEnrollment;
import com.eduroom.backend.domain.ClassSession;
import com.eduroom.backend.domain.SchoolClass;
import com.eduroom.backend.repository.AttendanceRepository;
import com.eduroom.backend.repository.ClassEnrollmentRepository;
import com.eduroom.backend.repository.ClassSessionRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Báo cáo điểm danh theo học sinh/lớp/khoảng thời gian (FR-RPT-01).
 * Chỉ giáo viên phụ trách, quản trị tổ chức hoặc chính học sinh được xem dữ liệu
 * của mình (FR-RPT-06).
 */
@Service
@Transactional(readOnly = true)
public class AttendanceReportService {

    private final AttendanceRepository attendanceRepository;
    private final ClassSessionRepository sessionRepository;
    private final ClassEnrollmentRepository enrollmentRepository;
    private final ClassService classService;

    public AttendanceReportService(AttendanceRepository attendanceRepository,
                                   ClassSessionRepository sessionRepository,
                                   ClassEnrollmentRepository enrollmentRepository,
                                   ClassService classService) {
        this.attendanceRepository = attendanceRepository;
        this.sessionRepository = sessionRepository;
        this.enrollmentRepository = enrollmentRepository;
        this.classService = classService;
    }

    public record StudentAttendanceDto(Long studentId, String studentName, String email,
                                       int sessions, int present, int late, int absent, int excused,
                                       long totalMinutes, double attendanceRate) {
    }

    public record ClassAttendanceReport(Long classId, String className, String from, String to,
                                        int sessionCount, List<StudentAttendanceDto> students) {
    }

    public record StudentAttendanceReport(Long studentId, String studentName, String from, String to,
                                          int sessionCount, int present, int late, int absent, int excused,
                                          long totalMinutes, double attendanceRate,
                                          List<ClassAttendanceReport> byClass) {
    }

    public ClassAttendanceReport byClass(long classId, LocalDate from, LocalDate to, AppUserPrincipal me) {
        SchoolClass schoolClass = classService.loadActive(classId);
        boolean selfOnly = me.hasRole("STUDENT");
        if (!selfOnly) {
            classService.requireClassStaff(schoolClass, me);
        } else if (!enrollmentRepository.existsBySchoolClassIdAndStudentId(classId, me.userId())) {
            throw ApiException.forbidden("Bạn không thuộc lớp này");
        }
        LocalDateTime start = startOf(from);
        LocalDateTime end = endOf(to);
        List<ClassSession> sessions = countableSessions(classId, start, end);
        List<ClassEnrollment> enrollments = enrollmentRepository.findBySchoolClassIdOrderByIdAsc(classId).stream()
                .filter(enrollment -> !selfOnly || enrollment.getStudent().getId().equals(me.userId()))
                .toList();
        Map<Long, List<Attendance>> byStudent = new LinkedHashMap<>();
        for (Attendance attendance : attendanceRepository.findByClassAndPeriod(
                classId, start, end, ClassSession.SessionStatus.CANCELLED)) {
            byStudent.computeIfAbsent(attendance.getUser().getId(), key -> new ArrayList<>()).add(attendance);
        }
        List<StudentAttendanceDto> students = enrollments.stream()
                .map(enrollment -> summarize(enrollment.getStudent().getId(),
                        enrollment.getStudent().getFullName(), enrollment.getStudent().getEmail(),
                        sessions.size(), byStudent.getOrDefault(enrollment.getStudent().getId(), List.of())))
                .sorted(Comparator.comparing(StudentAttendanceDto::studentName))
                .toList();
        return new ClassAttendanceReport(classId, schoolClass.getTitle(), start.toLocalDate().toString(),
                end.toLocalDate().toString(), sessions.size(), students);
    }

    public StudentAttendanceReport byStudent(long studentId, LocalDate from, LocalDate to,
                                             AppUserPrincipal me) {
        Set<Long> allowedClassIds = null;
        if (me.userId() != studentId && !me.isAdmin()) {
            // Giáo viên chỉ được xem học sinh thuộc lớp mình dạy (FR-RPT-06).
            List<SchoolClass> accessible = classService.accessibleClasses(me);
            boolean teachesStudent = accessible.stream()
                    .anyMatch(schoolClass -> schoolClass.getTeacher().getId().equals(me.userId())
                            && enrollmentRepository.existsBySchoolClassIdAndStudentId(
                                    schoolClass.getId(), studentId));
            if (!teachesStudent) {
                throw ApiException.forbidden("Bạn không có quyền xem báo cáo của học sinh này");
            }
            allowedClassIds = accessible.stream().map(SchoolClass::getId).collect(Collectors.toSet());
        }
        var student = classService.loadUser(studentId);
        LocalDateTime start = startOf(from);
        LocalDateTime end = endOf(to);
        String fromLabel = start.toLocalDate().toString();
        String toLabel = end.toLocalDate().toString();

        Set<Long> filterClassIds = allowedClassIds;
        List<SchoolClass> enrolledClasses = enrollmentRepository
                .findByStudentIdAndSchoolClassDeletedAtIsNullOrderByIdAsc(studentId).stream()
                .map(ClassEnrollment::getSchoolClass)
                .filter(schoolClass -> filterClassIds == null || filterClassIds.contains(schoolClass.getId()))
                .toList();

        List<Attendance> records = attendanceRepository.findByStudentAndPeriod(
                studentId, start, end, ClassSession.SessionStatus.CANCELLED);
        Map<Long, List<Attendance>> recordsByClass = new LinkedHashMap<>();
        for (Attendance attendance : records) {
            recordsByClass.computeIfAbsent(
                    attendance.getSession().getSchoolClass().getId(), key -> new ArrayList<>()).add(attendance);
        }

        int totalSessions = 0;
        List<Attendance> countedRecords = new ArrayList<>();
        List<ClassAttendanceReport> byClass = new ArrayList<>();
        for (SchoolClass schoolClass : enrolledClasses) {
            List<ClassSession> classSessions = countableSessions(schoolClass.getId(), start, end);
            List<Attendance> classRecords = recordsByClass.getOrDefault(schoolClass.getId(), List.of());
            StudentAttendanceDto classSummary = summarize(
                    studentId, student.getFullName(), student.getEmail(), classSessions.size(), classRecords);
            byClass.add(new ClassAttendanceReport(
                    schoolClass.getId(), schoolClass.getTitle(), fromLabel, toLabel,
                    classSessions.size(), List.of(classSummary)));
            totalSessions += classSessions.size();
            countedRecords.addAll(classRecords);
        }

        StudentAttendanceDto summary = summarize(
                studentId, student.getFullName(), student.getEmail(), totalSessions, countedRecords);
        return new StudentAttendanceReport(studentId, student.getFullName(),
                fromLabel, toLabel,
                summary.sessions(), summary.present(), summary.late(), summary.absent(), summary.excused(),
                summary.totalMinutes(), summary.attendanceRate(), byClass);
    }

    private List<ClassSession> countableSessions(long classId, LocalDateTime from, LocalDateTime to) {
        return sessionRepository.findBySchoolClassIdAndStartsAtBetweenAndDeletedAtIsNullOrderByStartsAtAsc(
                        classId, from, to).stream()
                .filter(session -> session.getStatus() != ClassSession.SessionStatus.CANCELLED)
                .toList();
    }

    private StudentAttendanceDto summarize(Long studentId, String name, String email, int sessionCount,
                                           List<Attendance> records) {
        int present = 0;
        int late = 0;
        int absent = 0;
        int excused = 0;
        long totalSeconds = 0;
        for (Attendance record : records) {
            switch (record.getStatus()) {
                case PRESENT -> present++;
                case LATE -> late++;
                case EXCUSED -> excused++;
                case ABSENT -> absent++;
            }
            totalSeconds += record.getDurationSeconds();
        }
        int recorded = present + late + absent + excused;
        absent += Math.max(0, sessionCount - recorded);
        double rate = sessionCount == 0 ? 0 : (present + late) * 100.0 / sessionCount;
        return new StudentAttendanceDto(studentId, name, email, sessionCount, present, late, absent,
                excused, totalSeconds / 60, Math.round(rate * 10.0) / 10.0);
    }

    private static LocalDateTime startOf(LocalDate date) {
        return (date == null ? LocalDate.now().minusDays(30) : date).atStartOfDay();
    }

    private static LocalDateTime endOf(LocalDate date) {
        return (date == null ? LocalDate.now() : date).atTime(LocalTime.MAX);
    }
}
