package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.AccountService;
import com.finledger.core.account.SystemAccount;
import com.finledger.core.ledger.LedgerInvariants;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Many Transfers on the same Accounts at the same instant, against a real Postgres
 * (an in-memory database locks differently). Threads call IdempotentTransfers directly:
 * it's the public money interface, and HTTP status codes are covered by the API tests.
 *
 * The expected outcome never depends on which thread wins, so these tests are not
 * flaky: with correct locking the counts are the same on every run.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ConcurrencyTest {

    @Autowired
    IdempotentTransfers transfers;

    @Autowired
    AccountService accounts;

    @Autowired
    JdbcTemplate jdbc;

    ExecutorService pool;

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(32);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /** PRD acceptance test 1: RM500, 100 parallel Payments of RM10 → exactly 50 complete. */
    @Test
    void oneHundredParallelPaymentsNeverOverspendTheSender() throws Exception {
        UUID aisyah = accounts.openCustomerAccount("Aisyah binti Ahmad").getId();
        UUID bala = accounts.openCustomerAccount("Bala a/l Kumar").getId();
        transfers.deposit(freshKey(), aisyah, new BigDecimal("500.00"));

        Outcomes outcomes = runAtOnce(100, i -> transfers.pay(freshKey(), aisyah, bala, new BigDecimal("10.00")));

        assertThat(outcomes.unexpected).as("no errors other than INSUFFICIENT_FUNDS").isEmpty();
        assertThat(outcomes.completed).hasValue(50);
        assertThat(outcomes.insufficientFunds).hasValue(50);
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("0.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("500.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * PRD acceptance test 2: 50 A→B and 50 B→A at once → all complete, none deadlock.
     * Sender-first locking would let A→B hold A and wait for B while B→A holds B and waits for A.
     */
    @Test
    void oppositePaymentsAllCompleteWithoutDeadlock() throws Exception {
        UUID a = accounts.openCustomerAccount("Aisyah binti Ahmad").getId();
        UUID b = accounts.openCustomerAccount("Bala a/l Kumar").getId();
        transfers.deposit(freshKey(), a, new BigDecimal("1000.00"));
        transfers.deposit(freshKey(), b, new BigDecimal("1000.00"));

        Outcomes outcomes = runAtOnce(100, i -> {
            if (i % 2 == 0) {
                transfers.pay(freshKey(), a, b, new BigDecimal("10.00"));
            } else {
                transfers.pay(freshKey(), b, a, new BigDecimal("10.00"));
            }
        });

        assertThat(outcomes.unexpected).as("no deadlocks, no timeouts, no other errors").isEmpty();
        assertThat(outcomes.completed).hasValue(100);
        // Equal flows both ways (50 × RM10 each), so each ends where it started; together A + B is unchanged.
        assertThat(balanceOf(a)).isEqualByComparingTo("1000.00");
        assertThat(balanceOf(b)).isEqualByComparingTo("1000.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * Deposits and Withdrawals both touch the System Account, in opposite directions
     * (SYSTEM → customer, customer → SYSTEM). They need the same locks in the same order:
     * without locks SYSTEM's balance loses updates; sender-first, they would deadlock.
     */
    @Test
    void parallelDepositsAndWithdrawalsKeepEveryBalanceExact() throws Exception {
        UUID aisyah = accounts.openCustomerAccount("Aisyah binti Ahmad").getId();
        transfers.deposit(freshKey(), aisyah, new BigDecimal("500.00"));
        BigDecimal systemBefore = balanceOf(SystemAccount.ID);

        // 50 Withdrawals of RM10 can take at most RM500, so none can be refused, whatever the order.
        Outcomes outcomes = runAtOnce(100, i -> {
            if (i % 2 == 0) {
                transfers.deposit(freshKey(), aisyah, new BigDecimal("10.00"));
            } else {
                transfers.withdraw(freshKey(), aisyah, new BigDecimal("10.00"));
            }
        });

        assertThat(outcomes.unexpected).as("no lost updates, deadlocks or other errors").isEmpty();
        assertThat(outcomes.completed).hasValue(100);
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("500.00");
        assertThat(balanceOf(SystemAccount.ID)).isEqualByComparingTo(systemBefore);
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * PRD acceptance test 3, parallel: one Payment sent 5 times at once with one key, as a
     * client retrying too eagerly would. Aisyah holds only RM10 on purpose: a request that
     * reached the funds check after the first committed would wrongly answer INSUFFICIENT_FUNDS
     * (concept 4). With more money that bug would stay hidden.
     */
    @Test
    void fiveParallelRequestsWithOneKeyMoveMoneyOnce() throws Exception {
        UUID aisyah = accounts.openCustomerAccount("Aisyah binti Ahmad").getId();
        UUID bala = accounts.openCustomerAccount("Bala a/l Kumar").getId();
        transfers.deposit(freshKey(), aisyah, new BigDecimal("10.00"));
        String key = freshKey();
        ConcurrentLinkedQueue<IdempotentTransfers.Outcome> answers = new ConcurrentLinkedQueue<>();

        Outcomes outcomes = runAtOnce(5, i -> answers.add(transfers.pay(key, aisyah, bala, new BigDecimal("10.00"))));

        assertThat(outcomes.insufficientFunds).as("a retry is never refused for funds").hasValue(0);
        assertThat(outcomes.unexpected).as("no unique-key or other errors reach the client").isEmpty();
        assertThat(answers).hasSize(5);
        assertThat(answers).filteredOn(answer -> !answer.replayed()).as("exactly one made the Transfer").hasSize(1);
        assertThat(answers).extracting(answer -> answer.transfer().getId())
                .as("all five got the same Transfer").containsOnly(answers.peek().transfer().getId());
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("0.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("10.00");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger.transfers WHERE idempotency_key = ?", Integer.class, key)).isEqualTo(1);
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * The final referee: UNIQUE (client_id, idempotency_key). A client bug sends one key for two
     * different Payments with no Account in common, so the locks never meet and both pass the
     * Java key checks. Postgres makes B's INSERT wait for A's transaction, then refuses it.
     *
     * Deterministic, not a race: a test trigger holds A's transaction open for 2 s after its
     * Transfer row is written, and B starts while A is still uncommitted.
     */
    @Test
    void theUniqueConstraintRefusesASecondTransferWithTheSameKey() throws Exception {
        UUID aisyah = accounts.openCustomerAccount("Aisyah binti Ahmad").getId();
        UUID bala = accounts.openCustomerAccount("Bala a/l Kumar").getId();
        UUID chen = accounts.openCustomerAccount("Chen Wei Ling").getId();
        UUID dina = accounts.openCustomerAccount("Dina Rahman").getId();
        transfers.deposit(freshKey(), aisyah, new BigDecimal("10.00"));
        transfers.deposit(freshKey(), chen, new BigDecimal("10.00"));
        String key = freshKey();

        slowLedgerLinesFor(aisyah);
        try {
            var paymentA = pool.submit(() -> transfers.pay(key, aisyah, bala, new BigDecimal("10.00")));
            Thread.sleep(500);   // A has written its Transfer row and is now sleeping, uncommitted

            long startedAt = System.nanoTime();
            Throwable paymentB = catchThrowable(() -> transfers.pay(key, chen, dina, new BigDecimal("10.00")));
            Duration waited = Duration.ofNanos(System.nanoTime() - startedAt);

            assertThat(paymentA.get(10, TimeUnit.SECONDS).replayed()).as("A made the Transfer").isFalse();
            assertThat(paymentB).as("B: same key, different request").isInstanceOf(IdempotencyKeyReusedException.class);
            assertThat(waited).as("B really waited on the unique index for A").isGreaterThan(Duration.ofMillis(800));
        } finally {
            stopSlowingLedgerLines();
        }

        assertThat(balanceOf(aisyah)).isEqualByComparingTo("0.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("10.00");
        assertThat(balanceOf(chen)).as("B rolled back completely").isEqualByComparingTo("10.00");
        assertThat(balanceOf(dina)).isEqualByComparingTo("0.00");
        LedgerInvariants.assertHold(jdbc);
    }

    // ---- helpers ----

    /** A test-only trigger: inserting a ledger line for this account sleeps 2 s first. */
    private void slowLedgerLinesFor(UUID accountId) {
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION ledger.test_slow_ledger_line() RETURNS trigger AS $$
                BEGIN
                    IF NEW.account_id = '%s' THEN
                        PERFORM pg_sleep(2);
                    END IF;
                    RETURN NEW;
                END $$ LANGUAGE plpgsql
                """.formatted(accountId));   // a UUID object, so safe to paste into SQL
        jdbc.execute("""
                CREATE TRIGGER test_slow_ledger_line BEFORE INSERT ON ledger.ledger_lines
                FOR EACH ROW EXECUTE FUNCTION ledger.test_slow_ledger_line()
                """);
    }

    private void stopSlowingLedgerLines() {
        jdbc.execute("DROP TRIGGER IF EXISTS test_slow_ledger_line ON ledger.ledger_lines");
        jdbc.execute("DROP FUNCTION IF EXISTS ledger.test_slow_ledger_line()");
    }

    /** One Transfer attempt; i is the task number (0..n-1). */
    @FunctionalInterface
    interface Attempt {
        void run(int i);
    }

    /** What happened to each attempt. */
    static final class Outcomes {
        final AtomicInteger completed = new AtomicInteger();
        final AtomicInteger insufficientFunds = new AtomicInteger();
        final ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
    }

    /**
     * Queue n attempts behind one starting gun, release them together, wait for all.
     * Without the latch, early threads could finish before late ones start, and nothing would overlap.
     */
    private Outcomes runAtOnce(int n, Attempt attempt) throws InterruptedException {
        Outcomes outcomes = new Outcomes();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(n);
        for (int i = 0; i < n; i++) {
            int task = i;
            pool.submit(() -> {
                try {
                    start.await();
                    attempt.run(task);
                    outcomes.completed.incrementAndGet();
                } catch (InsufficientFundsException e) {
                    outcomes.insufficientFunds.incrementAndGet();
                } catch (Throwable e) {
                    outcomes.unexpected.add(e);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();   // the starting gun
        assertThat(done.await(60, TimeUnit.SECONDS)).as("all attempts finished within 60 s").isTrue();
        return outcomes;
    }

    private BigDecimal balanceOf(UUID accountId) {
        return jdbc.queryForObject("SELECT balance FROM ledger.accounts WHERE id = ?", BigDecimal.class, accountId);
    }

    /** A new Idempotency Key: each call is a new Transfer, never a retry. */
    private static String freshKey() {
        return "test-" + UUID.randomUUID();
    }
}
