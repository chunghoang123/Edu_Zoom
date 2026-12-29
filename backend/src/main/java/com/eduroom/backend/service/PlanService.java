package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.domain.Plan;
import com.eduroom.backend.repository.PlanRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Danh mục gói dịch vụ (FR-BIL-01). */
@Service
@Transactional
public class PlanService {

    private static final long BYTES_PER_GB = 1024L * 1024L * 1024L;

    private final PlanRepository planRepository;

    public PlanService(PlanRepository planRepository) {
        this.planRepository = planRepository;
    }

    public record PlanDto(
            Long id,
            String code,
            String name,
            String description,
            long priceMonthly,
            Long priceYearly,
            String currency,
            int maxStudentsPerClass,
            Integer maxClasses,
            int storageGb,
            long storageLimitBytes,
            boolean allowRecording,
            boolean allowBreakout,
            boolean allowAi,
            boolean allowLivestream,
            boolean active) {
    }

    public List<PlanDto> listActivePlans() {
        ensureDefaultPlans();
        return planRepository.findByActiveTrueAndDeletedAtIsNullOrderByPriceMonthlyAsc().stream()
                .map(this::toDto)
                .toList();
    }

    public Plan loadByCode(String code) {
        ensureDefaultPlans();
        if (code == null || code.isBlank()) {
            throw ApiException.badRequest("PLAN_CODE_REQUIRED", "Thiếu mã gói dịch vụ");
        }
        return planRepository.findByCodeIgnoreCaseAndDeletedAtIsNull(code.trim())
                .orElseThrow(() -> ApiException.badRequest("PLAN_NOT_FOUND", "Không tìm thấy gói dịch vụ: " + code));
    }

    public Plan getDefaultFreePlan() {
        ensureDefaultPlans();
        return planRepository.findByCodeIgnoreCaseAndDeletedAtIsNull("FREE")
                .orElseGet(() -> planRepository.findByActiveTrueAndDeletedAtIsNullOrderByPriceMonthlyAsc()
                        .stream().findFirst().orElseThrow());
    }

    public void ensureDefaultPlans() {
        if (planRepository.count() > 0) {
            return;
        }
        Plan free = new Plan();
        free.setCode("FREE");
        free.setName("Cơ bản (Miễn phí)");
        free.setDescription("Phù hợp giáo viên cá nhân và lớp học nhỏ");
        free.setPriceMonthly(0L);
        free.setPriceYearly(0L);
        free.setCurrency("VND");
        free.setMaxStudentsPerClass(40);
        free.setMaxClasses(5);
        free.setStorageGb(5);
        free.setAllowRecording(false);
        free.setAllowBreakout(false);
        free.setAllowAi(false);
        free.setAllowLivestream(false);
        free.setActive(true);

        Plan pro = new Plan();
        pro.setCode("PRO");
        pro.setName("Chuyên nghiệp");
        pro.setDescription("Dành cho trung tâm và giáo viên chuyên nghiệp với ghi hình đám mây");
        pro.setPriceMonthly(490_000L);
        pro.setPriceYearly(4_900_000L);
        pro.setCurrency("VND");
        pro.setMaxStudentsPerClass(100);
        pro.setMaxClasses(30);
        pro.setStorageGb(50);
        pro.setAllowRecording(true);
        pro.setAllowBreakout(true);
        pro.setAllowAi(true);
        pro.setAllowLivestream(false);
        pro.setActive(true);

        Plan enterprise = new Plan();
        enterprise.setCode("ENTERPRISE");
        enterprise.setName("Trường học / Tổ chức lớn");
        enterprise.setDescription("Không giới hạn lớp học, lưu trữ lớn và hỗ trợ livestream");
        enterprise.setPriceMonthly(1_990_000L);
        enterprise.setPriceYearly(19_900_000L);
        enterprise.setCurrency("VND");
        enterprise.setMaxStudentsPerClass(300);
        enterprise.setMaxClasses(null);
        enterprise.setStorageGb(500);
        enterprise.setAllowRecording(true);
        enterprise.setAllowBreakout(true);
        enterprise.setAllowAi(true);
        enterprise.setAllowLivestream(true);
        enterprise.setActive(true);

        planRepository.saveAll(List.of(free, pro, enterprise));
    }

    public PlanDto toDto(Plan p) {
        return new PlanDto(
                p.getId(),
                p.getCode(),
                p.getName(),
                p.getDescription(),
                p.getPriceMonthly(),
                p.getPriceYearly(),
                p.getCurrency(),
                p.getMaxStudentsPerClass(),
                p.getMaxClasses(),
                p.getStorageGb(),
                (long) p.getStorageGb() * BYTES_PER_GB,
                p.isAllowRecording(),
                p.isAllowBreakout(),
                p.isAllowAi(),
                p.isAllowLivestream(),
                p.isActive()
        );
    }
}
