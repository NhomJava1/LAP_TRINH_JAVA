package com.octapoint.core.billing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StripeBillingInvoiceRepository extends JpaRepository<StripeBillingInvoice, String> {
    Optional<StripeBillingInvoice> findByStripeInvoiceId(String stripeInvoiceId);
    List<StripeBillingInvoice> findTop10ByTenantIdOrderByCreatedAtDesc(String tenantId);
}
