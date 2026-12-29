package com.eduroom.backend.repository;

import com.eduroom.backend.domain.ExamQuestion;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExamQuestionRepository extends JpaRepository<ExamQuestion, Long> {

    List<ExamQuestion> findByExamIdAndDeletedAtIsNullOrderByOrderIndexAscIdAsc(Long examId);

    long countByExamIdAndDeletedAtIsNull(Long examId);

    void deleteByExamId(Long examId);
}
