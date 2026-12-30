package com.finledger.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.finledger.core.account.SystemAccount;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * V7 adds ledger_lines.seq to a table that may already hold lines (your local database does).
 * Its own throwaway Postgres, no Spring: migrate to V6, write lines the old way, then run V7
 * and check the existing lines were numbered in time order, not in the order they sit on disk.
 */
@Testcontainers
class LedgerLineSeqMigrationTest {

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"));

    static final Instant T0 = Instant.parse("2026-12-01T02:00:00Z");

    JdbcTemplate jdbc;
    UUID aisyah;

    @BeforeEach
    void databaseAtV6WithLinesWrittenOutOfTimeOrder() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP SCHEMA IF EXISTS ledger CASCADE");   // each test starts from an empty database
        flyway(dataSource, "6").migrate();

        aisyah = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ledger.accounts (id, owner_name, type, currency, balance, status, created_at)
                VALUES (?, 'Aisyah binti Ahmad', 'CUSTOMER', 'MYR', 60.00, 'ACTIVE', ?)""",
                aisyah, Timestamp.from(T0));

        // Three Deposits at 10:00, 10:01, 10:02 (Malaysian time), written to disk as 10:02, 10:00, 10:01.
        deposit(2, "30.00", "60.00");
        deposit(0, "10.00", "10.00");
        deposit(1, "20.00", "30.00");
    }

    @Test
    void existingLinesAreNumberedInTimeOrder() {
        flyway(jdbc.getDataSource(), "7").migrate();

        List<BigDecimal> balancesInSeqOrder = jdbc.queryForList(
                "SELECT balance_after FROM ledger.ledger_lines WHERE account_id = ? ORDER BY seq",
                BigDecimal.class, aisyah);
        assertThat(balancesInSeqOrder)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("10.00"), new BigDecimal("30.00"), new BigDecimal("60.00"));
    }

    @Test
    void aNewLineIsNumberedAfterEveryExistingLine() {
        flyway(jdbc.getDataSource(), "7").migrate();

        Long highestBefore = jdbc.queryForObject("SELECT max(seq) FROM ledger.ledger_lines", Long.class);

        deposit(3, "5.00", "65.00");   // written after V7, without a seq: Postgres numbers it

        Long newest = jdbc.queryForObject(
                "SELECT seq FROM ledger.ledger_lines WHERE account_id = ? AND balance_after = 65.00", Long.class, aisyah);
        assertThat(newest).isGreaterThan(highestBefore);
    }

    @Test
    void nobodyCanChooseTheirOwnSeq() {
        flyway(jdbc.getDataSource(), "7").migrate();

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO ledger.ledger_lines (id, transfer_id, account_id, amount, balance_after, created_at, seq)
                SELECT ?, transfer_id, account_id, amount, balance_after, created_at, 1 FROM ledger.ledger_lines LIMIT 1""",
                UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class);
    }

    // --- helpers ---

    private static Flyway flyway(javax.sql.DataSource dataSource, String target) {
        return Flyway.configure()
                .dataSource(dataSource)
                .schemas("ledger")
                .defaultSchema("ledger")
                .target(target)
                .load();
    }

    /** A Completed Deposit the way TransferService writes it: one Transfer, two Ledger Lines summing to zero. */
    private void deposit(int minutesAfterT0, String amount, String aisyahBalanceAfter) {
        Timestamp at = Timestamp.from(T0.plusSeconds(60L * minutesAfterT0));
        UUID transfer = UUID.randomUUID();
        BigDecimal money = new BigDecimal(amount);
        jdbc.update("""
                INSERT INTO ledger.transfers (id, kind, from_account_id, to_account_id, amount, status, created_at,
                                              client_id, idempotency_key, request_hash)
                VALUES (?, 'DEPOSIT', ?, ?, ?, 'COMPLETED', ?, 'test', ?, 'test')""",
                transfer, SystemAccount.ID, aisyah, money, at, transfer.toString());
        jdbc.update("""
                INSERT INTO ledger.ledger_lines (id, transfer_id, account_id, amount, balance_after, created_at)
                VALUES (?, ?, ?, ?, ?, ?)""",
                UUID.randomUUID(), transfer, SystemAccount.ID, money.negate(), money.negate(), at);
        jdbc.update("""
                INSERT INTO ledger.ledger_lines (id, transfer_id, account_id, amount, balance_after, created_at)
                VALUES (?, ?, ?, ?, ?, ?)""",
                UUID.randomUUID(), transfer, aisyah, money, new BigDecimal(aisyahBalanceAfter), at);
    }
}
