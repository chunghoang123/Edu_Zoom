package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Course;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CourseRepository extends JpaRepository<Course, Long> {

    List<Course> findByOrganizationIdAndDeletedAtIsNullOrderByNameAsc(Long organizationId);

    Optional<Course> findByIdAndDeletedAtIsNull(Long id);

    boolean existsByOrganizationIdAndSubjectIgnoreCaseAndNameIgnoreCaseAndDeletedAtIsNull(
            Long organizationId, String subject, String name);
}
