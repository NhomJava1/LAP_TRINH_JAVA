package com.octapoint.core.billing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.ledger.IdempotencyRecord;
import com.octapoint.core.ledger.IdempotencyRecordRepository;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRepository;
import com.octapoint.core.tenant.TenantService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class StripeBillingService {

    private static final Logger log = LoggerFactory.getLogger(StripeBillingService.class);
    private static final Set<String> PLANS = Set.of("STARTER", "GROWTH", "ENTERPRISE");
    private static final Set<String> CHANGEABLE_STATUSES = Set.of("active", "trialing", "past_due");
    private static final Set<String> TERMINAL_STATUSES = Set.of("canceled", "incomplete_expired", "ADMIN_GRANTED");

    private final StripeBillingProvider provider;
    private final StripeBillingProperties properties;
    private final StripeBillingAccountRepository accounts;
    private final StripeBillingInvoiceRepository invoices;
    private final StripeBillingPaymentRepository payments;
    private final TenantService tenantService;
    private final TenantRepository tenantRepository;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final ObjectMapper objectMapper;
    private volatile Clock clock = Clock.systemUTC();

    public StripeBillingService(
            StripeBillingProvider provider,
            StripeBillingProperties properties,
            StripeBillingAccountRepository accounts,
            StripeBillingInvoiceRepository invoices,
            StripeBillingPaymentRepository payments,
            TenantService tenantService,
            TenantRepository tenantRepository,
            IdempotencyRecordRepository idempotencyRecordRepository,
            ObjectMapper objectMapper) {
        this.provider = provider;
        this.properties = properties;
        this.accounts = accounts;
        this.invoices = invoices;
        this.payments = payments;
        this.tenantService = tenantService;
        this.tenantRepository = tenantRepository;
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.objectMapper = objectMapper;
    }

    void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public PlanChangeResult changePlan(Tenant tenant, String requestedPlan, String idempotencyKey) {
        String plan = requestedPlan == null ? "" : requestedPlan.trim().toUpperCase();
        if (!PLANS.contains(plan)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PLAN",
                    "Allowed plans: STARTER, GROWTH, ENTERPRISE");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must contain 1 to 200 characters");
        }
        if (!provider.isConfigured()) {
            throw unavailable();
        }
        if (tenant == null || tenant.getId() == null || tenant.getId().isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND", "Tenant not found");
        }

        Tenant lockedTenant = tenantRepository.findByIdForUpdate(tenant.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Tenant not found: " + tenant.getId()));

        String trimmedKey = idempotencyKey.trim();
        String scopedRecordKey = "BILLING_PLAN:" + sha256Hex(lockedTenant.getId() + ":" + trimmedKey);
        String requestHash = sha256Hex("PLAN:" + plan);
        IdempotencyRecord existingRecord = idempotencyRecordRepository.findById(scopedRecordKey).orElse(null);
        if (existingRecord != null) {
            if (!requestHash.equals(existingRecord.getRequestHash())) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "IDEMPOTENCY_KEY_REUSED",
                        "Idempotency key was already used for a different plan change");
            }
            PlanChangeResult cached = deserializeResult(existingRecord.getResponseBody());
            return new PlanChangeResult(cached.plan(), cached.stripeSubscriptionId(), cached.status(),
                    cached.checkoutSessionId(), cached.checkoutUrl(), false, cached.checkoutExpiresAt());
        }

        StripeBillingAccount account = accounts.findById(lockedTenant.getId()).orElseGet(() -> {
            StripeBillingAccount created = new StripeBillingAccount();
            created.setTenantId(lockedTenant.getId());
            return created;
        });
        expirePendingCheckoutIfTimedOut(account);
        String status = account.getSubscriptionStatus();
        if (account.getStripeSubscriptionId() != null && CHANGEABLE_STATUSES.contains(status)) {
            if (plan.equals(account.getSubscriptionPlan())) {
                PlanChangeResult result = new PlanChangeResult(plan, account.getStripeSubscriptionId(), status,
                        account.getCheckoutSessionId(), account.getCheckoutUrl(), false, null);
                saveIdempotencyRecord(scopedRecordKey, lockedTenant.getId(), requestHash, result);
                return result;
            }
            try {
                StripeBillingProvider.SubscriptionState updated = provider.changeSubscriptionPlan(
                        account.getStripeSubscriptionId(), properties.priceIdFor(plan),
                        idempotencyKey("subscription", lockedTenant.getId(), trimmedKey));
                account.setSubscriptionPlan(plan);
                account.setPendingPlan(null);
                account.setSubscriptionStatus(updated.status());
                accounts.save(account);
                tenantService.updateSubscriptionPlan(lockedTenant.getId(), plan);
                PlanChangeResult result = new PlanChangeResult(plan, updated.id(), updated.status(), null, null, true, null);
                saveIdempotencyRecord(scopedRecordKey, lockedTenant.getId(), requestHash, result);
                return result;
            } catch (StripeJavaBillingProvider.StripeProviderException e) {
                throw providerFailure();
            }
        }

        if ("CHECKOUT_PENDING".equals(status) && account.getCheckoutSessionId() != null) {
            if (!plan.equals(account.getPendingPlan())) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "BILLING_CHECKOUT_PENDING",
                        "Complete or expire the existing subscription checkout before choosing another plan");
            }
            PlanChangeResult result = new PlanChangeResult(plan, null, status,
                    account.getCheckoutSessionId(), account.getCheckoutUrl(), false, checkoutExpiresAtFor(account));
            saveIdempotencyRecord(scopedRecordKey, lockedTenant.getId(), requestHash, result);
            return result;
        }
        if (account.getStripeSubscriptionId() != null && !TERMINAL_STATUSES.contains(status)) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "BILLING_SUBSCRIPTION_STATE_UNAVAILABLE",
                    "The current Stripe subscription must be reconciled before another plan change");
        }

        try {
            if (account.getStripeCustomerId() == null) {
                String customerId = provider.createCustomer(lockedTenant,
                        idempotencyKey("customer", lockedTenant.getId(), "singleton"));
                account.setStripeCustomerId(customerId);
            }
            StripeBillingProvider.CheckoutSession session = provider.createSubscriptionCheckout(
                    lockedTenant,
                    account.getStripeCustomerId(),
                    plan,
                    properties.priceIdFor(plan),
                    properties.getSuccessUrl(),
                    properties.getCancelUrl(),
                    idempotencyKey("checkout", lockedTenant.getId(), trimmedKey));
            account.setCheckoutSessionId(session.id());
            account.setCheckoutUrl(session.url());
            account.setPendingPlan(plan);
            account.setSubscriptionStatus("CHECKOUT_PENDING");
            StripeBillingAccount saved = accounts.saveAndFlush(account);
            PlanChangeResult result = new PlanChangeResult(plan, null, "CHECKOUT_PENDING",
                    session.id(), session.url(), true, checkoutExpiresAtFor(saved));
            saveIdempotencyRecord(scopedRecordKey, lockedTenant.getId(), requestHash, result);
            return result;
        } catch (StripeJavaBillingProvider.StripeProviderException e) {
            throw providerFailure();
        }
    }

    public boolean isConfigured() {
        return provider.isConfigured();
    }

    @Transactional
    public Map<String, Object> portalSummary(String tenantId) {
        Map<String, Object> summary = new LinkedHashMap<>();
        StripeBillingAccount account = accounts.findById(tenantId).orElse(null);
        if (account != null && isPendingCheckoutTimedOut(account)) {
            if (tenantRepository.findByIdForUpdate(tenantId).isPresent()) {
                account = accounts.findById(tenantId).orElse(null);
                if (account != null) {
                    expirePendingCheckoutIfTimedOut(account);
                }
            }
        }
        summary.put("provider", provider.isConfigured() ? "STRIPE" : "UNAVAILABLE");
        summary.put("subscriptionPlan", account != null ? account.getSubscriptionPlan() : "STARTER");
        summary.put("subscriptionStatus", account != null ? account.getSubscriptionStatus() : "NOT_SUBSCRIBED");
        summary.put("pendingPlan", account != null ? account.getPendingPlan() : null);
        summary.put("checkoutSessionId", account != null ? account.getCheckoutSessionId() : null);
        summary.put("checkoutUrl", account != null ? account.getCheckoutUrl() : null);
        summary.put("checkoutExpiresAt", checkoutExpiresAtFor(account));
        summary.put("checkoutTimeoutSeconds", properties.effectiveCheckoutTimeoutSeconds());
        summary.put("currentPeriodStart", account != null ? account.getCurrentPeriodStart() : null);
        summary.put("currentPeriodEnd", account != null ? account.getCurrentPeriodEnd() : null);
        summary.put("cancelAtPeriodEnd", account != null && account.isCancelAtPeriodEnd());
        summary.put("latestInvoiceId", account != null ? account.getLatestInvoiceId() : null);
        summary.put("invoices", invoices.findTop10ByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::invoiceSummary).toList());
        summary.put("payments", payments.findTop10ByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::paymentSummary).toList());
        return summary;
    }

    @Transactional(readOnly = true)
    public List<String> findTimedOutPendingTenantIds() {
        Instant cutoff = clock.instant().minusSeconds(properties.effectiveCheckoutTimeoutSeconds());
        return accounts.findBySubscriptionStatusAndUpdatedAtBefore("CHECKOUT_PENDING", cutoff).stream()
                .map(StripeBillingAccount::getTenantId)
                .toList();
    }

    @Transactional
    public boolean expirePendingCheckoutForTenant(String tenantId) {
        if (tenantRepository.findByIdForUpdate(tenantId).isEmpty()) {
            return false;
        }
        StripeBillingAccount account = accounts.findById(tenantId).orElse(null);
        return account != null && expirePendingCheckoutIfTimedOut(account);
    }

    private Instant checkoutExpiresAtFor(StripeBillingAccount account) {
        if (account == null || !"CHECKOUT_PENDING".equals(account.getSubscriptionStatus())
                || account.getUpdatedAt() == null) {
            return null;
        }
        return account.getUpdatedAt().plusSeconds(properties.effectiveCheckoutTimeoutSeconds());
    }

    private boolean isPendingCheckoutTimedOut(StripeBillingAccount account) {
        Instant expiresAt = checkoutExpiresAtFor(account);
        return expiresAt != null && !expiresAt.isAfter(clock.instant());
    }

    private boolean expirePendingCheckoutIfTimedOut(StripeBillingAccount account) {
        if (!isPendingCheckoutTimedOut(account)) {
            return false;
        }
        String expiredSessionId = account.getCheckoutSessionId();
        if (expiredSessionId != null && !expiredSessionId.isBlank()) {
            StripeBillingProvider.CheckoutExpirationOutcome outcome = provider.expireCheckoutSession(expiredSessionId);
            if (outcome == StripeBillingProvider.CheckoutExpirationOutcome.ALREADY_COMPLETED) {
                log.info("Skipping auto-cancel for Stripe checkout session {} on tenant {} because Stripe reports it already completed",
                        expiredSessionId, account.getTenantId());
                return false;
            }
            if (outcome == StripeBillingProvider.CheckoutExpirationOutcome.PROVIDER_ERROR) {
                log.warn("Deferring auto-cancel for Stripe checkout session {} on tenant {} due to provider error",
                        expiredSessionId, account.getTenantId());
                return false;
            }
        }
        account.setCheckoutUrl(null);
        account.setCheckoutSessionId(null);
        account.setPendingPlan(null);
        account.setSubscriptionStatus(account.getStripeSubscriptionId() == null ? "NOT_SUBSCRIBED" : "canceled");
        accounts.saveAndFlush(account);
        log.info("Auto-canceled unpaid Stripe checkout session {} for tenant {} after {}s timeout",
                expiredSessionId, account.getTenantId(), properties.effectiveCheckoutTimeoutSeconds());
        return true;
    }

    private Map<String, Object> invoiceSummary(StripeBillingInvoice invoice) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("invoiceId", invoice.getStripeInvoiceId());
        result.put("status", invoice.getStatus());
        result.put("currency", invoice.getCurrency());
        result.put("amountDueMinor", invoice.getAmountDueMinor());
        result.put("amountPaidMinor", invoice.getAmountPaidMinor());
        result.put("periodStart", invoice.getPeriodStart());
        result.put("periodEnd", invoice.getPeriodEnd());
        result.put("hostedInvoiceUrl", invoice.getHostedInvoiceUrl());
        result.put("createdAt", invoice.getCreatedAt());
        return result;
    }

    private Map<String, Object> paymentSummary(StripeBillingPayment payment) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("paymentIntentId", payment.getStripePaymentIntentId());
        result.put("invoiceId", payment.getStripeInvoiceId());
        result.put("status", payment.getStatus());
        result.put("currency", payment.getCurrency());
        result.put("amountMinor", payment.getAmountMinor());
        result.put("failureCode", payment.getFailureCode());
        result.put("createdAt", payment.getCreatedAt());
        return result;
    }

    private ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "BILLING_UNAVAILABLE",
                "Stripe billing is not configured");
    }

    private ApiException providerFailure() {
        return new ApiException(HttpStatus.BAD_GATEWAY.value(), "BILLING_PROVIDER_ERROR",
                "Stripe billing request failed");
    }

    private String idempotencyKey(String operation, String tenantId, String requestKey) {
        return "op_" + operation + "_" + sha256Hex(operation + ":" + tenantId + ":" + requestKey);
    }

    private String sha256Hex(String material) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private void saveIdempotencyRecord(String scopedKey, String tenantId, String requestHash, PlanChangeResult result) {
        try {
            IdempotencyRecord record = new IdempotencyRecord();
            record.setIdempotencyKey(scopedKey);
            record.setTenantId(tenantId);
            record.setRequestHash(requestHash);
            record.setStatusCode(HttpStatus.OK.value());
            record.setResponseBody(objectMapper.writeValueAsString(result));
            idempotencyRecordRepository.save(record);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize billing idempotency record", e);
        }
    }

    private PlanChangeResult deserializeResult(String json) {
        try {
            return objectMapper.readValue(json, PlanChangeResult.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize billing idempotency record", e);
        }
    }

    public record PlanChangeResult(
            String plan,
            String stripeSubscriptionId,
            String status,
            String checkoutSessionId,
            String checkoutUrl,
            boolean changed,
            Instant checkoutExpiresAt) {
    }
}
