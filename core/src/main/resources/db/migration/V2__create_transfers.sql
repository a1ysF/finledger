-- Transfers: one row per attempt to move money, written once and never changed (rule 6).
-- Build 04 stores Completed Deposits and Withdrawals only. Later builds add what they need
-- through new migrations: Payment (05), idempotency key (07), Rejected + reason code (09),
-- Reversal link (10).

CREATE TABLE transfers (
    id               UUID          PRIMARY KEY,                  -- generated in Java
    kind             VARCHAR(12)   NOT NULL,
    from_account_id  UUID          NOT NULL REFERENCES accounts (id),
    to_account_id    UUID          NOT NULL REFERENCES accounts (id),
    amount           NUMERIC(19,4) NOT NULL,                     -- never DOUBLE PRECISION (rule 1)
    status           VARCHAR(10)   NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,

    CONSTRAINT transfers_kind_valid       CHECK (kind IN ('DEPOSIT', 'WITHDRAWAL')),
    CONSTRAINT transfers_status_valid     CHECK (status IN ('COMPLETED')),
    CONSTRAINT transfers_amount_positive  CHECK (amount > 0),
    -- MYR has 2 decimals. NUMERIC(19,4) could hold half a sen, so the database refuses it.
    CONSTRAINT transfers_amount_whole_sen CHECK (amount = ROUND(amount, 2)),
    CONSTRAINT transfers_two_accounts     CHECK (from_account_id <> to_account_id)
);
