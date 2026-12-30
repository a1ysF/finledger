# Build 08: Statements, error format and Swagger

## Summary

Every error FinLedger can produce now has the same JSON shape, RFC 7807 Problem Details plus a stable `reasonCode`, and it is built in one place. Before this build, 9 error handlers were spread over two controllers and had already drifted apart. The same unknown Account got a `reasonCode` from `/deposits` but not from `/accounts/{id}`. Every error Spring raised itself (bad JSON, failed validation, unknown URL) had no `reasonCode` at all. Even the codes that existed were missing the standard `type` and `instance` fields.

The build also adds account statements: an Account's Ledger Lines, newest first, each with the balance right after it, one page at a time. The API is published in Swagger UI, which is generated from the code, and in a Postman collection with a runnable demo flow.

Done-when met:
- **Same error shape everywhere:** `ErrorFormatApiTest` checks one row per error, 17 in all, including a deliberate 500.
- **Swagger lists every endpoint:** `ApiDocsTest` compares the docs with Spring's own list of registered endpoints, so endpoints added in later builds are covered too.

## What was built

- **`FinLedgerException`**: base class for our rule errors. Each carries a `Category` (`INVALID_REQUEST`, `NOT_FOUND`, `REJECTED`) and a Reason Code, and no HTTP status. The 7 existing exceptions extend it.
- **`GlobalExceptionHandler`** (`@RestControllerAdvice`, extending Spring's `ResponseEntityExceptionHandler`): one handler for every controller, and also for requests that matched no controller.
  - Our categories → 400 / 404 / 422.
  - Lock timeout → `503 TRY_AGAIN`.
  - Spring's own errors get a `reasonCode` in the one method they all pass through.
  - Anything unexpected → `500 INTERNAL_ERROR` with a generic message, while the real error goes to the server log.
  - The controllers lost all their handlers.
- **New Reason Codes:** `VALIDATION_FAILED`, `MALFORMED_REQUEST`, `INVALID_PAGE`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `INTERNAL_ERROR`.
- **V7 migration:** `ledger_lines.seq`. Existing lines are numbered in `created_at` order, then the column becomes `GENERATED ALWAYS AS IDENTITY`, continuing after the backfill. It's unique, and indexed with `account_id`.
- **Statement:** `GET /api/v1/accounts/{id}/statement?page=0&size=20` in `ledger/StatementController` and `StatementService`. Newest first by `seq`, `size` 1–100, `404` for an unknown Account. The response is DTOs with 2-decimal string amounts: `accountId, page, size, totalLines, totalPages, lines[]`.
- **Swagger:** springdoc-openapi 3.3.1 serves `/v3/api-docs` and `/swagger-ui.html`. `OpenApiConfig` names the API and adds a `Problem` error response to every endpoint. `@MoneyEndpoint` documents `201` (moved) vs `200` (Replay), and `@IdempotencyKeyHeader` marks the key as required.
- **Postman:** `docs/postman/` holds a collection and a local environment. The "Demo flow" folder runs 10 chained requests with 21 assertions: Deposit, Replay, Payment, rejection, both statements, two errors.
- **Tests:** `ErrorFormatApiTest` (17), `StatementApiTest` (11), `LedgerLineSeqMigrationTest` (3), `ApiDocsTest` (6). Two older tests were tightened (a `null`/missing amount must now answer `VALIDATION_FAILED`). 144 tests in total, up from 107.

The error shape, for every error:

```json
{ "type": "about:blank", "title": "Unprocessable Content", "status": 422,
  "detail": "Account … has insufficient funds", "instance": "/api/v1/withdrawals",
  "reasonCode": "INSUFFICIENT_FUNDS" }
```

## Key decisions and trade-offs

- **`reasonCode` is the contract; `detail` is for people.** A client program branches on the code (`TRY_AGAIN` → retry with the same key, `INSUFFICIENT_FUNDS` → tell the customer). If it matched on the sentence, our next rewording would break it silently. The status code alone isn't enough, because `422` already covers several Reason Codes.
- **Domain exceptions carry a category, not an HTTP status.** Only the web layer decides that `REJECTED` means `422`, so the rule code stays free of HTTP.
- **One global handler, no local ones.** A handler inside a controller only covers that controller, and it wins over the global one. Leaving any in place would let the shape drift again.
- **The 500 hides details on purpose.** A test throws an exception that contains a fake table name and checks that it never reaches the response.
- **`seq` instead of `created_at` for order.** Two lines can share a microsecond, and clocks can step back. A Postgres identity never repeats a number, and because an Account's lines are only written under its row lock, a later line for that Account always gets a bigger number. `seq` has gaps (rolled-back inserts), so it is for ordering, never for counting.
- **Page numbers, not cursors.** They're simple and they suit a console with page buttons. The cost is that a line arriving between two page requests shifts later pages by one. Cursor paging is deferred.
- **The statement endpoint lives in `ledger/`, not `AccountController`.** The ledger package already uses `AccountService`, so the other way round would make the two packages depend on each other.
- **The docs are generated, with a few honest fixes.** springdoc reads the controllers, so the docs can't drift from the code. It can't tell which status the global handler will choose at runtime, so every endpoint gets one `default` Problem Details response instead of guessed per-endpoint errors. Two annotations correct what it guessed wrong: Replay `200` vs created `201`, and the key being required (Spring reads it as optional only so that a missing key reaches our own `INVALID_IDEMPOTENCY_KEY`).
- **Postman is checked by hand, not in CI.** The collection was verified with Newman. The Maven build stays Java-only.
- **Deliberately deferred:** statement date filters and Transfer kind per line (console, Build 17); roles on the statement (Build 15); per-endpoint error lists in Swagger.

## Concepts demonstrated

| Concept | Where it lives |
| --- | --- |
| RFC 7807 Problem Details with a stable Reason Code | `error/GlobalExceptionHandler`, `error/FinLedgerException` |
| Global vs controller-local exception handling | `GlobalExceptionHandler` (`@RestControllerAdvice`) |
| Keeping HTTP out of the domain (error categories) | `FinLedgerException.Category` → `finLedger()` |
| Not leaking internals on a 500 | `GlobalExceptionHandler.unexpected`, `ErrorFormatApiTest.BoomController` |
| Offset pagination with a DTO page | `StatementService`, `LedgerLineRepository.findByAccountId`, `StatementResponse` |
| A database-owned sequence for ordering that can't tie | V7, `LedgerLine.seq` |
| Backfilling a new column on a table that has rows | V7 (same pattern as V6) |
| API docs generated from code (OpenAPI) | springdoc, `openapi/OpenApiConfig`, `@MoneyEndpoint`, `@IdempotencyKeyHeader` |
| Testing a migration against existing data | `LedgerLineSeqMigrationTest` |

## How it's tested

`cd core && ./mvnw verify` runs 144 tests with 0 failures, against a real PostgreSQL 16 from Testcontainers.

Red first, and proven able to fail:

| Code at the time | Caught by |
| --- | --- |
| Handlers spread over controllers | `ErrorFormatApiTest`: all 16 rows failed. 9 had no `reasonCode`, and even `INSUFFICIENT_FUNDS` lacked `type` and `instance` |
| `@NotNull` errors without a code | 6 tightened rows in `DepositWithdrawalApiTest` and `PaymentApiTest` |
| No V7 | `LedgerLineSeqMigrationTest`: no migration 7 |
| V7 numbering lines by disk order (`ctid`) | `existingLinesAreNumberedInTimeOrder`: `[60, 10, 30]` instead of `[10, 30, 60]` |
| Statement sorted by `id` instead of `seq` | 3 `StatementApiTest` tests, including the running-balance check over 30 lines |
| springdoc defaults only | `ApiDocsTest`: generic title, no `201`, no error responses |

The migration test runs Flyway against its own throwaway Postgres: migrate to V6, write lines out of time order, migrate to V7, check the numbers. The Postman Demo flow was also run with Newman against the real app on a throwaway database: 10 requests, 21 assertions, all passing.

## Next

Build 09 adds risk rules (the Per-Transfer Limit and the Daily Limit), freezing Accounts, and storing Rejected Transfers. A Rejected Transfer then uses up its Idempotency Key. The new Reason Codes plug into `FinLedgerException` and get rows in `ErrorFormatApiTest`. Before it starts, the owner sets up the Postman app and runs the Demo flow there.
