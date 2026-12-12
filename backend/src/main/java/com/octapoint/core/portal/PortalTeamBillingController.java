package com.octapoint.core.portal;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.billing.StripeBillingService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.AppUser;
import com.octapoint.core.security.AppUserRepository;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
public class PortalTeamBillingController {
    private final PortalAuthHelper portalAuthHelper;
    private final TenantService tenantService;
    private final AppUserRepository appUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final LedgerService ledgerService;
    private final StripeBillingService stripeBillingService;

    public PortalTeamBillingController(PortalAuthHelper portalAuthHelper, TenantService tenantService,
                                       AppUserRepository appUserRepository, PasswordEncoder passwordEncoder,
                                       AuditService auditService, LedgerService ledgerService,
                                       StripeBillingService stripeBillingService) {
        this.portalAuthHelper = portalAuthHelper;
        this.tenantService = tenantService;
        this.appUserRepository = appUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.ledgerService = ledgerService;
        this.stripeBillingService = stripeBillingService;
    }


    @GetMapping("/api/portal/staff")
    public ResponseEntity<List<Map<String, Object>>> listStaff(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        List<Map<String, Object>> list = appUserRepository.findByTenantIdOrderByCreatedAtDesc(principal.tenantId())
                .stream()
                .map(u -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", u.getId());
                    row.put("name", u.getName());
                    row.put("email", u.getEmail());
                    row.put("role", u.getRole());
                    row.put("createdAt", u.getCreatedAt() != null ? u.getCreatedAt().toString() : null);
                    return row;
                }).toList();
        return ResponseEntity.ok(list);
    }

    @PostMapping("/api/portal/staff")
    public ResponseEntity<Map<String, Object>> createStaff(
            @RequestBody CreateStaffRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        portalAuthHelper.requireApprovedTenant(principal.tenantId());
        String name = body != null ? body.name() : null;
        String email = body != null ? body.email() : null;
        String password = body != null && body.password() != null ? body.password().trim() : null;
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STAFF_INPUT",
                    "email and password are required");
        }
        if (password.length() < 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PASSWORD",
                    "Password must be at least 8 characters");
        }
        String normalizedEmail = email.trim().toLowerCase();
        if (appUserRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "EMAIL_ALREADY_EXISTS", "Email already registered");
        }

        AppUser staff = new AppUser();
        staff.setId("usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        staff.setTenantId(principal.tenantId());
        staff.setName((name != null && !name.isBlank()) ? name.trim() : normalizedEmail);
        staff.setEmail(normalizedEmail);
        staff.setPasswordHash(passwordEncoder.encode(password));
        staff.setRole("STAFF");
        AppUser saved = appUserRepository.save(staff);

        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "STAFF_CREATED",
                "USER", saved.getId(), "SUCCESS", "Created STAFF user " + saved.getEmail(), null);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", saved.getId());
        row.put("name", saved.getName());
        row.put("email", saved.getEmail());
        row.put("role", saved.getRole());
        row.put("createdAt", saved.getCreatedAt() != null ? saved.getCreatedAt().toString() : null);
        return ResponseEntity.status(HttpStatus.CREATED).body(row);
    }

    @DeleteMapping("/api/portal/staff/{userId}")
    public ResponseEntity<Map<String, Object>> deleteStaff(
            @PathVariable String userId,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        if (principal.userId().equals(userId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "CANNOT_DELETE_SELF",
                    "Owner cannot delete their own account");
        }
        AppUser target = appUserRepository.findById(userId)
                .filter(u -> principal.tenantId().equals(u.getTenantId()) && "STAFF".equals(u.getRole()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "STAFF_NOT_FOUND",
                        "Staff member not found"));
        appUserRepository.delete(target);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "STAFF_DELETED",
                "USER", target.getId(), "SUCCESS", "Removed STAFF user " + target.getEmail(), null);
        return ResponseEntity.ok(Map.of("deleted", true, "id", target.getId()));
    }

    @GetMapping("/api/portal/billing")
    public ResponseEntity<Map<String, Object>> getBilling(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        Tenant tenant = tenantService.getTenant(principal.tenantId());
        YearMonth period = YearMonth.now(ZoneOffset.UTC);
        Instant start = period.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = period.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        long txCount = ledgerService.countTransactionsInPeriod(tenant.getId(), start, end);

        String plan = tenant.getSubscriptionPlan() != null ? tenant.getSubscriptionPlan() : "STARTER";
        long baseFeeVnd = switch (plan) {
            case "ENTERPRISE" -> 4_990_000L;
            case "GROWTH" -> 1_490_000L;
            default -> 0L;
        };
        long perTxFeeVnd = txCount * 500L;
        long totalEstimatedVnd = baseFeeVnd + perTxFeeVnd;

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("plan", plan);
        res.put("gasQuotaMist", tenant.getGasQuotaMist());
        res.put("gasUsedMist", tenant.getGasUsedMist());
        res.put("monthlyTransactions", txCount);
        res.put("baseFeeVnd", baseFeeVnd);
        res.put("usageFeeVnd", perTxFeeVnd);
        res.put("totalInvoiceVnd", totalEstimatedVnd);
        res.put("invoicePeriod", period.toString());
        res.put("billingMode", stripeBillingService.isConfigured() ? "STRIPE" : "UNAVAILABLE");
        res.put("stripeBilling", stripeBillingService.portalSummary(tenant.getId()));
        return ResponseEntity.ok(res);
    }

    @PutMapping("/api/portal/billing/plan")
    public ResponseEntity<Map<String, Object>> updatePlan(
            @RequestBody UpdatePlanRequest body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        Tenant tenant = portalAuthHelper.requireApprovedTenant(principal.tenantId());
        String plan = body != null ? body.plan() : null;
        StripeBillingService.PlanChangeResult result = stripeBillingService.changePlan(tenant, plan, idempotencyKey);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "PLAN_CHANGE_REQUESTED",
                "TENANT", tenant.getId(), "SUCCESS", "plan=" + result.plan() + ", status=" + result.status(), null);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("plan", result.plan());
        response.put("status", result.status());
        response.put("checkoutSessionId", result.checkoutSessionId());
        response.put("checkoutUrl", result.checkoutUrl());
        response.put("checkoutExpiresAt", result.checkoutExpiresAt());
        response.put("changed", result.changed());
        return ResponseEntity.ok(response);
    }

    public record CreateStaffRequest(String name, String email, String password) {
    }

    public record UpdatePlanRequest(String plan) {
    }
}
