package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Exam;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExamRepository extends JpaRepository<Exam, Long> {

    List<Exam> findByDeletedAtIsNullOrderByIdDesc();

    List<Exam> findBySchoolClassIdAndDeletedAtIsNullOrderByIdDesc(Long classId);

    Optional<Exam> findByIdAndDeletedAtIsNull(Long id);
}
