package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.SystemAccount;
import com.finledger.core.ledger.LedgerInvariants;
import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Deposits and Withdrawals through the public HTTP API, against a real Postgres.
 * Ledger lines have no API yet (statements arrive in Build 08), so they are read
 * with SQL, and every test ends by checking the ledger invariants.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DepositWithdrawalApiTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void depositMovesMoneyFromTheSystemAccountIntoTheCustomerAccount() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        BigDecimal systemBefore = balanceOf(SystemAccount.ID.toString());

        MvcTestResult deposit = post("/api/v1/deposits", aisyah, "100.00");

        assertThat(deposit).hasStatus(201);
        assertThat(deposit).bodyJson().extractingPath("$.kind").isEqualTo("DEPOSIT");
        assertThat(deposit).bodyJson().extractingPath("$.status").isEqualTo("COMPLETED");
        assertThat(deposit).bodyJson().extractingPath("$.amount").isEqualTo("100.00");
        assertThat(deposit).bodyJson().extractingPath("$.fromAccountId").isEqualTo(SystemAccount.ID.toString());
        assertThat(deposit).bodyJson().extractingPath("$.toAccountId").isEqualTo(aisyah);

        assertThat(balanceOf(aisyah)).isEqualByComparingTo("100.00");
        assertThat(balanceOf(SystemAccount.ID.toString()))
                .isEqualByComparingTo(systemBefore.subtract(new BigDecimal("100.00")));

        // Double-entry: exactly two lines, equal and opposite.
        String transferId = JsonPath.read(deposit.getResponse().getContentAsString(), "$.id");
        assertThat(linesOf(transferId)).containsExactlyInAnyOrder(
                Map.of("account", SystemAccount.ID.toString(), "amount", new BigDecimal("-100.0000")),
                Map.of("account", aisyah, "amount", new BigDecimal("100.0000")));

        LedgerInvariants.assertHold(jdbc);
    }

    /** Build 04's done-when scenario. */
    @Test
    void depositHundredThenWithdrawThirtyLeavesSeventy() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        BigDecimal systemBefore = balanceOf(SystemAccount.ID.toString());

        MvcTestResult deposit = post("/api/v1/deposits", aisyah, "100.00");
        MvcTestResult withdrawal = post("/api/v1/withdrawals", aisyah, "30.00");

        assertThat(deposit).hasStatus(201);
        assertThat(withdrawal).hasStatus(201);
        assertThat(withdrawal).bodyJson().extractingPath("$.kind").isEqualTo("WITHDRAWAL");
        assertThat(withdrawal).bodyJson().extractingPath("$.status").isEqualTo("COMPLETED");
        assertThat(withdrawal).bodyJson().extractingPath("$.amount").isEqualTo("30.00");
        assertThat(withdrawal).bodyJson().extractingPath("$.fromAccountId").isEqualTo(aisyah);
        assertThat(withdrawal).bodyJson().extractingPath("$.toAccountId").isEqualTo(SystemAccount.ID.toString());

        assertThat(balanceOf(aisyah)).isEqualByComparingTo("70.00");
        assertThat(balanceOf(SystemAccount.ID.toString()))
                .isEqualByComparingTo(systemBefore.subtract(new BigDecimal("70.00")));

        // Two Transfers × two lines = four lines touching Aisyah's money.
        String withdrawalId = JsonPath.read(withdrawal.getResponse().getContentAsString(), "$.id");
        assertThat(linesOf(withdrawalId)).containsExactlyInAnyOrder(
                Map.of("account", aisyah, "amount", new BigDecimal("-30.0000")),
                Map.of("account", SystemAccount.ID.toString(), "amount", new BigDecimal("30.0000")));
        String depositId = JsonPath.read(deposit.getResponse().getContentAsString(), "$.id");
        assertThat(linesOf(depositId)).hasSize(2);

        LedgerInvariants.assertHold(jdbc);
    }

    @Test
    void withdrawalBeyondTheBalanceIsRejectedAndMovesNoMoney() throws Exception {
        String wei = openAccount("Tan Wei Ling");
        post("/api/v1/deposits", wei, "50.00");

        MvcTestResult withdrawal = post("/api/v1/withdrawals", wei, "80.00");

        assertThat(withdrawal).hasStatus(422);
        assertThat(withdrawal).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(withdrawal).bodyJson().extractingPath("$.reasonCode").isEqualTo("INSUFFICIENT_FUNDS");

        assertThat(balanceOf(wei)).isEqualByComparingTo("50.00");
        assertThat(transferCountFor(wei)).as("only the deposit; a rejection is not stored until Build 09")
                .isEqualTo(1);
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * All or nothing (atomicity). Postgres is made to refuse the customer's ledger line,
     * AFTER the transfer row and the System Account's line were already inserted.
     * The whole deposit must disappear: no transfer, no lines, no balance change.
     */
    @Test
    void aFailureHalfwayThroughADepositLeavesNoTrace() throws Exception {
        String farid = openAccount("Farid Ismail");
        BigDecimal systemBefore = balanceOf(SystemAccount.ID.toString());

        failLedgerLinesFor(farid);
        MvcTestResult deposit;
        try {
            deposit = post("/api/v1/deposits", farid, "100.00");
        } finally {
            stopFailingLedgerLines();
        }

        assertThat(deposit).as("the database error reaches the caller").hasFailed();
        assertThat(balanceOf(farid)).isEqualByComparingTo("0.00");
        assertThat(balanceOf(SystemAccount.ID.toString())).isEqualByComparingTo(systemBefore);
        assertThat(transferCountFor(farid)).as("the transfer row was rolled back").isZero();
        LedgerInvariants.assertHold(jdbc);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/v1/deposits", "/api/v1/withdrawals"})
    void unknownAccountIsNotFound(String path) {
        MvcTestResult result = post(path, "00000000-0000-0000-0000-00000000dead", "10.00");

        assertThat(result).hasStatus(404);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("ACCOUNT_NOT_FOUND");
    }

    /** SYSTEM → SYSTEM would be a Transfer from an Account to itself. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/v1/deposits", "/api/v1/withdrawals"})
    void theSystemAccountCannotBeTheCustomerSide(String path) {
        MvcTestResult result = post(path, SystemAccount.ID.toString(), "10.00");

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("SAME_ACCOUNT");
        LedgerInvariants.assertHold(jdbc);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("invalidAmounts")
    void invalidAmountIsRejectedWithBadRequest(
            String path, String description, String amountJson, String expectedReasonCode) throws Exception {
        String account = openAccount("Siti Rahmah");
        post("/api/v1/deposits", account, "100.00");   // so a withdrawal would otherwise succeed

        MvcTestResult result = mvc.post().uri(path)
                .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\": \"" + account + "\"" + amountJson + "}")
                .exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        // Every 400 has a reasonCode since Build 08, including @NotNull failures (VALIDATION_FAILED).
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo(expectedReasonCode);
        assertThat(balanceOf(account)).isEqualByComparingTo("100.00");
        LedgerInvariants.assertHold(jdbc);
    }

    static Stream<Arguments> invalidAmounts() {
        List<Arguments> cases = new ArrayList<>();
        for (String path : List.of("/api/v1/deposits", "/api/v1/withdrawals")) {
            String invalid = "INVALID_AMOUNT";
            cases.add(Arguments.of(path, "zero", ", \"amount\": \"0\"", invalid));
            cases.add(Arguments.of(path, "zero with decimals", ", \"amount\": \"0.00\"", invalid));
            cases.add(Arguments.of(path, "negative", ", \"amount\": \"-5.00\"", invalid));
            cases.add(Arguments.of(path, "half a sen (3 decimals)", ", \"amount\": \"1.005\"", invalid));
            cases.add(Arguments.of(path, "not a number", ", \"amount\": \"abc\"", invalid));
            cases.add(Arguments.of(path, "scientific notation", ", \"amount\": \"1E+3\"", invalid));
            cases.add(Arguments.of(path, "plus sign", ", \"amount\": \"+5\"", invalid));
            cases.add(Arguments.of(path, "null", ", \"amount\": null", "VALIDATION_FAILED"));
            cases.add(Arguments.of(path, "missing", "", "VALIDATION_FAILED"));
        }
        return cases.stream();
    }

    // ---- helpers -------------------------------------------------------------

    /**
     * A real database failure, not a mock: a temporary trigger that makes Postgres
     * raise an error when a ledger line for this one account is inserted.
     * Other accounts (and so other tests) are unaffected.
     */
    private void failLedgerLinesFor(String accountId) {
        UUID.fromString(accountId);   // it's pasted into SQL below, so make sure it's a UUID
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION ledger.test_fail_ledger_line() RETURNS trigger AS $$
                BEGIN
                    IF NEW.account_id = '%s' THEN
                        RAISE EXCEPTION 'simulated failure while writing a ledger line';
                    END IF;
                    RETURN NEW;
                END $$ LANGUAGE plpgsql
                """.formatted(accountId));
        jdbc.execute("""
                CREATE TRIGGER test_fail_ledger_line BEFORE INSERT ON ledger.ledger_lines
                FOR EACH ROW EXECUTE FUNCTION ledger.test_fail_ledger_line()
                """);
    }

    private void stopFailingLedgerLines() {
        jdbc.execute("DROP TRIGGER IF EXISTS test_fail_ledger_line ON ledger.ledger_lines");
        jdbc.execute("DROP FUNCTION IF EXISTS ledger.test_fail_ledger_line()");
    }

    private String openAccount(String ownerName) throws UnsupportedEncodingException {
        MvcTestResult created = mvc.post().uri("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ownerName\": \"" + ownerName + "\"}")
                .exchange();
        assertThat(created).hasStatus(201);
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    private MvcTestResult post(String path, String accountId, String amount) {
        return mvc.post().uri(path)
                .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\": \"" + accountId + "\", \"amount\": \"" + amount + "\"}")
                .exchange();
    }

    /** Balance as the API shows it ("100.00"), turned into a BigDecimal from its String (rule 1). */
    private BigDecimal balanceOf(String accountId) throws UnsupportedEncodingException {
        MvcTestResult fetched = mvc.get().uri("/api/v1/accounts/{id}", accountId).exchange();
        assertThat(fetched).hasStatusOk();
        String balance = JsonPath.read(fetched.getResponse().getContentAsString(), "$.balance");
        return new BigDecimal(balance);
    }

    private Integer transferCountFor(String accountId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger.transfers
                WHERE from_account_id = ?::uuid OR to_account_id = ?::uuid
                """, Integer.class, accountId, accountId);
    }

    private List<Map<String, Object>> linesOf(String transferId) {
        return jdbc.queryForList("""
                SELECT account_id::text AS account, amount
                FROM ledger.ledger_lines
                WHERE transfer_id = ?::uuid
                """, transferId);
    }
}
