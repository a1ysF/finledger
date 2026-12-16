-- Ledger lines: the truth about money. Every Completed Transfer writes exactly two,
-- one per Account, equal and opposite, so they sum to zero (double-entry, rule 5).
-- accounts.balance is a cached copy; it must always equal the sum of an account's lines.

CREATE TABLE ledger_lines (
    id             UUID          PRIMARY KEY,                    -- generated in Java
    transfer_id    UUID          NOT NULL REFERENCES transfers (id),
    account_id     UUID          NOT NULL REFERENCES accounts (id),
    amount         NUMERIC(19,4) NOT NULL,                       -- negative = money left the Account
    balance_after  NUMERIC(19,4) NOT NULL,                       -- running balance, for statements (Build 08)
    created_at     TIMESTAMPTZ   NOT NULL,

    CONSTRAINT ledger_lines_amount_not_zero CHECK (amount <> 0),
    -- One line per Account per Transfer: a bug can't write the same side twice.
    CONSTRAINT ledger_lines_one_per_account UNIQUE (transfer_id, account_id)
);

-- Statements and reconciliation look lines up by account.
CREATE INDEX ledger_lines_account_id_idx ON ledger_lines (account_id);
