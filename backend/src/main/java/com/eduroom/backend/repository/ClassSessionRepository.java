package com.eduroom.backend.repository;

import com.eduroom.backend.domain.ClassSession;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClassSessionRepository extends JpaRepository<ClassSession, Long> {

    List<ClassSession> findByStartsAtBetweenAndDeletedAtIsNullOrderByStartsAtAsc(
            LocalDateTime from, LocalDateTime to);

    List<ClassSession> findBySchoolClassIdAndDeletedAtIsNullOrderByStartsAtAsc(Long classId);

    List<ClassSession> findBySchoolClassIdAndStartsAtBetweenAndDeletedAtIsNullOrderByStartsAtAsc(
            Long classId, LocalDateTime from, LocalDateTime to);

    Optional<ClassSession> findByIdAndDeletedAtIsNull(Long id);

    /**
     * Buổi học bị trùng lịch khi cùng giáo viên hoặc cùng phòng vật lý (BR-02).
     * Buổi đã hủy (CANCELLED) không chặn lịch mới.
     */
    @Query("""
            select s from ClassSession s
            left join s.schoolClass.organization org
            where s.deletedAt is null
              and s.status <> :cancelledStatus
              and (:excludeId is null or s.id <> :excludeId)
              and s.startsAt < :endsAt
              and s.endsAt > :startsAt
              and (s.schoolClass.teacher.id = :teacherId
                   or (:room is not null and s.room is not null and lower(s.room) = lower(:room)
                       and ((:orgId is null and org is null) or org.id = :orgId)))
            order by s.startsAt asc
            """)
    List<ClassSession> findConflicts(@Param("teacherId") Long teacherId,
                                     @Param("orgId") Long orgId,
                                     @Param("room") String room,
                                     @Param("startsAt") LocalDateTime startsAt,
                                     @Param("endsAt") LocalDateTime endsAt,
                                     @Param("excludeId") Long excludeId,
                                     @Param("cancelledStatus") ClassSession.SessionStatus cancelledStatus);
}
