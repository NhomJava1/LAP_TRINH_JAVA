ALTER TABLE tenant_rules
    ADD COLUMN IF NOT EXISTS high_single_issue_threshold BIGINT NOT NULL DEFAULT 5000;

ALTER TABLE tenant_rules
    ADD COLUMN IF NOT EXISTS high_frequency_limit_per_min BIGINT NOT NULL DEFAULT 15;

ALTER TABLE tenant_rules
    ADD COLUMN IF NOT EXISTS auto_hold_enabled BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE tenant_rules
    ADD COLUMN IF NOT EXISTS rule_version INTEGER NOT NULL DEFAULT 1;

CREATE TABLE IF NOT EXISTS tenant_rule_versions (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    version INTEGER NOT NULL,
    earn_vnd_per_point BIGINT NOT NULL,
    redeem_value_vnd_per_point BIGINT NOT NULL,
    point_expiry_days INTEGER NOT NULL,
    silver_threshold_points BIGINT NOT NULL,
    gold_threshold_points BIGINT NOT NULL,
    silver_multiplier NUMERIC(5, 2) NOT NULL,
    gold_multiplier NUMERIC(5, 2) NOT NULL,
    high_single_issue_threshold BIGINT NOT NULL,
    high_frequency_limit_per_min BIGINT NOT NULL,
    auto_hold_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    changed_by VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_tenant_rule_version UNIQUE (tenant_id, version)
);

CREATE INDEX IF NOT EXISTS idx_tenant_rule_versions_tenant
    ON tenant_rule_versions (tenant_id, version DESC);

ALTER TABLE anomaly_alerts
    ADD COLUMN IF NOT EXISTS status VARCHAR(32) NOT NULL DEFAULT 'OPEN';

ALTER TABLE anomaly_alerts
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE anomaly_alerts
    ADD COLUMN IF NOT EXISTS reviewed_by VARCHAR(255);

ALTER TABLE anomaly_alerts
    ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE anomaly_alerts
    ADD COLUMN IF NOT EXISTS review_reason TEXT;

CREATE TABLE IF NOT EXISTS held_transactions (
    id VARCHAR(64) PRIMARY KEY,
    alert_id VARCHAR(64) NOT NULL UNIQUE REFERENCES anomaly_alerts(id) ON DELETE CASCADE,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    customer_id VARCHAR(128) NOT NULL,
    operation_type VARCHAR(16) NOT NULL,
    order_id VARCHAR(64) NOT NULL,
    amount_vnd BIGINT,
    points BIGINT NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    request_hash VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'HELD',
    ledger_transaction_id VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMP WITH TIME ZONE,
    resolved_by VARCHAR(255),
    resolution_reason TEXT,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_held_tx_tenant_status
    ON held_transactions (tenant_id, status, created_at DESC);

CREATE TABLE IF NOT EXISTS tenant_modules (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    module_code VARCHAR(64) NOT NULL,
    module_version VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    config_json TEXT,
    sui_policy_object_id VARCHAR(128),
    sui_cap_object_id VARCHAR(128),
    requested_by VARCHAR(255),
    approved_by VARCHAR(255),
    deployed_at TIMESTAMP WITH TIME ZONE,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_tenant_module_code UNIQUE (tenant_id, module_code)
);

CREATE TABLE IF NOT EXISTS tenant_role_permissions (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    role_name VARCHAR(32) NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    granted BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_tenant_role_permission UNIQUE (tenant_id, role_name, permission_code)
);
