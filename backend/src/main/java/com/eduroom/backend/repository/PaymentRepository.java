package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Payment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    List<Payment> findByOrganizationIdAndDeletedAtIsNullOrderByIdDesc(Long organizationId);

    Optional<Payment> findByIdAndDeletedAtIsNull(Long id);
}
