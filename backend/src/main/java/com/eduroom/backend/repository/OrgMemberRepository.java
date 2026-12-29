package com.eduroom.backend.repository;

import com.eduroom.backend.domain.OrgMember;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrgMemberRepository extends JpaRepository<OrgMember, Long> {

    List<OrgMember> findByUserIdAndDeletedAtIsNullOrderByIdAsc(Long userId);

    List<OrgMember> findByOrganizationIdAndDeletedAtIsNullOrderByIdAsc(Long organizationId);

    Optional<OrgMember> findByOrganizationIdAndUserIdAndDeletedAtIsNull(Long organizationId, Long userId);

    Optional<OrgMember> findFirstByUserIdAndStatusAndDeletedAtIsNullOrderByIdAsc(
            Long userId, OrgMember.Status status);

    boolean existsByOrganizationIdAndUserIdAndDeletedAtIsNull(Long organizationId, Long userId);
}
