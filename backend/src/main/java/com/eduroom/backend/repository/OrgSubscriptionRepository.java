package com.eduroom.backend.repository;

import com.eduroom.backend.domain.OrgSubscription;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrgSubscriptionRepository extends JpaRepository<OrgSubscription, Long> {

    Optional<OrgSubscription> findByOrganizationIdAndDeletedAtIsNull(Long organizationId);
}
