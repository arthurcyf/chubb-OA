-- Idempotency keys are chosen by clients, so two callers can pick the same one. Scoping the
-- key to the caller stops one claimant's key from replaying another claimant's response.
-- The table has never been written to before this migration, so NOT NULL needs no backfill.
ALTER TABLE idempotency_key ADD COLUMN user_id UUID NOT NULL;
ALTER TABLE idempotency_key DROP CONSTRAINT idempotency_key_pkey;
ALTER TABLE idempotency_key ADD PRIMARY KEY (user_id, key);
