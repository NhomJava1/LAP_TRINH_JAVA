CREATE TABLE IF NOT EXISTS stripe_billing_accounts (
    tenant_id VARCHAR(64) PRIMARY KEY REFERENCES tenants(id) ON DELETE CASCADE,
    stripe_customer_id VARCHAR(128) UNIQUE,
    stripe_subscription_id VARCHAR(128) UNIQUE,
    checkout_session_id VARCHAR(128),
    checkout_url VARCHAR(2048),
    subscription_plan VARCHAR(32) NOT NULL DEFAULT 'STARTER',
    pending_plan VARCHAR(32),
    subscription_status VARCHAR(32) NOT NULL DEFAULT 'NOT_SUBSCRIBED',
    current_period_start TIMESTAMP WITH TIME ZONE,
    current_period_end TIMESTAMP WITH TIME ZONE,
    cancel_at_period_end BOOLEAN NOT NULL DEFAULT FALSE,
    latest_invoice_id VARCHAR(128),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS stripe_billing_invoices (
    id VARCHAR(64) PRIMARY KEY,
    stripe_invoice_id VARCHAR(128) NOT NULL UNIQUE,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    stripe_subscription_id VARCHAR(128),
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    amount_due_minor BIGINT NOT NULL DEFAULT 0,
    amount_paid_minor BIGINT NOT NULL DEFAULT 0,
    period_start TIMESTAMP WITH TIME ZONE,
    period_end TIMESTAMP WITH TIME ZONE,
    hosted_invoice_url VARCHAR(2048),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_stripe_billing_invoices_tenant_created
    ON stripe_billing_invoices (tenant_id, created_at DESC);

CREATE TABLE IF NOT EXISTS stripe_billing_payments (
    id VARCHAR(64) PRIMARY KEY,
    stripe_payment_intent_id VARCHAR(128) NOT NULL UNIQUE,
    stripe_invoice_id VARCHAR(128),
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    amount_minor BIGINT NOT NULL DEFAULT 0,
    failure_code VARCHAR(128),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_stripe_billing_payments_tenant_created
    ON stripe_billing_payments (tenant_id, created_at DESC);

CREATE TABLE IF NOT EXISTS stripe_webhook_event_receipts (
    stripe_event_id VARCHAR(128) PRIMARY KEY,
    event_type VARCHAR(128) NOT NULL,
    processing_status VARCHAR(32) NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
