-- Phase 1: Customer PWA, Dynamic Member QR, Atomic Rewards/Vouchers & Plan-Gated Settlement

ALTER TABLE tenants
    ADD COLUMN IF NOT EXISTS slug VARCHAR(64),
    ADD COLUMN IF NOT EXISTS brand_color VARCHAR(16),
    ADD COLUMN IF NOT EXISTS logo_url VARCHAR(500);

UPDATE tenants
SET slug = LOWER(REPLACE(REPLACE(id, '_', '-'), ' ', '-'))
WHERE slug IS NULL OR slug = '';

UPDATE tenants
SET brand_color = '#0f766e'
WHERE brand_color IS NULL OR brand_color = '';

CREATE UNIQUE INDEX IF NOT EXISTS ux_tenants_slug
    ON tenants (slug);

ALTER TABLE customer
    ADD COLUMN IF NOT EXISTS onchain_seq BIGINT NOT NULL DEFAULT -1,
    ADD COLUMN IF NOT EXISTS onchain_baseline_points BIGINT NOT NULL DEFAULT 0;

UPDATE customer
SET onchain_seq = chain_seq
WHERE chain_seq >= 0 AND onchain_seq = -1;

ALTER TABLE ledger_entries
    ADD COLUMN IF NOT EXISTS settlement_status VARCHAR(24) NOT NULL DEFAULT 'PENDING';

CREATE TABLE IF NOT EXISTS customer_accounts (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    customer_id VARCHAR(128) NOT NULL,
    phone VARCHAR(32) NOT NULL,
    display_name VARCHAR(120),
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    last_login_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_customer_account_tenant_phone UNIQUE (tenant_id, phone)
);

CREATE INDEX IF NOT EXISTS idx_customer_accounts_tenant_customer
    ON customer_accounts (tenant_id, customer_id);

CREATE TABLE IF NOT EXISTS customer_otp_challenges (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    phone VARCHAR(32) NOT NULL,
    otp_hash VARCHAR(128) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_customer_otp_tenant_phone_created
    ON customer_otp_challenges (tenant_id, phone, created_at DESC);

CREATE TABLE IF NOT EXISTS rewards (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    title VARCHAR(160) NOT NULL,
    description TEXT,
    points_cost BIGINT NOT NULL,
    image_url VARCHAR(500),
    stock_total INTEGER,
    stock_remaining INTEGER,
    voucher_expiry_days INTEGER NOT NULL DEFAULT 30,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_rewards_tenant_active
    ON rewards (tenant_id, active);

CREATE TABLE IF NOT EXISTS customer_vouchers (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    customer_id VARCHAR(128) NOT NULL,
    reward_id VARCHAR(64) NOT NULL,
    reward_title VARCHAR(160) NOT NULL,
    code VARCHAR(32) NOT NULL,
    points_spent BIGINT NOT NULL,
    ledger_tx_id VARCHAR(64),
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    redeemed_at TIMESTAMP WITH TIME ZONE,
    redeemed_by VARCHAR(120),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_customer_vouchers_tenant_code UNIQUE (tenant_id, code)
);

CREATE INDEX IF NOT EXISTS idx_customer_vouchers_tenant_customer_created
    ON customer_vouchers (tenant_id, customer_id, created_at DESC);
