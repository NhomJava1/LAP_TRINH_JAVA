package com.octapoint.core.billing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class StripeCheckoutExpirationWorker {

    private static final Logger log = LoggerFactory.getLogger(StripeCheckoutExpirationWorker.class);

    private final StripeBillingService stripeBillingService;
    private final StripeBillingProperties properties;

    public StripeCheckoutExpirationWorker(
            StripeBillingService stripeBillingService,
            StripeBillingProperties properties) {
        this.stripeBillingService = stripeBillingService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.billing.stripe.checkout-cleanup-poll-interval-ms:30000}")
    public void scheduledPoll() {
        if (!properties.isCheckoutCleanupWorkerEnabled()) {
            return;
        }
        expireStalePendingCheckouts();
    }

    public int expireStalePendingCheckouts() {
        int expiredCount = 0;
        for (String tenantId : stripeBillingService.findTimedOutPendingTenantIds()) {
            try {
                if (stripeBillingService.expirePendingCheckoutForTenant(tenantId)) {
                    expiredCount++;
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to auto-cancel timed-out Stripe checkout for tenant {}; will retry next poll",
                        tenantId, ex);
            }
        }
        return expiredCount;
    }
}
