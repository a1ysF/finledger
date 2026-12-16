-- Build 05: Payments (Customer Account → Customer Account) become a third kind of Transfer.
-- V2's CHECK only allowed DEPOSIT and WITHDRAWAL. V2 has already run, so it is never edited
-- (rule 10: Flyway would refuse the changed checksum); the rule is replaced here instead.
-- Postgres re-checks existing rows when the new CHECK is added; they are all DEPOSIT/WITHDRAWAL.

ALTER TABLE transfers DROP CONSTRAINT transfers_kind_valid;
ALTER TABLE transfers ADD CONSTRAINT transfers_kind_valid
    CHECK (kind IN ('DEPOSIT', 'WITHDRAWAL', 'PAYMENT'));
