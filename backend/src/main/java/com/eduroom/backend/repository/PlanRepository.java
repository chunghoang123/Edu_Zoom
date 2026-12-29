package com.eduroom.backend.repository;

import com.eduroom.backend.domain.Plan;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanRepository extends JpaRepository<Plan, Long> {

    List<Plan> findByActiveTrueAndDeletedAtIsNullOrderByPriceMonthlyAsc();

    Optional<Plan> findByCodeIgnoreCaseAndDeletedAtIsNull(String code);
}
