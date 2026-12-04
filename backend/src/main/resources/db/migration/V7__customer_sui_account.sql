ALTER TABLE customer
    ADD COLUMN IF NOT EXISTS sui_account_id VARCHAR(128);

CREATE UNIQUE INDEX IF NOT EXISTS idx_customer_sui_account
    ON customer (sui_account_id)
    WHERE sui_account_id IS NOT NULL;
