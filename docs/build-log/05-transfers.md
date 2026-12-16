# Build 05: Transfers, happy path and money rules

## Summary

Customers can now pay each other. `POST /api/v1/transfers` records a Payment between two Customer Accounts. It goes through the same double-entry `move()` as Deposits and Withdrawals: one transfer row, two Ledger Lines that sum to zero, one database transaction. Every amount on every money endpoint now passes through a single `Money` helper: built from a String, exactly 2 decimals, compared with `compareTo`, and never rounded. Writing its tests first exposed a real gap in Build 04: `"1E+3"` was accepted as a RM1,000 deposit.

Done-when met: PRD acceptance test 4 (RM0.10 + RM0.20 + RM0.30 = exactly RM0.60; 3-decimal amounts rejected) passes, and a Payment writes one transfer row and two ledger lines.

## What was built

- **Migration** `V5__allow_payment_kind.sql` replaces V2's `transfers_kind_valid` CHECK so it also allows `PAYMENT`. V2 is not edited.
- **`Money`** (`core/src/main/java/com/finledger/core/money/`):
  - `parse(String)` accepts only plain digits with at most 2 decimals (no sign, spaces or exponent), rejects values ≤ 0, and returns scale 2 via `setScale(2, RoundingMode.UNNECESSARY)`.
  - `isLessThan(a, b)` wraps `compareTo`.
  - Bad input throws `InvalidAmountException` → `400 INVALID_AMOUNT`.
- **Payments** (`transfer/`):
  - `TransferService.pay()` (`@Transactional`) runs its checks in a fixed order, then calls the unchanged `move()`.
  - A shared `requireFunds()` is now used by both `withdraw()` and `pay()`.
  - `TransferRequest` record, `PAYMENT` kind, and `SystemAccountNotAllowedException`.
- **Edge validation:** all three money endpoints call `Money.parse` in the controller. The request records keep only `@NotNull`.
- **Tests:** `MoneyTest` (23 unit tests), `PaymentApiTest` (17 integration tests), and a strengthened `DepositWithdrawalApiTest`. 78 tests in total, up from 34.

`pay()` checks in this order and writes nothing on any failure:

| Order | Check | Result |
| --- | --- | --- |
| 1 | Amount valid (controller) | `400 INVALID_AMOUNT` |
| 2 | Two different accounts | `400 SAME_ACCOUNT` |
| 3 | Neither side is the System Account | `400 SYSTEM_ACCOUNT_NOT_ALLOWED` |
| 4 | Both accounts exist | `404 ACCOUNT_NOT_FOUND` |
| 5 | Sender has enough money | `422 INSUFFICIENT_FUNDS` |
| — | All pass | `201 Created`, kind `PAYMENT` |

## Key decisions and trade-offs

- **One door for amounts instead of annotations on each request.** Bean Validation (`@DecimalMin`, `@Digits`) was copied onto every request record and let `"1E+3"` and `"+5"` through, because both are valid `BigDecimal` text. A plain-Java `Money` class holds the rule once, is unit-tested in milliseconds, and gives a stable `INVALID_AMOUNT` reason code.
- **Reject, never round.** `setScale(2, UNNECESSARY)` throws instead of rounding, and the format check refuses a third decimal before that. A half-sen amount is a client error, not something to fix silently.
- **`Money` returns `BigDecimal`; it isn't a new value type.** Entities, JPA and `NUMERIC` already use `BigDecimal`. Wrapping it would touch every layer for little gain at this stage.
- **The System Account is refused in Payments** with a new reason code, not with `SAME_ACCOUNT`. SYSTEM → customer would really be a Deposit recorded under the wrong kind, and the Daily Limit (Build 09) counts by kind.
- **Cheap checks first, pinned by a test.** Same-account and SYSTEM checks need no database and come before the funds check. A self-payment of RM1,000,000 answers `SAME_ACCOUNT`, not `INSUFFICIENT_FUNDS`.
- **Deliberately deferred:**
  - `ACCOUNT_FROZEN` waits for Build 09. There's no freeze endpoint yet, so a test would have to fake the state with SQL, and Build 09 changes rejections to be stored anyway.
  - No currency check: a V1 CHECK allows only MYR, so the check could never fail.
  - Still no row locks (Build 06) and no Idempotency-Key (Build 07).

## Concepts demonstrated

| Concept | Where it lives |
| --- | --- |
| BigDecimal from String, scale, `compareTo` vs `equals` | `Money.parse()`, `Money.isLessThan()`, `MoneyTest` |
| Never rounding money (`RoundingMode.UNNECESSARY`) | `Money.parse()` |
| Validation at the edge, single source of truth | `TransferController` → `Money.parse` |
| Payment as the third kind of double-entry Transfer | `TransferService.pay()` → `move()` |
| Ordered business checks, 400 vs 404 vs 422 | `TransferService.pay()`, `PaymentApiTest` |
| Changing a constraint with a new migration | `V5__allow_payment_kind.sql` |
| Test pyramid: unit tests for rules, integration tests for wiring | `MoneyTest` vs `PaymentApiTest` |

## How it's tested

`cd core && ./mvnw verify` → 78 tests, 0 failures, against a real PostgreSQL 16 from Testcontainers. Every money test checks that no money moved where it shouldn't, and ends by asserting both ledger invariants.

Red first, and proven able to fail:

| Change | Caught by |
| --- | --- |
| Plain `new BigDecimal(text)` (Build 04 behaviour) | `MoneyTest`: 8 invalid amounts silently accepted; `DepositWithdrawalApiTest`: `"1E+3"` gave `201` |
| `pay()` without V5 | done-when test: Postgres `transfers_kind_valid` violation |
| `pay()` without a funds check | `422` test: Postgres `accounts_customer_not_negative` raised a `500` instead |
| No SYSTEM check | Aisyah → SYSTEM returned `201`, a Withdrawal recorded as `PAYMENT` |
| `/transfers` bypassing `Money.parse` | 4 invalid-amount cases |
| `Money.parse` reading through a `double` | rounding acceptance test: `ArithmeticException: Rounding necessary` |

## Next

Build 06 adds row locks (`SELECT … FOR UPDATE`) in ascending ID order, so many Payments from one account at the same moment can't overspend it or deadlock: acceptance tests 1 and 2.
