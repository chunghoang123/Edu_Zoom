package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Subject;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubjectRepository extends JpaRepository<Subject, Long> {

    List<Subject> findByOrganizationIdAndDeletedAtIsNullOrderByIdAsc(Long organizationId);

    Optional<Subject> findByIdAndDeletedAtIsNull(Long id);

    boolean existsByOrganizationIdAndCodeIgnoreCaseAndDeletedAtIsNull(Long organizationId, String code);
}
