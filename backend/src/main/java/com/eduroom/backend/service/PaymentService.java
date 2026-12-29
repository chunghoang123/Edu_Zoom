package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.config.BackendProperties;
import com.eduroom.backend.domain.OrgSubscription;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.Payment;
import com.eduroom.backend.domain.Plan;
import com.eduroom.backend.repository.OrgSubscriptionRepository;
import com.eduroom.backend.repository.PaymentRepository;
import com.eduroom.backend.repository.SchoolClassRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Nghiệp vụ thuê bao và thanh toán gói dịch vụ của tổ chức (FR-BIL-02..03). */
@Service
@Transactional
public class PaymentService {

    private static final long BYTES_PER_GB = 1024L * 1024L * 1024L;

    private final OrgSubscriptionRepository subscriptionRepository;
    private final PaymentRepository paymentRepository;
    private final PlanService planService;
    private final OrganizationService organizationService;
    private final SchoolClassRepository classRepository;
    private final AuditService auditService;
    private final BackendProperties properties;

    public PaymentService(OrgSubscriptionRepository subscriptionRepository,
                          PaymentRepository paymentRepository,
                          PlanService planService,
                          OrganizationService organizationService,
                          SchoolClassRepository classRepository,
                          AuditService auditService,
                          BackendProperties properties) {
        this.subscriptionRepository = subscriptionRepository;
        this.paymentRepository = paymentRepository;
        this.planService = planService;
        this.organizationService = organizationService;
        this.classRepository = classRepository;
        this.auditService = auditService;
        this.properties = properties;
    }

    public record SubscriptionStatusDto(
            Long id,
            Long organizationId,
            String planCode,
            String planName,
            String status,
            String billingCycle,
            String startsAt,
            String expiresAt,
            boolean readOnlyMode,
            long usedStorageBytes,
            long maxStorageBytes,
            int storageGb,
            long activeClassCount,
            Integer maxClasses,
            int maxStudentsPerClass,
            boolean allowRecording,
            boolean allowAi,
            PlanService.PlanDto plan) {
    }

    public record PaymentDto(
            Long id,
            Long organizationId,
            Long subscriptionId,
            String planCode,
            String planName,
            long amount,
            String currency,
            String provider,
            String status,
            String transactionRef,
            String checkoutUrl,
            String paidAt,
            String createdAt) {
    }

    public record CheckoutCommand(String planCode, String billingCycle, String provider) {
    }

    public record ActivateCommand(String planCode, Integer durationMonths, String expiresAt) {
    }

