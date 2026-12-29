package com.eduroom.backend.repository;

import com.eduroom.backend.domain.AuditLog;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    Page<AuditLog> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<AuditLog> findByOrganizationIdOrderByCreatedAtDesc(Long organizationId, Pageable pageable);

    List<AuditLog> findTop1000ByOrderByCreatedAtDesc();

    List<AuditLog> findTop1000ByOrganizationIdOrderByCreatedAtDesc(Long organizationId);
}
