-- Build 08: an order for each Account's Ledger Lines that can never tie, for statements.
-- created_at can't do it: two lines can get the same microsecond, and clocks can step back.
-- seq is a number Postgres hands out on INSERT. A line for an Account is only written while
-- that Account's row is locked (rule 3), so for one Account, higher seq = later line.
-- seq has gaps (a rolled-back INSERT keeps its number): use it for ordering, never counting.

-- 1. Add it empty, so the table can hold existing lines.
ALTER TABLE ledger_lines ADD COLUMN seq BIGINT;

-- 2. Number the existing lines in time order (id only breaks ties inside one Transfer).
UPDATE ledger_lines AS line
SET seq = numbered.n
FROM (SELECT id, row_number() OVER (ORDER BY created_at, id) AS n FROM ledger_lines) AS numbered
WHERE line.id = numbered.id;

-- 3. From now on every line must have one, and Postgres hands them out.
--    GENERATED ALWAYS: an INSERT that tries to choose its own seq is refused.
ALTER TABLE ledger_lines ALTER COLUMN seq SET NOT NULL;
ALTER TABLE ledger_lines ALTER COLUMN seq ADD GENERATED ALWAYS AS IDENTITY;

-- 4. Continue after the backfilled numbers (the identity would otherwise start at 1 again).
SELECT setval(pg_get_serial_sequence('ledger_lines', 'seq'),
              COALESCE((SELECT max(seq) FROM ledger_lines), 0) + 1,
              false);

-- 5. One number per line, and the statement query (one Account, newest first) reads this index.
CREATE UNIQUE INDEX ledger_lines_account_seq_idx ON ledger_lines (account_id, seq);
ALTER TABLE ledger_lines ADD CONSTRAINT ledger_lines_seq_unique UNIQUE (seq);
