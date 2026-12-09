ALTER TABLE stripe_webhook_event_receipts
    ADD COLUMN IF NOT EXISTS payload_sha256 VARCHAR(64);
