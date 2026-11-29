-- Lets IdempotencyKeyCleanup find expired keys (created_at < cutoff) without scanning the table.
CREATE INDEX idx_idempotency_key_created_at ON idempotency_key (created_at);