    public SubscriptionStatusDto getSubscriptionStatus(long orgId, AppUserPrincipal me) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireMember(org, me);
        OrgSubscription sub = subscriptionRepository.findByOrganizationIdAndDeletedAtIsNull(orgId).orElse(null);
        return toSubscriptionDto(org, sub);
    }

    public PaymentDto checkout(long orgId, AppUserPrincipal me, CheckoutCommand cmd) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireOrgAdmin(org, me);

        Plan plan = planService.loadByCode(cmd.planCode());
        String cycle = normalizeCycle(cmd.billingCycle());
        String provider = cmd.provider() == null || cmd.provider().isBlank()
                ? "SANDBOX" : cmd.provider().trim().toUpperCase(Locale.ROOT);

        long amount = "YEARLY".equals(cycle)
                ? (plan.getPriceYearly() != null ? plan.getPriceYearly() : plan.getPriceMonthly() * 12L)
                : plan.getPriceMonthly();

        OrgSubscription sub = subscriptionRepository.findByOrganizationIdAndDeletedAtIsNull(orgId).orElse(null);

        Payment payment = new Payment();
        payment.setOrganization(org);
        payment.setSubscription(sub);
        payment.setPlan(plan);
        payment.setBillingCycle(cycle);
        payment.setAmount(amount);
        payment.setCurrency(plan.getCurrency());
        payment.setProvider(provider);
        payment.setStatus(Payment.Status.PENDING);
        payment.setTransactionRef("TXN-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(Locale.ROOT));
        paymentRepository.save(payment);

        payment.setCheckoutUrl("/api/payments/" + payment.getId() + "/sandbox-confirm");
        paymentRepository.save(payment);

        auditService.record(me.userId(), orgId, "PAYMENT_CHECKOUT_CREATED",
                "Payment", payment.getId(), plan.getCode() + " " + cycle + " " + amount);
        return toPaymentDto(payment);
    }

    public PaymentDto confirmSandbox(long paymentId, AppUserPrincipal me, boolean success) {
        Payment payment = paymentRepository.findByIdAndDeletedAtIsNull(paymentId)
                .orElseThrow(() -> ApiException.notFound("Giao dịch", paymentId));
        if (!"SANDBOX".equalsIgnoreCase(payment.getProvider())) {
            throw new ApiException(HttpStatus.CONFLICT, "PAYMENT_NOT_SANDBOX",
                    "Giao dịch không phải sandbox, hãy xác nhận qua webhook cổng thanh toán");
        }
        organizationService.requireOrgAdmin(payment.getOrganization(), me);
        return applyPaymentResult(payment, success, me.userId());
    }

    /**
     * Xử lý webhook từ cổng thanh toán (FR-BIL-05).
     * <p>Payload chuẩn: {@code paymentId}, {@code status} (SUCCEEDED/PAID/SUCCESS hoặc FAILED/CANCELLED),
     * {@code transactionRef} (khớp mã giao dịch đã cấp). Chữ ký ở header {@code X-EduRoom-Signature} là
     * hex(HmacSHA256(secret, "paymentId.statusUpper.transactionRef")) với secret cấu hình
     * {@code PAYMENT_WEBHOOK_SECRET}. Chưa cấu hình secret thì chỉ chấp nhận provider SANDBOX.</p>
     */
    public PaymentDto handleWebhook(String provider, Map<String, Object> payload, String signature) {
        if (payload == null || payload.get("paymentId") == null) {
            throw ApiException.badRequest("INVALID_WEBHOOK_PAYLOAD", "Webhook thiếu paymentId");
        }
        long paymentId;
        try {
            paymentId = Long.parseLong(String.valueOf(payload.get("paymentId")).trim());
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("INVALID_WEBHOOK_PAYLOAD", "paymentId không hợp lệ");
        }
        String rawStatus = payload.get("status") == null ? "" : String.valueOf(payload.get("status")).trim();
        String statusUpper = rawStatus.toUpperCase(Locale.ROOT);
        boolean success;
        if (List.of("SUCCEEDED", "PAID", "SUCCESS").contains(statusUpper)) {
            success = true;
        } else if (List.of("FAILED", "FAILURE", "CANCELLED", "CANCELED").contains(statusUpper)) {
            success = false;
        } else {
            throw ApiException.badRequest("INVALID_WEBHOOK_STATUS", "Trạng thái webhook không hợp lệ: " + rawStatus);
        }
        String transactionRef = payload.get("transactionRef") == null ? ""
                : String.valueOf(payload.get("transactionRef")).trim();

        String secret = properties.getPayment().getWebhookSecret();
        boolean sandboxProvider = "SANDBOX".equalsIgnoreCase(provider);
        if (secret == null || secret.isBlank()) {
            if (!sandboxProvider) {
                throw new ApiException(HttpStatus.UNAUTHORIZED, "WEBHOOK_NOT_CONFIGURED",
                        "Chưa cấu hình PAYMENT_WEBHOOK_SECRET cho cổng thanh toán này");
            }
        } else {
            String expected = hmacHex(secret, paymentId + "." + statusUpper + "." + transactionRef);
            if (signature == null || !MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8), signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8))) {
                throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_WEBHOOK_SIGNATURE",
                        "Chữ ký webhook không hợp lệ");
            }
        }

        Payment payment = paymentRepository.findByIdAndDeletedAtIsNull(paymentId)
                .orElseThrow(() -> ApiException.notFound("Giao dịch", paymentId));
        if (!transactionRef.isBlank() && !transactionRef.equals(payment.getTransactionRef())) {
            throw ApiException.badRequest("TRANSACTION_MISMATCH", "Mã giao dịch webhook không khớp");
        }
        return applyPaymentResult(payment, success, null);
    }

    /** Áp trạng thái thành công/thất bại lên giao dịch và kích hoạt gói khi thành công. */
    private PaymentDto applyPaymentResult(Payment payment, boolean success, Long actorUserId) {
        if (payment.getStatus() == Payment.Status.SUCCEEDED || payment.getStatus() == Payment.Status.PAID) {
            return toPaymentDto(payment);
        }
        Organization org = payment.getOrganization();
        if (success) {
            LocalDateTime now = LocalDateTime.now();
            int months = "YEARLY".equalsIgnoreCase(payment.getBillingCycle()) ? 12 : 1;
            OrgSubscription sub = activateOrUpdateSubscription(org, payment.getPlan(),
                    payment.getBillingCycle(), now.plusMonths(months));
            payment.setSubscription(sub);
            payment.setStatus(Payment.Status.SUCCEEDED);
            payment.setPaidAt(now);
            auditService.record(actorUserId, org.getId(), "PAYMENT_SUCCEEDED",
                    "Payment", payment.getId(), payment.getPlan().getCode());
        } else {
            payment.setStatus(Payment.Status.FAILED);
            auditService.record(actorUserId, org.getId(), "PAYMENT_FAILED",
                    "Payment", payment.getId(), payment.getPlan().getCode());
        }
        paymentRepository.save(payment);
        return toPaymentDto(payment);
    }

    private static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Không ký được webhook thanh toán", e);
        }
    }

    public SubscriptionStatusDto activate(long orgId, AppUserPrincipal me, ActivateCommand cmd) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireOrgAdmin(org, me);

        Plan plan = planService.loadByCode(cmd.planCode());
        LocalDateTime expiresAt;
        if (cmd.expiresAt() != null && !cmd.expiresAt().isBlank()) {
            expiresAt = LocalDateTime.parse(cmd.expiresAt().trim());
        } else {
            int months = cmd.durationMonths() != null && cmd.durationMonths() > 0 ? cmd.durationMonths() : 12;
            expiresAt = LocalDateTime.now().plusMonths(months);
        }
        OrgSubscription sub = activateOrUpdateSubscription(org, plan, "YEARLY", expiresAt);
        auditService.record(me.userId(), orgId, "SUBSCRIPTION_ACTIVATED",
                "OrgSubscription", sub.getId(), plan.getCode());
        return toSubscriptionDto(org, sub);
    }

    @Transactional(readOnly = true)
    public List<PaymentDto> listOrgPayments(long orgId, AppUserPrincipal me) {
        Organization org = organizationService.loadOrg(orgId);
        organizationService.requireOrgAdmin(org, me);
        return paymentRepository.findByOrganizationIdAndDeletedAtIsNullOrderByIdDesc(orgId).stream()
                .map(this::toPaymentDto)
                .toList();
    }

    private OrgSubscription activateOrUpdateSubscription(Organization org, Plan plan,
                                                         String cycle, LocalDateTime expiresAt) {
        OrgSubscription sub = subscriptionRepository.findByOrganizationIdAndDeletedAtIsNull(org.getId())
                .orElseGet(() -> {
                    OrgSubscription created = new OrgSubscription();
                    created.setOrganization(org);
                    return created;
                });
        sub.setPlan(plan);
        sub.setStatus(OrgSubscription.Status.ACTIVE);
        sub.setBillingCycle(normalizeCycle(cycle));
        sub.setStartsAt(LocalDateTime.now());
        sub.setExpiresAt(expiresAt);
        return subscriptionRepository.save(sub);
    }

    private SubscriptionStatusDto toSubscriptionDto(Organization org, OrgSubscription sub) {
        Plan plan = sub != null ? sub.getPlan() : planService.getDefaultFreePlan();
        long activeClassCount = classRepository.countByOrganizationIdAndDeletedAtIsNull(org.getId());
        // Gói đã qua ngày hết hạn coi như EXPIRED (chế độ chỉ đọc BR-08) kể cả khi chưa có job quét đổi trạng thái.
        boolean pastExpiry = sub != null && sub.getExpiresAt() != null
                && sub.getExpiresAt().isBefore(LocalDateTime.now())
                && (sub.getStatus() == OrgSubscription.Status.ACTIVE
                        || sub.getStatus() == OrgSubscription.Status.TRIAL);
        String status = sub == null ? OrgSubscription.Status.TRIAL.name()
                : pastExpiry ? OrgSubscription.Status.EXPIRED.name() : sub.getStatus().name();
        boolean readOnly = pastExpiry || (sub != null
                && (sub.getStatus() == OrgSubscription.Status.EXPIRED
                        || sub.getStatus() == OrgSubscription.Status.CANCELLED));
        return new SubscriptionStatusDto(
                sub == null ? null : sub.getId(),
                org.getId(),
                plan.getCode(),
                plan.getName(),
                status,
                sub == null ? "MONTHLY" : sub.getBillingCycle(),
                sub == null || sub.getStartsAt() == null ? null : sub.getStartsAt().toString(),
                sub == null || sub.getExpiresAt() == null ? null : sub.getExpiresAt().toString(),
                readOnly,
                0L,
                (long) plan.getStorageGb() * BYTES_PER_GB,
                plan.getStorageGb(),
                activeClassCount,
                plan.getMaxClasses(),
                plan.getMaxStudentsPerClass(),
                plan.isAllowRecording(),
                plan.isAllowAi(),
                planService.toDto(plan)
        );
    }

    private PaymentDto toPaymentDto(Payment p) {
        return new PaymentDto(
                p.getId(),
                p.getOrganization().getId(),
                p.getSubscription() == null ? null : p.getSubscription().getId(),
                p.getPlan().getCode(),
                p.getPlan().getName(),
                p.getAmount(),
                p.getCurrency(),
                p.getProvider(),
                p.getStatus().name(),
                p.getTransactionRef(),
                p.getCheckoutUrl(),
                p.getPaidAt() == null ? null : p.getPaidAt().toString(),
                p.getCreatedAt() == null ? null : p.getCreatedAt().toString()
        );
    }

    private static String normalizeCycle(String raw) {
        if (raw == null || raw.isBlank()) {
            return "MONTHLY";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!"MONTHLY".equals(upper) && !"YEARLY".equals(upper)) {
            throw ApiException.badRequest("INVALID_BILLING_CYCLE", "Chu kỳ thanh toán không hợp lệ: " + raw);
        }
        return upper;
    }
}
