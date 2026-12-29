package com.eduroom.backend.repository;

import com.eduroom.backend.domain.ExamAnswer;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExamAnswerRepository extends JpaRepository<ExamAnswer, Long> {

    List<ExamAnswer> findByAttemptIdAndDeletedAtIsNullOrderByIdAsc(Long attemptId);

    Optional<ExamAnswer> findByAttemptIdAndQuestionIdAndDeletedAtIsNull(Long attemptId, Long questionId);
}
