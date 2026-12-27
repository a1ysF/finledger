-- Build 07: every Transfer carries the Idempotency Key it was made with (rule 4, ADR 0003).
-- (client_id, idempotency_key) is unique: the database, not Java, guarantees that one key
-- from one client can never make two Transfers, even when two requests race.
-- request_hash is the fingerprint of the request (RequestHash.java): a retry must match it.

-- 1. Nullable first: a database that already holds Transfers (a developer's machine) has
--    rows with no key, and NOT NULL would refuse them.
ALTER TABLE transfers
    ADD COLUMN client_id       VARCHAR(100),
    ADD COLUMN idempotency_key VARCHAR(100),
    ADD COLUMN request_hash    VARCHAR(64);

-- 2. Backfill rows made before keys existed. No real client is called 'legacy', and each row's
--    own id is unique, so these can never be replayed or clash with a real key. This one-time
--    UPDATE is a schema change by Flyway, not the app rewriting history (rule 6).
UPDATE transfers
SET client_id       = 'legacy',
    idempotency_key = id::text,
    request_hash    = 'legacy'
WHERE client_id IS NULL;

-- 3. From now on every Transfer must have all three.
ALTER TABLE transfers
    ALTER COLUMN client_id       SET NOT NULL,
    ALTER COLUMN idempotency_key SET NOT NULL,
    ALTER COLUMN request_hash    SET NOT NULL;

-- 4. The referee for two requests with the same key: the second INSERT waits for the first
--    transaction, then fails if it committed. IdempotentTransfers matches on this name.
ALTER TABLE transfers
    ADD CONSTRAINT transfers_client_key_unique UNIQUE (client_id, idempotency_key);
