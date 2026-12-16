-- The single System Account: all money enters and leaves the ledger through it.
-- Its balance is minus all money customers hold, so it may go negative (see the
-- accounts_customer_not_negative constraint in V1). The fixed ID matches SystemAccount.ID in Java.

INSERT INTO accounts (id, owner_name, type, currency, balance, status, created_at)
VALUES ('00000000-0000-0000-0000-000000000001', 'SYSTEM', 'SYSTEM', 'MYR', 0, 'ACTIVE', now());

-- There can only ever be one: a second SYSTEM row is refused.
CREATE UNIQUE INDEX accounts_single_system_account ON accounts (type) WHERE type = 'SYSTEM';
