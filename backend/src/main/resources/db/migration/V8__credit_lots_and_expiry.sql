CREATE TABLE credit_lots (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL REFERENCES tenants(id),
    customer_id VARCHAR(128) NOT NULL,
    source_transaction_id VARCHAR(64) REFERENCES ledger_entries(id),
    issued_points BIGINT NOT NULL CHECK (issued_points > 0),
    remaining_points BIGINT NOT NULL CHECK (remaining_points >= 0 AND remaining_points <= issued_points),
    expires_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX idx_credit_lot_source_transaction
    ON credit_lots(source_transaction_id)
    WHERE source_transaction_id IS NOT NULL;
CREATE INDEX idx_credit_lot_customer_expiry
    ON credit_lots(tenant_id, customer_id, expires_at, created_at)
    WHERE remaining_points > 0;

CREATE TABLE credit_lot_consumptions (
    id VARCHAR(64) PRIMARY KEY,
    credit_lot_id VARCHAR(64) NOT NULL REFERENCES credit_lots(id),
    redemption_transaction_id VARCHAR(64) NOT NULL REFERENCES ledger_entries(id),
    points BIGINT NOT NULL CHECK (points > 0),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_credit_lot_redemption UNIQUE (credit_lot_id, redemption_transaction_id)
);
CREATE INDEX idx_credit_lot_consumption_redemption
    ON credit_lot_consumptions(redemption_transaction_id);

UPDATE customer
SET external_customer_id = CASE
        WHEN LEFT(id, CHAR_LENGTH(tenant_id) + 1) = tenant_id || ':'
        THEN SUBSTRING(id FROM CHAR_LENGTH(tenant_id) + 2)
        ELSE id
    END
WHERE external_customer_id IS NULL;

-- Preserve existing customer balances as non-expiring legacy lots. Historical
-- databases do not retain enough per-issue balance attribution to safely
-- recreate expiry or redemption allocation for these points.
INSERT INTO credit_lots (
    id, tenant_id, customer_id, source_transaction_id,
    issued_points, remaining_points, expires_at, created_at
)
SELECT 'legacy_' || md5(c.id),
       c.tenant_id,
       COALESCE(NULLIF(c.external_customer_id, ''),
           CASE
               WHEN LEFT(c.id, CHAR_LENGTH(c.tenant_id) + 1) = c.tenant_id || ':'
               THEN SUBSTRING(c.id FROM CHAR_LENGTH(c.tenant_id) + 2)
               ELSE c.id
           END),
       NULL,
       c.balance,
       c.balance,
       NULL,
       COALESCE(c.created_at, CURRENT_TIMESTAMP)
FROM customer c
WHERE c.balance > 0
ON CONFLICT (id) DO NOTHING;

ALTER TABLE reconciliation_reports
    ADD COLUMN db_settled_expired_points BIGINT NOT NULL DEFAULT 0;
