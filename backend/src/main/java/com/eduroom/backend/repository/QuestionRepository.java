package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Question;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuestionRepository extends JpaRepository<Question, Long> {

    List<Question> findByDeletedAtIsNullOrderByIdDesc();

    Optional<Question> findByIdAndDeletedAtIsNull(Long id);
}
