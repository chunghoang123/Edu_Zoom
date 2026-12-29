package com.eduroom.backend.web;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Thuê bao & Thanh toán", description = "Quản lý thuê bao tổ chức và thanh toán")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    public record CheckoutRequest(
            @NotBlank(message = "Thiếu mã gói dịch vụ") String planCode,
            String billingCycle,
            String provider) {
    }

    public record SandboxConfirmRequest(Boolean success) {
    }

    public record ActivateRequest(
            @NotBlank(message = "Thiếu mã gói dịch vụ") String planCode,
            Integer durationMonths,
            String expiresAt) {
    }

    @GetMapping("/organizations/{orgId}/subscription")
    @Operation(summary = "Trạng thái thuê bao hiện tại của tổ chức")
    public PaymentService.SubscriptionStatusDto subscription(@PathVariable long orgId) {
        return paymentService.getSubscriptionStatus(orgId, CurrentUser.require());
    }

    @PostMapping("/organizations/{orgId}/subscription/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tạo phiên thanh toán nâng cấp gói dịch vụ")
    public PaymentService.PaymentDto checkout(
            @PathVariable long orgId,
            @Valid @RequestBody CheckoutRequest request) {
        return paymentService.checkout(orgId, CurrentUser.require(),
                new PaymentService.CheckoutCommand(request.planCode(), request.billingCycle(), request.provider()));
    }

    @PostMapping("/payments/{paymentId}/sandbox-confirm")
    @Operation(summary = "Xác nhận giao dịch sandbox thành công/thất bại (bắt buộc khai báo success)")
    public PaymentService.PaymentDto sandboxConfirm(
            @PathVariable long paymentId,
            @RequestBody(required = false) SandboxConfirmRequest request) {
        if (request == null || request.success() == null) {
            throw ApiException.badRequest("SUCCESS_REQUIRED",
                    "Cần khai báo rõ success=true hoặc false khi xác nhận sandbox");
        }
        return paymentService.confirmSandbox(paymentId, CurrentUser.require(), request.success());
    }

    @PostMapping("/organizations/{orgId}/subscription/activate")
    @Operation(summary = "Kích hoạt trực tiếp gói thuê bao cho tổ chức (quản trị)")
    public PaymentService.SubscriptionStatusDto activate(
            @PathVariable long orgId,
            @Valid @RequestBody ActivateRequest request) {
        return paymentService.activate(orgId, CurrentUser.require(),
                new PaymentService.ActivateCommand(request.planCode(), request.durationMonths(), request.expiresAt()));
    }

    @GetMapping("/organizations/{orgId}/payments")
    @Operation(summary = "Lịch sử giao dịch thanh toán của tổ chức")
    public List<PaymentService.PaymentDto> orgPayments(@PathVariable long orgId) {
        return paymentService.listOrgPayments(orgId, CurrentUser.require());
    }

    @PostMapping("/payments/webhook/{provider}")
    @Operation(summary = "Webhook nhận thông báo từ cổng thanh toán (xác thực HMAC khi đã cấu hình secret)")
    public Map<String, Object> webhook(
            @PathVariable String provider,
            @RequestHeader(value = "X-EduRoom-Signature", required = false) String signature,
            @RequestHeader(value = "X-Webhook-Signature", required = false) String altSignature,
            @RequestBody(required = false) Map<String, Object> payload) {
        String effectiveSignature = signature != null ? signature : altSignature;
        PaymentService.PaymentDto result = paymentService.handleWebhook(provider, payload, effectiveSignature);
        return Map.of("received", true, "provider", provider,
                "paymentId", result.id(), "status", result.status());
    }
}
