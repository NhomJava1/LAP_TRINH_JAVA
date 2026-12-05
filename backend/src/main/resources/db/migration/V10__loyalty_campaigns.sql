CREATE TABLE loyalty_campaigns (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    name VARCHAR(160) NOT NULL,
    status VARCHAR(24) NOT NULL,
    starts_at TIMESTAMP WITH TIME ZONE NOT NULL,
    ends_at TIMESTAMP WITH TIME ZONE NOT NULL,
    total_budget_points BIGINT NOT NULL CHECK (total_budget_points > 0),
    per_customer_cap_points BIGINT NOT NULL CHECK (per_customer_cap_points > 0),
    per_transaction_cap_points BIGINT NOT NULL CHECK (per_transaction_cap_points > 0),
    multiplier NUMERIC(8, 4) NOT NULL CHECK (multiplier > 1 AND multiplier <= 100),
    used_budget_points BIGINT NOT NULL DEFAULT 0 CHECK (used_budget_points >= 0),
    rule_version INTEGER NOT NULL DEFAULT 1,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_campaign_window CHECK (starts_at < ends_at),
    CONSTRAINT ck_campaign_budget CHECK (used_budget_points <= total_budget_points),
    CONSTRAINT uk_campaign_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX idx_campaign_tenant_status_window
    ON loyalty_campaigns (tenant_id, status, starts_at, ends_at);

CREATE TABLE loyalty_campaign_audience (
    campaign_id VARCHAR(64) NOT NULL REFERENCES loyalty_campaigns(id) ON DELETE CASCADE,
    audience_order INTEGER NOT NULL,
    customer_id VARCHAR(128) NOT NULL,
    PRIMARY KEY (campaign_id, customer_id),
    UNIQUE (campaign_id, audience_order)
);

CREATE TABLE loyalty_campaign_grants (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    campaign_id VARCHAR(64) NOT NULL REFERENCES loyalty_campaigns(id) ON DELETE CASCADE,
    customer_id VARCHAR(128) NOT NULL,
    ledger_entry_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    base_points BIGINT NOT NULL CHECK (base_points >= 0),
    bonus_points BIGINT NOT NULL CHECK (bonus_points >= 0),
    rule_version INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_campaign_grant_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT uk_campaign_grant_ledger UNIQUE (tenant_id, ledger_entry_id)
);

CREATE INDEX idx_campaign_grant_campaign_customer
    ON loyalty_campaign_grants (tenant_id, campaign_id, customer_id);
