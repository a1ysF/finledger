package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.AccountService;
import com.finledger.core.account.SystemAccount;
import com.finledger.core.ledger.LedgerInvariants;
import java.math.BigDecimal;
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
 * (an in-memory database locks differently). Threads call TransferService directly:
 * it's the public money interface, and HTTP status codes are covered by the API tests.
 *
 * The expected outcome never depends on which thread wins, so these tests are not
 * flaky: with correct locking the counts are the same on every run.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ConcurrencyTest {

    @Autowired
    TransferService transfers;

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
        transfers.deposit(aisyah, new BigDecimal("500.00"));

        Outcomes outcomes = runAtOnce(100, i -> transfers.pay(aisyah, bala, new BigDecimal("10.00")));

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
        transfers.deposit(a, new BigDecimal("1000.00"));
        transfers.deposit(b, new BigDecimal("1000.00"));

        Outcomes outcomes = runAtOnce(100, i -> {
            if (i % 2 == 0) {
                transfers.pay(a, b, new BigDecimal("10.00"));
            } else {
                transfers.pay(b, a, new BigDecimal("10.00"));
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
        transfers.deposit(aisyah, new BigDecimal("500.00"));
        BigDecimal systemBefore = balanceOf(SystemAccount.ID);

        // 50 Withdrawals of RM10 can take at most RM500, so none can be refused, whatever the order.
        Outcomes outcomes = runAtOnce(100, i -> {
            if (i % 2 == 0) {
                transfers.deposit(aisyah, new BigDecimal("10.00"));
            } else {
                transfers.withdraw(aisyah, new BigDecimal("10.00"));
            }
        });

        assertThat(outcomes.unexpected).as("no lost updates, deadlocks or other errors").isEmpty();
        assertThat(outcomes.completed).hasValue(100);
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("500.00");
        assertThat(balanceOf(SystemAccount.ID)).isEqualByComparingTo(systemBefore);
        LedgerInvariants.assertHold(jdbc);
    }

    // ---- helpers ----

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
}
