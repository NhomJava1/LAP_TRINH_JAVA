ALTER TABLE outbox_events
    ADD COLUMN IF NOT EXISTS lease_owner VARCHAR(128);

ALTER TABLE outbox_events
    ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_outbox_pending_lease
    ON outbox_events (status, lease_expires_at, order_key, created_at);

ALTER TABLE reconciliation_reports
    ADD COLUMN IF NOT EXISTS scope_tenant_id VARCHAR(64);

ALTER TABLE reconciliation_reports
    ADD COLUMN IF NOT EXISTS package_id VARCHAR(128);

ALTER TABLE reconciliation_reports
    ADD COLUMN IF NOT EXISTS network VARCHAR(32);

ALTER TABLE reconciliation_reports
    ADD COLUMN IF NOT EXISTS matched_accounts BIGINT NOT NULL DEFAULT 0;

ALTER TABLE reconciliation_reports
    ADD COLUMN IF NOT EXISTS mismatched_accounts BIGINT NOT NULL DEFAULT 0;

ALTER TABLE reconciliation_reports
    ADD COLUMN IF NOT EXISTS account_diffs TEXT;
