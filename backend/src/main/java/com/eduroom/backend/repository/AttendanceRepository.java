package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Attendance;
import com.eduroom.backend.domain.ClassSession;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttendanceRepository extends JpaRepository<Attendance, Long> {

    List<Attendance> findBySessionIdOrderByJoinedAtAsc(Long sessionId);

    Optional<Attendance> findBySessionIdAndUserId(Long sessionId, Long userId);

    long countBySessionId(Long sessionId);

    @Query("""
            select a from Attendance a
            where a.session.schoolClass.id = :classId
              and a.session.deletedAt is null
              and a.session.status <> :cancelledStatus
              and a.session.startsAt between :from and :to
            order by a.user.id asc, a.session.startsAt asc
            """)
    List<Attendance> findByClassAndPeriod(@Param("classId") Long classId,
                                           @Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to,
                                           @Param("cancelledStatus") ClassSession.SessionStatus cancelledStatus);

    @Query("""
            select a from Attendance a
            where a.user.id = :studentId
              and a.session.deletedAt is null
              and a.session.status <> :cancelledStatus
              and a.session.startsAt between :from and :to
            order by a.session.startsAt asc
            """)
    List<Attendance> findByStudentAndPeriod(@Param("studentId") Long studentId,
                                             @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to,
                                             @Param("cancelledStatus") ClassSession.SessionStatus cancelledStatus);
}
