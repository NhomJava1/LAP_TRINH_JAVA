package com.octapoint.core.billing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface StripeBillingAccountRepository extends JpaRepository<StripeBillingAccount, String> {
    Optional<StripeBillingAccount> findByStripeCustomerId(String stripeCustomerId);
    Optional<StripeBillingAccount> findByStripeSubscriptionId(String stripeSubscriptionId);
    List<StripeBillingAccount> findBySubscriptionStatusAndUpdatedAtBefore(String subscriptionStatus, Instant cutoff);
}
