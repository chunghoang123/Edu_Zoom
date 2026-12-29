package com.eduroom.backend.repository;

import com.eduroom.backend.domain.ExamAttempt;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExamAttemptRepository extends JpaRepository<ExamAttempt, Long> {

    List<ExamAttempt> findByExamIdAndDeletedAtIsNullOrderByIdDesc(Long examId);

    List<ExamAttempt> findByExamIdAndStudentIdAndDeletedAtIsNullOrderByIdDesc(Long examId, Long studentId);

    Optional<ExamAttempt> findByIdAndDeletedAtIsNull(Long id);

    long countByExamIdAndDeletedAtIsNull(Long examId);
}
