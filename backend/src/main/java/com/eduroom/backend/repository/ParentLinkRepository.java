package com.eduroom.backend.repository;

import com.eduroom.backend.domain.ParentLink;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ParentLinkRepository extends JpaRepository<ParentLink, Long> {

    List<ParentLink> findByParentIdAndDeletedAtIsNullOrStudentIdAndDeletedAtIsNullOrderByIdDesc(
            Long parentId, Long studentId);

    List<ParentLink> findByOrganizationIdAndDeletedAtIsNullOrderByIdDesc(Long organizationId);

    Optional<ParentLink> findByIdAndDeletedAtIsNull(Long id);

    Optional<ParentLink> findByParentIdAndStudentIdAndDeletedAtIsNull(Long parentId, Long studentId);
}
