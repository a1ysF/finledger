# Build 04: Deposits and withdrawals with double-entry

## Summary

Money can now move. `POST /api/v1/deposits` and `POST /api/v1/withdrawals` record each movement as a Transfer with two equal and opposite Ledger Lines, against a seeded System Account that stands for money outside the bank. Balances, the transfer row and both lines commit in one database transaction or not at all. A reusable invariant check (all lines sum to zero; every balance equals the sum of its lines) runs after every money test. Entities now implement `Persistable<UUID>`, so saving a new row is one `INSERT` instead of `SELECT` + `INSERT`.

Done-when met: deposit RM100, withdraw RM30 → balance RM70, four ledger lines, invariant holds.

## What was built

- **Migrations** (`core/src/main/resources/db/migration/`):
  - `V2__create_transfers.sql`: `ledger.transfers`. CHECKs for positive, whole-sen amounts and two different accounts; foreign keys to `accounts`.
  - `V3__create_ledger_lines.sql`: `ledger.ledger_lines`, a signed `amount` and `balance_after` per account per transfer. `amount <> 0`, `UNIQUE (transfer_id, account_id)`, index on `account_id`.
  - `V4__seed_system_account.sql`: the System Account with a fixed UUID; a partial unique index allows only one `SYSTEM` row.
- **Transfer engine** (`core/src/main/java/com/finledger/core/transfer/`): `TransferService.deposit()` / `withdraw()` (`@Transactional`) share a private `move()` that debits, credits, saves one `Transfer` and two `LedgerLine`s. Request records validate amounts at the edge; `TransferController` maps domain errors to RFC 7807 Problem Details with a `reasonCode`.
- **Entities**: `Transfer`, `LedgerLine`; `Account` gains `credit()` / `debit()` and `Persistable<UUID>`.
- **Tests**: `LedgerInvariants` (shared helper), `DepositWithdrawalApiTest` (22 tests), `AccountPersistenceTest` (statement count). 34 tests in total.

| Request | Result |
| --- | --- |
| Valid deposit / withdrawal | `201 Created`, Transfer body |
| Withdrawal beyond balance | `422`, `INSUFFICIENT_FUNDS` |
| Unknown account | `404` |
| System Account as the customer | `400` |
| Amount ≤ 0, more than 2 decimals, missing, not a number | `400` |

## Key decisions and trade-offs

- **A System Account instead of one-sided deposits.** Money from outside the bank needs an opposite line, or the ledger can't sum to zero and a bug that creates money looks like a normal balance. SYSTEM's balance is negative by design: minus the total held by customers. It is exempt from the non-negative check and from `INSUFFICIENT_FUNDS`.
- **The cached balance stays, checked by the invariant.** `accounts.balance` avoids summing lines on every read; invariant rule 2 catches any drift from the lines, which remain the source of truth.
- **Balances updated by dirty checking, not explicit `save()`.** The service changes loaded entities and Hibernate writes the `UPDATE`s at commit. This only works inside a transaction, which the "remove `@Transactional`" experiment confirmed (four tests failed, not one).
- **Rollback proven with a real database failure.** The test installs a Postgres trigger that rejects one account's ledger line, instead of a Mockito spy on our own repository. It fails at the real boundary, needs no separate Spring context, and keeps working if the Java code changes how it saves.
- **Funds checked in Java and in Postgres.** `withdraw()` refuses with a clean `422` before anything is written; the `accounts_customer_not_negative` CHECK from Build 02 is the backstop.
- **Deliberately deferred.** No `Idempotency-Key` yet (CLAUDE.md rule 4): a retried request moves money twice until Build 07, which will demonstrate the before and after. No row locks: two concurrent withdrawals can lose an update until Build 06. Ledger rows are not yet protected against `UPDATE`/`DELETE` in the database (Build 10).

## Concepts demonstrated

| Concept | Where it lives |
| --- | --- |
| Double-entry bookkeeping, System Account | `TransferService.move()`, `V4__seed_system_account.sql` |
| Invariants as a test oracle | `LedgerInvariants.assertHold()` |
| ACID transactions, atomic rollback | `@Transactional` on `deposit()` / `withdraw()`; rollback test with a trigger |
| Spring's transactional proxy | controller → service call |
| Hibernate dirty checking | `Account.credit()` / `debit()`, no `save()` for balances |
| `Persistable<UUID>` and `isNew()` | `Account`, `Transfer`, `LedgerLine` |
| Database constraints as a second guard | CHECKs and unique indexes in V2–V4 |
| Validation at the edge, Problem Details with `reasonCode` | request records, `TransferController` |

## How it's tested

`cd core && ./mvnw verify` → 34 tests, 0 failures, against a real PostgreSQL 16 from Testcontainers. Every money test ends by asserting both ledger invariants over the whole database.

The tests were shown to catch real mistakes by breaking the code on purpose and restoring it:

| Change | Caught by |
| --- | --- |
| `@Transactional` removed from `deposit()` | 4 tests: rollback, deposit, done-when, insufficient funds |
| Funds check removed from `withdraw()` | insufficient-funds test (Postgres CHECK error instead of `422`) |
| `amount.negate()` → `amount` | `LedgerInvariants`: lines no longer sum to zero |
| `Persistable` removed from `Account` | `AccountPersistenceTest`: 2 statements instead of 1 |

## Next

Build 05 adds Transfers between two Customer Accounts, the happy path and the money rules, built on the same `move()` and checked by the same invariants.
