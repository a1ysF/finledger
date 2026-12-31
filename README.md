# FinLedger

[![CI](https://github.com/a1ysF/finledger/actions/workflows/ci.yml/badge.svg)](https://github.com/a1ysF/finledger/actions/workflows/ci.yml)

A money-movement engine for a digital bank: double-entry Transfers that never lose, duplicate or miscount a sen, with a tamper-proof audit trail.

**Status:** In progress: Builds 00–08 done, 9 of 24. Next: risk rules and freezing.

## Why this exists

A naive ledger (read the balance, subtract, save) fails in five ways:
- **Race conditions:** two requests spend the same RM100.
- **Rounding:** a `double` loses sen.
- **Duplicate payments:** a client retries after a timeout and the customer is charged twice.
- **Lost audit events:** money moves, then the app crashes before telling the audit system.
- **Silent drift:** a corrupted balance goes unnoticed for weeks.

FinLedger is built to show each failure and prove it can't happen, with automated tests as the evidence. **So far, race conditions, rounding and duplicate payments are solved. Silent drift is solved in part**: double-entry plus an invariant check in the tests, with reconciliation coming in Build 14. **Lost audit events** come with the outbox in Builds 11–13.

## What works today

- **Accounts:** create a Customer Account (starts at RM0.00, MYR) and read its balance and status.
- **Deposits and Withdrawals** through the single System Account. **Payments** between two Customer Accounts.
- **Double-entry Ledger Lines:** every Completed Transfer writes exactly two lines that sum to zero. Tests check after every money test that all lines sum to zero and each balance equals the sum of its lines.
- **Pessimistic locking in ascending ID order:** no double-spend and no deadlock. A lock waited on for more than 5 s answers `503 TRY_AGAIN`.
- **Idempotency Keys** on every money request: a retry is answered with a Replay of the stored Transfer. Reusing a key for a different request gets `422 IDEMPOTENCY_KEY_REUSED`.
- **Statements:** an Account's Ledger Lines, newest first, with the balance after each line, paged.
- **One error format:** RFC 7807 Problem Details with a stable `reasonCode` on every error, including Spring's own errors and a 500 that hides internal details.
- **Swagger UI** generated from the code, plus a **Postman collection** with a runnable demo flow.
- **CI:** GitHub Actions runs the full test suite against a real Postgres on every push and pull request.

## Architecture

```mermaid
flowchart LR
    client["Client system<br/>(e.g. a payments backend)"] -->|"REST + Idempotency-Key"| api

    subgraph core["core · Spring Boot (modular monolith)"]
        api["Controllers<br/>+ one global error handler"] --> engine["Transfer engine<br/>Money checks · locks in ID order · double-entry"]
    end

    engine -->|"one transaction"| pg[("Postgres 16 · ledger schema<br/>accounts · transfers · ledger_lines")]

    engine -.->|"planned · same transaction"| outbox[("outbox_events")]
    outbox -.->|"planned · relay"| kafka[["Kafka"]]
    kafka -.->|"planned"| audit["audit-consumer"]
    audit -.-> auditlog[("audit.audit_log")]
    console["Ops console · React<br/>planned"] -.-> api
    cloud["AWS EC2 + API Gateway · Netlify<br/>planned"]

    classDef planned stroke-dasharray: 5 5,color:#777
    class outbox,kafka,audit,auditlog,console,cloud planned
```

Solid boxes exist today. Dashed boxes are planned: the outbox, Kafka and the audit consumer in Builds 11–13, the console in 16–19, and AWS and Netlify in 20–22.

`core` is a modular monolith, not microservices: splitting Accounts and Transfers into separate services would turn one local database transaction into a distributed one, and that is where money gets lost ([ADR 0001](docs/adr/0001-modular-monolith-plus-audit-consumer.md)).

## How it handles failure

Every row below is tested against a real Postgres 16 (Testcontainers), not a mock.

| Failure | How FinLedger prevents it | Proven by |
| --- | --- | --- |
| **Double-spend:** 100 parallel RM10 Payments from RM500 | Both Accounts locked with `SELECT … FOR UPDATE` in one transaction; funds checked after the lock | `ConcurrencyTest` (exactly 50 complete, balance RM0.00) |
| **Deadlock:** A→B and B→A at once | Locks always taken lowest ID first ([ADR 0005](docs/adr/0005-pessimistic-locking-in-id-order.md)) | `ConcurrencyTest`, `LockOrderTest` |
| **A stuck lock hangs requests** | 5 s lock timeout → rollback → `503 TRY_AGAIN`, nothing changed | `LockTimeoutTest` |
| **Rounding error** | `BigDecimal` built from a String, `NUMERIC(19,4)`, one `Money` parser; more than 2 decimals is `400 INVALID_AMOUNT` | `PaymentApiTest` (0.10 + 0.20 + 0.30 = exactly 0.60), `MoneyTest` |
| **Duplicate Transfer on retry** | `Idempotency-Key` + Request Hash, unique per client; two racing duplicates return the winner's Transfer | `IdempotencyApiTest`, `ConcurrencyTest` (5 parallel sends, money moves once) |
| **Half-written Transfer** | Balances, the Transfer row and both Ledger Lines commit together or not at all | `DepositWithdrawalApiTest` (a forced database failure mid-Deposit leaves no trace) |
| **Overdraft** | A Customer Account can't go below zero: `422 INSUFFICIENT_FUNDS`, no money moved | `DepositWithdrawalApiTest`, `PaymentApiTest` |
| **Silent drift** | Double-entry; whole-database invariant checked after every money test | `LedgerInvariants`; reconciliation endpoint planned (Build 14) |
| **Statement order ties** | `seq` column numbered by Postgres, since `created_at` can tie | `StatementApiTest`, `LedgerLineSeqMigrationTest` |
| **Error leaks internals** | One global handler; an unexpected error is `500 INTERNAL_ERROR` with no stack trace | `ErrorFormatApiTest` (17 errors, one shape) |
| **Editing a Ledger Line** | Database user without UPDATE/DELETE on ledger rows | planned (Build 10) |
| **Lost audit event** | Transactional outbox ([ADR 0002](docs/adr/0002-transactional-outbox-for-audit-events.md)) | planned (Builds 11–12) |
| **Duplicate audit event** | Idempotent consumer keyed on `event_id` | planned (Build 13) |

**Acceptance tests** ([PRD](docs/PRD.md#testing-decisions)): v1 is done when all 7 pass in CI.
- ✅ 1 double-spend
- ✅ 2 deadlock
- ✅ 3 idempotency
- ✅ 4 rounding
- 🟡 7 invariant: passes in part; checked after every money test, becomes `GET /admin/reconciliation` in Build 14
- ⏳ 5 outbox (Build 12)
- ⏳ 6 duplicate event (Build 13)

## Tech stack

Java 21 · Spring Boot 4.2 · Maven · PostgreSQL 16 · Flyway · Spring Data JPA · springdoc-openapi · JUnit 6 · Testcontainers · Docker Compose · GitHub Actions. Planned: Kafka (KRaft), React + TypeScript, AWS (EC2, API Gateway), Netlify.

## Run it locally

**Prerequisites:** Java 21 and Docker (Docker Desktop on Windows or macOS). Maven is not needed: the repo includes the Maven wrapper.

```bash
git clone https://github.com/a1ysF/finledger.git
cd finledger

# 1. Database settings (git-ignored file; choose your own password)
cp infra/.env.example infra/.env

# 2. Start Postgres
docker compose -f infra/docker-compose.yml up -d

# 3. Run the app on http://localhost:8080 (Flyway creates the tables)
cd core
./mvnw spring-boot:run

# 4. Run the tests (Docker must be running; the tests start their own throwaway Postgres)
./mvnw verify
```

On Windows (PowerShell): `Copy-Item infra\.env.example infra\.env`, then `.\mvnw.cmd spring-boot:run` and `.\mvnw.cmd verify` from `core\`. The other commands are the same.

Check it's up: `curl http://localhost:8080/actuator/health` returns `"status":"UP"`.

## Try the API

- **Swagger UI:** http://localhost:8080/swagger-ui.html (OpenAPI JSON at `/v3/api-docs`).
- **Postman:** import [`docs/postman/`](docs/postman/) and run the **Demo flow (run in order)** folder. It opens two Accounts, makes a Deposit and its Replay, makes a Payment, gets `INSUFFICIENT_FUNDS` on an overdraw, and reads both Statements. Or run it from the command line:
  `npx newman run docs/postman/finledger-core.postman_collection.json -e docs/postman/local.postman_environment.json --folder "Demo flow (run in order)"`
- **curl:** open an Account, then deposit into it:

```bash
curl -s -X POST http://localhost:8080/api/v1/accounts \
  -H "Content-Type: application/json" -d '{"ownerName":"Aisyah"}'
# → {"id":"03d06b56-…","balance":"0.00","status":"ACTIVE",…}

curl -i -X POST http://localhost:8080/api/v1/deposits \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-deposit-001" \
  -d '{"accountId":"<id from above>","amount":"100.00"}'
# → 201 Created {"id":"d9cfba0b-…","kind":"DEPOSIT","amount":"100.00","status":"COMPLETED",…}
# Send it again with the same key: 200 OK with the same Transfer, and the balance stays RM100.00.
```

Amounts are JSON strings (`"100.00"`), never numbers, so they never pass through a floating-point type.

## Engineering approach

- **Test-first:** each build starts with a failing test, and each bug is shown failing before the fix. For example, Build 06 first showed 100 of 100 parallel Payments completing from an Account that could afford 50. Build 07 first showed one retried request moving RM10 twice.
- **Design decisions as ADRs:** the why behind locking, idempotency, the outbox and the architecture is in [`docs/adr/`](docs/adr/).
- **A build log per build:** what was built, the trade-offs and how it's tested, in [`docs/build-log/`](docs/build-log/).
- **One domain language:** [`GLOSSARY.md`](GLOSSARY.md) defines every term (Transfer, Payment, Ledger Line, Replay, …), and the code and tests use it.
- **AI-assisted development workflow:** built with Claude Code as a pair programmer, working under the rules in [`CLAUDE.md`](CLAUDE.md): plan before code, tests first, and money rules it may never break. I review every change and must be able to explain it before a build is closed.

## Roadmap

Full plan and progress: [`BUILDS.md`](BUILDS.md).

- **Risk rules**
  - 09 Per-Transfer and Daily Limits; freeze and unfreeze; Rejected Transfers stored with their Reason Code.
  - 10 Reversals; Ledger Lines append-only, enforced by database permissions; Transfer search.
- **Events and Kafka**
  - 11 Transactional outbox: the event is saved in the same transaction as the money.
  - 12 Kafka and the outbox relay: Transfers keep working while Kafka is down.
  - 13 Audit consumer: a separate app; duplicate events never make duplicate rows.
  - 14 Reconciliation: `GET /admin/reconciliation` reports any mismatch.
- **Security**
  - 15 JWT login and roles (`SERVICE`, `OPS`, `AUDITOR`, `ADMIN`); Idempotency Keys scoped per client.
- **Console**
  - 16 React + TypeScript scaffold, login and account list.
  - 17 Account page: balance, Statement, freeze controls.
  - 18 Transfer search, Reversal button and audit trail.
  - 19 Double-spend simulator.
- **Deploy**
  - 20 Dockerize the whole stack.
  - 21 Deploy to AWS EC2.
  - 22 API Gateway, HTTPS and Netlify.
  - 23 Final README and demo video: v1 done.

## Repo layout

```
core/                 Spring Boot app (Java 21)
  src/main/java/com/finledger/core/
    account/          Accounts API
    transfer/         Deposits, Withdrawals, Payments, locking, Idempotency Keys
    ledger/           Ledger Lines and Statements
    money/            Money parsing (BigDecimal, scale 2)
    error/            Global RFC 7807 error handler
    openapi/          Swagger / OpenAPI config
  src/main/resources/db/migration/   Flyway migrations V1–V7
  src/test/           API, concurrency and migration tests (Testcontainers)
infra/                docker-compose.yml, .env.example
docs/                 PRD.md, adr/, build-log/, postman/
.github/workflows/    CI
BUILDS.md             Build plan and tracker
GLOSSARY.md           Domain language
CLAUDE.md             Project rules and commands
```
