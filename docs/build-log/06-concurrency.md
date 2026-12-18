# Build 06: Concurrency, locks and lock ordering

## Summary

Until this build, two requests on the same Account at the same instant could both read the same balance and both act on it. A hundred parallel RM10 Payments from an account holding RM500 **all** completed. Every Transfer now locks its two Accounts' rows (`SELECT … FOR UPDATE`) before checking or changing anything, always lower ID first, so they queue instead of overspending or deadlocking. A Transfer that waits more than 5 s for a lock rolls back and answers `503 TRY_AGAIN`.

Done-when met: PRD acceptance test 1 (double-spend: 100 × RM10 from RM500 → exactly 50 complete, balance RM0.00) and acceptance test 2 (50 A→B + 50 B→A → all 100 complete, no deadlock) pass on every run. The BUILDS.md bonus ("remove the ordering, watch it fail") happened naturally: sender-first locking was the first thing to go green, and the deadlock test then failed against it.

## What was built

- **`AccountRepository.findByIdForUpdate(id)`**: `@Lock(PESSIMISTIC_WRITE)` plus a `jakarta.persistence.lock.timeout` hint of 5000 ms. No migration: the lock is on existing rows.
- **`LockOrder.lowestFirst(a, b)`** (`transfer/`): the single place the lock order is defined (rule 3, ADR 0005).
- **`TransferService`**: `deposit`, `withdraw` and `pay` all lock both Accounts through a private `lockBoth(fromId, toId)`, which locks in `LockOrder` and returns them by role. The System Account is locked like any other Account. `requireFunds` now runs after the lock. `move()` is unchanged.
- **`TransferController`**: `PessimisticLockingFailureException` (lock timeout or `deadlock detected`) → `503` Problem Details, `reasonCode: TRY_AGAIN`. Local to this controller until the global handler in Build 08.
- **Tests:** `LockOrderTest` (4 unit tests), `ConcurrencyTest` (3 tests, 100 threads each), `LockTimeoutTest` (1 test). 86 tests in total, up from 78.

What a Transfer does now, in order:

| Step | What | Holds locks? |
| --- | --- | --- |
| 1 | Validate amount, same-account and System Account rules (no database) | No |
| 2 | Lock both Accounts, lower ID first; `404` if either is missing | Acquiring (waits ≤ 5 s, else `503`) |
| 3 | Check funds against the balance this transaction now owns | Yes |
| 4 | `move()`: transfer row, two Ledger Lines, both balances | Yes |
| 5 | COMMIT (or ROLLBACK on any failure) | Released |

## Key decisions and trade-offs

- **Pessimistic, not optimistic (ADR 0005).** With a `@Version` column, 100 simultaneous Deposits on the System Account would give 1 success and 99 conflicts to retry, round after round, and every client would need retry logic. Row locks turn the clash into a short queue where all 100 succeed.
- **Lock order is the global ID order, whatever the direction.** A→B and B→A both lock the lower ID first, so neither can hold one row while waiting for the other. "Lower" is Java's `UUID.compareTo`, which is signed and disagrees with Postgres's byte order. That's safe because rows are locked one at a time in Java's order. A unit test pins the behaviour, and a comment warns against locking both rows with one SQL `ORDER BY id`.
- **Lock first, then check.** A funds check before the lock would read a balance another Transfer is about to change. The locked load is also the first load of each Account in the transaction, so Hibernate never holds a stale copy.
- **The System Account is locked too.** Without it, parallel Deposits and Withdrawals silently lost updates on SYSTEM's balance (and on the customer's: RM440 instead of RM500 in the red run). It makes SYSTEM a serialisation point, which is acceptable at this scale and worth measuring in the k6 stretch build (S5).
- **READ COMMITTED on purpose.** A transaction that waited for a lock then reads the newest committed balance. At REPEATABLE READ or SERIALIZABLE it would fail with a serialization error instead. A comment on `TransferService` records this assumption.
- **The timeout is proved, not trusted.** It wasn't certain Hibernate honours the timeout hint on Postgres. The test shows Hibernate 7.4 sends `set local lock_timeout = 5000` around the locking query and resets it after, so no pooled connection keeps it. No connection-wide fallback was needed.
- **Deliberately deferred:** a retry of a `503` is only safe once `Idempotency-Key` exists (Build 07); the Daily Limit check that must run after the lock (Build 09); moving the `503` handler to the global error handler (Build 08).

## Concepts demonstrated

| Concept | Where it lives |
| --- | --- |
| Race condition and lost update | `ConcurrencyTest` red runs; private log |
| Pessimistic row lock (`FOR UPDATE`, Hibernate `FOR NO KEY UPDATE`) | `AccountRepository.findByIdForUpdate` |
| Lock ordering to prevent deadlock | `LockOrder`, `TransferService.lockBoth`, `LockOrderTest` |
| Lock first, then check | `TransferService.withdraw`, `pay` |
| Isolation level chosen deliberately (READ COMMITTED) | `TransferService` class comment |
| Lock timeout and a safe "retry me" response | `@QueryHints` on the repository, `TransferController.tryAgain`, `LockTimeoutTest` |
| Deterministic concurrency tests (`ExecutorService` + `CountDownLatch`) | `ConcurrencyTest.runAtOnce` |

## How it's tested

`cd core && ./mvnw verify` → 86 tests, 0 failures, against a real PostgreSQL 16 from Testcontainers (an in-memory database locks differently). The concurrency tests release 100 tasks on 32 threads at once with a `CountDownLatch`. Their expected counts don't depend on which thread wins, so they aren't flaky. Each ends by asserting both ledger invariants.

Red first, and proven able to fail:

| Code at the time | Caught by |
| --- | --- |
| No locks (Build 05 code) | Acceptance test 1: all 100 Payments completed; RM1,000 left an account holding RM500 |
| Locks taken sender-first | Acceptance test 2: Postgres `deadlock detected` on more than a dozen Payments |
| Deposits and Withdrawals not locked | Parallel deposit/withdrawal test: balance RM440 instead of RM500, no error raised |
| No lock timeout | `LockTimeoutTest`: the request hung with no limit at all |

`LockTimeoutTest` holds a row lock on a raw JDBC connection, sends a real HTTP Payment, and expects `503 TRY_AGAIN` after 4–10 s with no money moved.

## Next

Build 07 adds the `Idempotency-Key` header on every money endpoint, so a retried request (including a retry after `503 TRY_AGAIN`) returns the stored result instead of moving money twice: acceptance test 3, including a parallel version.
