CREATE TABLE IF NOT EXISTS user_identity_links (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL,
    provider_subject VARCHAR(255) NOT NULL,
    email VARCHAR(255),
    sui_zklogin_address VARCHAR(128),
    enoki_salt_ref VARCHAR(255),
    linked_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_identity_provider_subject UNIQUE (provider, provider_subject)
);

CREATE INDEX IF NOT EXISTS idx_identity_links_user
    ON user_identity_links (user_id);

CREATE TABLE IF NOT EXISTS oidc_auth_states (
    state VARCHAR(128) PRIMARY KEY,
    nonce VARCHAR(128) NOT NULL,
    redirect_uri VARCHAR(1024),
    code_verifier VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    consumed BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE IF NOT EXISTS audit_evidence_bundles (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64),
    anchor_id VARCHAR(64),
    period_start TIMESTAMP WITH TIME ZONE NOT NULL,
    period_end TIMESTAMP WITH TIME ZONE NOT NULL,
    entry_count BIGINT NOT NULL DEFAULT 0,
    manifest_sha256 VARCHAR(128) NOT NULL,
    sui_tx_digest VARCHAR(128),
    walrus_blob_id VARCHAR(128),
    encryption_algorithm VARCHAR(64) NOT NULL,
    encryption_mode VARCHAR(64) NOT NULL,
    seal_policy_id VARCHAR(128),
    key_version INTEGER NOT NULL DEFAULT 1,
    encrypted_iv VARCHAR(128) NOT NULL,
    encrypted_ciphertext TEXT NOT NULL,
    network VARCHAR(32),
    status VARCHAR(48) NOT NULL,
    created_by VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_audit_evidence_tenant_created
    ON audit_evidence_bundles (tenant_id, created_at DESC);

CREATE TABLE IF NOT EXISTS offline_balance_snapshots (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    customer_id VARCHAR(128) NOT NULL,
    device_id VARCHAR(128) NOT NULL,
    spendable_balance BIGINT NOT NULL,
    offline_spend_cap BIGINT NOT NULL,
    snapshot_version BIGINT NOT NULL,
    as_of TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    signature_hex VARCHAR(128) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_offline_snapshot_tenant_cust_device
    ON offline_balance_snapshots (tenant_id, customer_id, device_id, created_at DESC);

CREATE TABLE IF NOT EXISTS offline_sync_batches (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    device_id VARCHAR(128) NOT NULL,
    snapshot_id VARCHAR(64) NOT NULL,
    submitted_count INTEGER NOT NULL DEFAULT 0,
    accepted_count INTEGER NOT NULL DEFAULT 0,
    rejected_count INTEGER NOT NULL DEFAULT 0,
    conflict_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS offline_sync_results (
    id VARCHAR(64) PRIMARY KEY,
    batch_id VARCHAR(64) NOT NULL REFERENCES offline_sync_batches(id) ON DELETE CASCADE,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    operation_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    operation_type VARCHAR(16) NOT NULL,
    customer_id VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    reason_code VARCHAR(64),
    ledger_transaction_id VARCHAR(64),
    settlement_status VARCHAR(32),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_offline_sync_tenant_idem UNIQUE (tenant_id, idempotency_key)
);
