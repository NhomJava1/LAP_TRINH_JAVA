package com.octapoint.core.billing;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRepository;
import com.octapoint.core.tenant.TenantService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class AdminBillingService {

    private static final Set<String> ALLOWED_PLANS = Set.of("STARTER", "GROWTH", "ENTERPRISE");
    private static final Set<String> ACTIVE_STRIPE_STATUSES = Set.of("active", "trialing", "past_due");

    private final StripeBillingProperties properties;
    private final StripeBillingAccountRepository accountRepository;
    private final StripeBillingInvoiceRepository invoiceRepository;
    private final StripeBillingPaymentRepository paymentRepository;
    private final TenantService tenantService;
    private final TenantRepository tenantRepository;
    private final StripeBillingProvider stripeBillingProvider;
    private final AuditService auditService;

    public AdminBillingService(
            StripeBillingProperties properties,
            StripeBillingAccountRepository accountRepository,
            StripeBillingInvoiceRepository invoiceRepository,
            StripeBillingPaymentRepository paymentRepository,
            TenantService tenantService,
            TenantRepository tenantRepository,
            StripeBillingProvider stripeBillingProvider,
            AuditService auditService) {
        this.properties = properties;
        this.accountRepository = accountRepository;
        this.invoiceRepository = invoiceRepository;
        this.paymentRepository = paymentRepository;
        this.tenantService = tenantService;
        this.tenantRepository = tenantRepository;
        this.stripeBillingProvider = stripeBillingProvider;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> overview() {
        List<StripeBillingPayment> payments = paymentRepository.findAll();
        Map<String, Long> collectedByCurrency = new TreeMap<>();
        long succeededCount = 0L;
        long failedCount = 0L;
        for (StripeBillingPayment p : payments) {
            if ("succeeded".equalsIgnoreCase(p.getStatus())) {
                succeededCount++;
                String cur = p.getCurrency() != null ? p.getCurrency().toLowerCase() : "usd";
                collectedByCurrency.merge(cur, p.getAmountMinor(), Long::sum);
            } else if ("failed".equalsIgnoreCase(p.getStatus())) {
                failedCount++;
            }
        }

        List<StripeBillingInvoice> invoices = invoiceRepository.findAll();
        Map<String, Long> invoiceCountsByStatus = new TreeMap<>();
        for (StripeBillingInvoice inv : invoices) {
            String st = inv.getStatus() != null ? inv.getStatus().toLowerCase() : "unknown";
            invoiceCountsByStatus.merge(st, 1L, Long::sum);
        }

        List<StripeBillingAccount> accounts = accountRepository.findAll();
        Map<String, Long> subscriptionCounts = new TreeMap<>();
        for (StripeBillingAccount acc : accounts) {
            String st = acc.getSubscriptionStatus() != null ? acc.getSubscriptionStatus() : "NOT_SUBSCRIBED";
            subscriptionCounts.merge(st, 1L, Long::sum);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("provider", properties.isCheckoutConfigured() ? "STRIPE" : "UNAVAILABLE");
        res.put("collectedRevenueByCurrencyMinor", collectedByCurrency);
        res.put("succeededPaymentsCount", succeededCount);
        res.put("failedPaymentsCount", failedCount);
        res.put("invoiceCountsByStatus", invoiceCountsByStatus);
        res.put("subscriptionStatusCounts", subscriptionCounts);
        res.put("totalSubscribedAccounts", accounts.size());
        return res;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listTenantBilling() {
        Map<String, StripeBillingAccount> accountMap = accountRepository.findAll().stream()
                .collect(Collectors.toMap(StripeBillingAccount::getTenantId, a -> a, (a, b) -> a));
        List<StripeBillingPayment> allPayments = paymentRepository.findAll();
        Map<String, Long> paidByTenant = new LinkedHashMap<>();
        Map<String, String> currencyByTenant = new LinkedHashMap<>();
        for (StripeBillingPayment p : allPayments) {
            if ("succeeded".equalsIgnoreCase(p.getStatus())) {
                paidByTenant.merge(p.getTenantId(), p.getAmountMinor(), Long::sum);
                if (p.getCurrency() != null) {
                    currencyByTenant.putIfAbsent(p.getTenantId(), p.getCurrency().toLowerCase());
                }
            }
        }

        List<Tenant> tenants = tenantService.listTenants();
        return tenants.stream().map(t -> {
            StripeBillingAccount acc = accountMap.get(t.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tenantId", t.getId());
            row.put("tenantName", t.getName());
            row.put("tenantStatus", t.getStatus());
            row.put("plan", acc != null ? acc.getSubscriptionPlan() : t.getSubscriptionPlan());
            row.put("subscriptionStatus", acc != null ? acc.getSubscriptionStatus() : "NOT_SUBSCRIBED");
            row.put("latestInvoiceId", acc != null ? acc.getLatestInvoiceId() : null);
            row.put("currentPeriodEnd", acc != null && acc.getCurrentPeriodEnd() != null
                    ? acc.getCurrentPeriodEnd().toString() : null);
            row.put("collectedMinor", paidByTenant.getOrDefault(t.getId(), 0L));
            row.put("currency", currencyByTenant.getOrDefault(t.getId(), "usd"));
            return row;
        }).toList();
    }

    @Transactional
    public GrantPlanResult grantSubscriptionPlan(
            String tenantId,
            String requestedPlan,
            String reason,
            String adminEmail) {
        String normalizedPlan = requestedPlan != null ? requestedPlan.trim().toUpperCase() : "";
        if (!ALLOWED_PLANS.contains(normalizedPlan)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PLAN",
                    "Allowed plans: STARTER, GROWTH, ENTERPRISE");
        }
        String cleanReason = reason != null && !reason.isBlank() ? reason.trim() : null;
        if (cleanReason != null && cleanReason.length() > 300) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PLAN_REASON",
                    "Reason must be at most 300 characters");
        }

        Tenant lockedTenant = tenantRepository.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Tenant not found: " + tenantId));
        String previousPlan = lockedTenant.getSubscriptionPlan();

        StripeBillingAccount account = accountRepository.findById(tenantId).orElseGet(() -> {
            StripeBillingAccount created = new StripeBillingAccount();
            created.setTenantId(tenantId);
            return created;
        });

        if ("CHECKOUT_PENDING".equals(account.getSubscriptionStatus())) {
            String pendingSessionId = account.getCheckoutSessionId();
            if (pendingSessionId != null && !pendingSessionId.isBlank() && stripeBillingProvider.isConfigured()) {
                StripeBillingProvider.CheckoutExpirationOutcome outcome =
                        stripeBillingProvider.expireCheckoutSession(pendingSessionId);
                if (outcome == StripeBillingProvider.CheckoutExpirationOutcome.ALREADY_COMPLETED) {
                    throw new ApiException(HttpStatus.CONFLICT.value(), "BILLING_CHECKOUT_ALREADY_COMPLETED",
                            "Tenant has a completed Stripe Checkout session awaiting webhook settlement; refresh billing state before changing plan");
                }
            }
            account.setCheckoutSessionId(null);
            account.setCheckoutUrl(null);
            account.setPendingPlan(null);
        }

        Tenant updated = tenantService.updateSubscriptionPlan(tenantId, normalizedPlan);
        account.setSubscriptionPlan(normalizedPlan);

        boolean hasActiveStripeSub = account.getStripeSubscriptionId() != null
                && account.getSubscriptionStatus() != null
                && ACTIVE_STRIPE_STATUSES.contains(account.getSubscriptionStatus().toLowerCase());
        if (!hasActiveStripeSub) {
            if ("STARTER".equals(normalizedPlan)) {
                account.setSubscriptionStatus(account.getStripeSubscriptionId() == null ? "NOT_SUBSCRIBED" : "canceled");
            } else {
                account.setSubscriptionStatus("ADMIN_GRANTED");
            }
        }
        accountRepository.saveAndFlush(account);

        String details = "previousPlan=" + previousPlan
                + ", plan=" + normalizedPlan
                + ", subscriptionStatus=" + account.getSubscriptionStatus()
                + (cleanReason != null ? ", reason=" + cleanReason : "");
        auditService.log(updated.getId(), adminEmail, "ADMIN", "TENANT_PLAN_GRANTED",
                "TENANT", updated.getId(), "SUCCESS", details, null);

        return new GrantPlanResult(updated, previousPlan, account.getSubscriptionStatus(), cleanReason);
    }

    public record GrantPlanResult(Tenant tenant, String previousPlan, String subscriptionStatus, String reason) {
    }
}
