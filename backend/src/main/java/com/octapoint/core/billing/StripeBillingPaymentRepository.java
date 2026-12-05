package com.octapoint.core.billing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StripeBillingPaymentRepository extends JpaRepository<StripeBillingPayment, String> {
    Optional<StripeBillingPayment> findByStripePaymentIntentId(String stripePaymentIntentId);
    List<StripeBillingPayment> findTop10ByTenantIdOrderByCreatedAtDesc(String tenantId);
}
