# Build 07: Idempotency keys

## Summary

A Transfer can commit while its response is lost on the way back. Since Build 06, `503 TRY_AGAIN` also explicitly asks the client to retry. Until this build, a retried Payment was simply a second valid Payment: the locks made the two queue, and both moved money. Every money endpoint now requires an `Idempotency-Key` header. A retry with the same key and the same request returns the stored Transfer (`200`), and no money moves. The same key on a different request is refused (`422 IDEMPOTENCY_KEY_REUSED`).

Done-when met: PRD acceptance test 3 (the same request sent 5 times in parallel with one key → money moves once, same Transfer ID every time) passes on every run. It also passes the sequential version, starting from the Build 04 "before" shown red: one key sent twice moved RM10 twice.

## What was built

- **V6 migration:** `client_id`, `idempotency_key` and `request_hash` on `transfers`, plus `UNIQUE (client_id, idempotency_key)` as `transfers_client_key_unique`. Added in four steps (nullable → backfill existing rows as `legacy` → `NOT NULL` → unique) so a database that already holds Transfers can migrate.
- **`IdempotentTransfers`** (new, in front of `TransferService`): the door every money request comes through. **Check 1** looks the key up before any transaction. If found, it replays: same Request Hash → stored Transfer, different → `422`. Otherwise it calls `TransferService` and turns both ways of losing a race into a replay of the winner.
- **`TransferService`:** **check 2** (`requireUnusedKey`) runs right after `lockBoth` and before `requireFunds`. `move()` stores the key and hash on the Transfer row.
- **`RequestHash`:** SHA-256 of `KIND|from|to|amount`, with the amount normalised to scale 2, so `"10.0"` and `"10.00"` are the same request.
- **`TransferController`:** reads the header, answers `201` (moved now) or `200` (replayed). New `400 INVALID_IDEMPOTENCY_KEY` for a missing, blank or over-100-character key, and `422 IDEMPOTENCY_KEY_REUSED`.
- **Tests:** `IdempotencyApiTest` (14), `RequestHashTest` (5), two new `ConcurrencyTest` cases. 107 tests in total, up from 86.

One Payment now:

| Step | What | Where | In a transaction? |
| --- | --- | --- | --- |
| 1 | Key usable? Amount valid? | `TransferController` | No |
| 2 | **Check 1:** key used before? → replay `200` / `422` | `IdempotentTransfers` | No (no locks) |
| 3 | Same-account and System Account rules | `TransferService` | Yes |
| 4 | Lock both Accounts, lower ID first | `lockBoth` | Yes (may wait) |
| 5 | **Check 2:** key used while we waited? → roll back, replay the winner | `requireUnusedKey` | Yes |
| 6 | Funds, then `move()` with the key on the row | `TransferService` | Yes |
| 7 | COMMIT; the unique constraint refuses a second row with this key | Postgres | Ends |

## Key decisions and trade-offs

- **The client chooses the key.** Only the client knows whether a request is a retry of an earlier attempt or a new Payment, and the key must exist before the first request is sent. A server-issued key would travel in the very response that can be lost.
- **Two Java checks plus a database referee.** Check 1 handles the ordinary retry cheaply, with no locks. Check 2, after the lock, handles a duplicate that arrived *while* the first was running. It must come before `requireFunds`, or a retry would see the money already gone and wrongly answer `INSUFFICIENT_FUNDS`. The `UNIQUE` constraint catches what no lock covers, such as the same key sent at the same instant for two Payments with no Account in common. Java gives the right answer; the database guarantees there's never a second row.
- **`IdempotentTransfers` is a separate bean and deliberately not `@Transactional`.** After an error, a Postgres transaction accepts no more queries. The "find the winner" lookup must run after `TransferService`'s transaction has rolled back, and a catch in a calling bean gives exactly that. Only the key's own constraint is treated as a lost race: any other integrity error is re-thrown.
- **A Request Hash, not a key-only match (ADR 0003).** Replaying on the key alone would silently drop a different request that reused it. The kind is part of the hash, so a key from `/transfers` can't be replayed on `/deposits`.
- **Keys never expire (ADR 0003).** The row holding the key is permanent anyway, and an expiry would let a late retry move money twice.
- **Requests that never reached a decision leave the key free:** `400`s (including `SYSTEM_ACCOUNT_NOT_ALLOWED`, carried over from Build 05), `404`, `503`. They write no row, so the client can fix the request and reuse the key.
- **Deliberately deferred:** a rejected Transfer using up its key (Build 09: rejections must become rows first, so a late retry can't complete a Payment the client was told had failed); the client ID taken from the login token instead of a fixed `default-client` (Build 15); moving the new handlers into the global error handler (Build 08).

## Concepts demonstrated

| Concept | Where it lives |
| --- | --- |
| Idempotency of unsafe requests (`Idempotency-Key`) | `IdempotentTransfers`, `TransferController` |
| Telling a retry from a misused key (request fingerprint) | `RequestHash`, `IdempotentTransfers.replay` |
| Check before business rules, re-check after waiting for a lock | `TransferService.requireUnusedKey` |
| Unique constraint as the race referee | V6, `IdempotentTransfers.isKeyConstraint` |
| Transaction boundaries across beans (catch after rollback) | `IdempotentTransfers.run`, `replayWinner` |
| Zero-downtime-style column addition (nullable → backfill → NOT NULL) | V6 |
| `201 Created` vs `200 OK` for a replay | `TransferController.respond` |

## How it's tested

`cd core && ./mvnw verify` → 107 tests, 0 failures, against a real PostgreSQL 16 from Testcontainers. Each money test ends by asserting the ledger invariants.

Red first, and proven able to fail:

| Code at the time | Caught by |
| --- | --- |
| Header ignored (Build 06 code) | `aRetriedPaymentMovesMoneyOnce`: RM10 moved twice, the retry got `201` and a new Transfer ID |
| Key matched without the hash | `theSameKeyWithADifferentAmountIsRefused`: RM50 silently replayed as the RM10 |
| `kind` left out of the hash | `RequestHashTest.theKindIsPartOfTheFingerprint` |
| Blank or missing key accepted; 101 characters reached the database | `aPaymentWithoutAUsableKeyIsRejected…`: `201` with money moved, or a `500` |
| No check after the lock | Acceptance test 3: 4 of 5 parallel retries answered `422 INSUFFICIENT_FUNDS` to a Payment that had succeeded |
| Unique violation not handled | `theUniqueConstraintRefusesASecondTransferWithTheSameKey`: a raw `500` |

The parallel test gives the payer exactly the amount of one Payment, so a wrong design shows up as `INSUFFICIENT_FUNDS` rather than hiding behind enough money. The unique-constraint test is made deterministic with a test-only trigger that holds the first transaction open.

## Next

Build 08 adds account statements with a running balance, moves every error into one global Problem Details handler with a stable `reasonCode`, and publishes the API in Swagger UI.
