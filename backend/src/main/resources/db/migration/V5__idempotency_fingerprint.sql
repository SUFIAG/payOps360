-- SHA-256 of the ingest request that created a payment. A repeat call with the same
-- Idempotency-Key but a different request body is rejected instead of silently replayed.
-- Existing rows stay NULL and keep replaying as before.
ALTER TABLE payments ADD COLUMN idempotency_fingerprint VARCHAR(64);
