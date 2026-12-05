package com.octapoint.core.billing;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StripeWebhookEventReceiptRepository extends JpaRepository<StripeWebhookEventReceipt, String> {
}
