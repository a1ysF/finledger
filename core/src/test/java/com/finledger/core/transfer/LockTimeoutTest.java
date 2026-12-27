package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.AccountService;
import com.finledger.core.ledger.LedgerInvariants;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * A Transfer must not wait forever for a lock. If another transaction holds an
 * Account's row for more than 5 s, the Transfer rolls back and answers
 * 503 TRY_AGAIN (PRD, life of one transfer, step 5): nothing happened, retry later.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class LockTimeoutTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AccountService accounts;

    @Autowired
    IdempotentTransfers transfers;

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)   // a hang fails the test instead of blocking the build
    void paymentGivesUpWithTryAgainWhenTheSenderStaysLocked() throws Exception {
        UUID aisyah = accounts.openCustomerAccount("Aisyah binti Ahmad").getId();
        UUID bala = accounts.openCustomerAccount("Bala a/l Kumar").getId();
        transfers.deposit(freshKey(), aisyah, new BigDecimal("100.00"));

        // Someone else (a stuck transaction) locks Aisyah's row and doesn't commit.
        try (Connection stuck = dataSource.getConnection()) {
            stuck.setAutoCommit(false);   // BEGIN
            try (PreparedStatement lock = stuck.prepareStatement(
                    "SELECT id FROM ledger.accounts WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, aisyah);
                lock.executeQuery();
            }

            long startedAt = System.nanoTime();
            MvcTestResult result = mvc.post().uri("/api/v1/transfers")
                    .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"fromAccountId": "%s", "toAccountId": "%s", "amount": "10.00"}
                            """.formatted(aisyah, bala))
                    .exchange();
            Duration waited = Duration.ofNanos(System.nanoTime() - startedAt);

            assertThat(result).hasStatus(503);
            assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("TRY_AGAIN");
            assertThat(waited)
                    .as("it really waited for the lock, then gave up at about 5 s")
                    .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(10));

            stuck.rollback();   // the stuck transaction ends; its lock is released
        }

        // The timed-out Payment rolled back completely: no money moved, no transfer row.
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("100.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger.transfers WHERE kind = 'PAYMENT' AND from_account_id = ?",
                Integer.class, aisyah)).isZero();
        LedgerInvariants.assertHold(jdbc);
    }

    private BigDecimal balanceOf(UUID accountId) {
        return jdbc.queryForObject("SELECT balance FROM ledger.accounts WHERE id = ?", BigDecimal.class, accountId);
    }

    /** A new Idempotency Key: each call is a new Transfer, never a retry. */
    private static String freshKey() {
        return "test-" + UUID.randomUUID();
    }
}
