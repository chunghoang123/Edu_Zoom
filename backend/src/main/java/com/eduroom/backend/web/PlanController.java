package com.eduroom.backend.web;

import com.eduroom.backend.service.PlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/plans")
@Tag(name = "Gói dịch vụ", description = "Danh sách gói dịch vụ EduRoom")
public class PlanController {

    private final PlanService planService;

    public PlanController(PlanService planService) {
        this.planService = planService;
    }

    @GetMapping
    @Operation(summary = "Danh sách các gói dịch vụ đang mở bán")
    public List<PlanService.PlanDto> list() {
        return planService.listActivePlans();
    }
}
