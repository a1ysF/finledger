package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.SystemAccount;
import com.finledger.core.ledger.LedgerInvariants;
import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * Payments (Customer Account → Customer Account) through POST /api/v1/transfers,
 * against a real Postgres. Ledger lines have no API until Build 08, so they're read
 * with SQL, and every test ends by checking the ledger invariants.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentApiTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcTemplate jdbc;

    /** Build 05 done-when: one transfer row and two ledger lines. */
    @Test
    void aisyahPaysBalaFortyRinggit() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "100.00");

        MvcTestResult result = pay(aisyah, bala, "40.00");

        assertThat(result).hasStatus(201);
        assertThat(result).bodyJson().extractingPath("$.kind").isEqualTo("PAYMENT");
        assertThat(result).bodyJson().extractingPath("$.fromAccountId").isEqualTo(aisyah);
        assertThat(result).bodyJson().extractingPath("$.toAccountId").isEqualTo(bala);
        assertThat(result).bodyJson().extractingPath("$.amount").isEqualTo("40.00");
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("COMPLETED");

        assertThat(balanceOf(aisyah)).isEqualByComparingTo("60.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("40.00");

        String transferId = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(linesOf(transferId))
                .as("exactly two ledger lines: Aisyah −40, Bala +40")
                .hasSize(2)
                .anySatisfy(line -> {
                    assertThat(line.get("account")).isEqualTo(aisyah);
                    assertThat((BigDecimal) line.get("amount")).isEqualByComparingTo("-40.00");
                })
                .anySatisfy(line -> {
                    assertThat(line.get("account")).isEqualTo(bala);
                    assertThat((BigDecimal) line.get("amount")).isEqualByComparingTo("40.00");
                });
        LedgerInvariants.assertHold(jdbc);
    }

    /** One sen too many: a clean 422 before anything is written, not the database CHECK. */
    @Test
    void paymentBeyondTheBalanceIsRejectedAndMovesNoMoney() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "10.00");

        MvcTestResult result = pay(aisyah, bala, "10.01");

        assertThat(result).hasStatus(422);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("10.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("0.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /** Exactly the whole balance is allowed: "less than", not "less than or equal". */
    @Test
    void payingTheWholeBalanceLeavesExactlyZero() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "10.00");

        assertThat(pay(aisyah, bala, "10.00")).hasStatus(201);

        assertThat(balanceOf(aisyah)).isEqualByComparingTo("0.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("10.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * Paying yourself makes no sense, whatever the amount. The amount is far beyond her
     * balance on purpose: SAME_ACCOUNT is checked first, so the client sees the real mistake.
     */
    @Test
    void anAccountCannotPayItself() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        deposit(aisyah, "10.00");

        MvcTestResult result = pay(aisyah, aisyah, "1000000.00");

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("SAME_ACCOUNT");
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("10.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * A Payment is customer to customer. SYSTEM → Bala would really be a Deposit and
     * Aisyah → SYSTEM a Withdrawal, recorded under the wrong kind.
     */
    @ParameterizedTest(name = "System Account as the {0} side")
    @ValueSource(strings = {"from", "to"})
    void theSystemAccountCannotTakePartInAPayment(String side) throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        deposit(aisyah, "10.00");
        BigDecimal systemBefore = balanceOf(SystemAccount.ID.toString());
        String system = SystemAccount.ID.toString();

        MvcTestResult result = side.equals("from")
                ? pay(system, aisyah, "5.00")
                : pay(aisyah, system, "5.00");

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("SYSTEM_ACCOUNT_NOT_ALLOWED");
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("10.00");
        assertThat(balanceOf(system)).isEqualByComparingTo(systemBefore);
        LedgerInvariants.assertHold(jdbc);
    }

    @ParameterizedTest(name = "unknown {0} account")
    @ValueSource(strings = {"from", "to"})
    void unknownAccountIsNotFound(String side) throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        deposit(aisyah, "10.00");
        String unknown = "00000000-0000-0000-0000-00000000dead";

        MvcTestResult result = side.equals("from")
                ? pay(unknown, aisyah, "5.00")
                : pay(aisyah, unknown, "5.00");

        assertThat(result).hasStatus(404);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("ACCOUNT_NOT_FOUND");
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("10.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * MoneyTest covers every amount rule; these few cases only prove Money is wired into
     * /transfers. null and missing fields are caught by @NotNull → VALIDATION_FAILED (Build 08).
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(nullValues = "NULL", delimiter = '|', value = {
            "zero                    | \"amount\": \"0.00\"   | INVALID_AMOUNT",
            "half a sen (3 decimals) | \"amount\": \"1.005\"  | INVALID_AMOUNT",
            "scientific notation     | \"amount\": \"1E+3\"   | INVALID_AMOUNT",
            "not a number            | \"amount\": \"abc\"    | INVALID_AMOUNT",
            "null amount             | \"amount\": null       | VALIDATION_FAILED",
            "missing amount          | \"note\": \"none\"     | VALIDATION_FAILED",
    })
    void invalidAmountIsRejectedWithBadRequest(String description, String amountJson, String reasonCode)
            throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "2000.00");   // enough that "1E+3" (1000) would otherwise succeed

        MvcTestResult result = mvc.post().uri("/api/v1/transfers")
                .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"fromAccountId": "%s", "toAccountId": "%s", %s}
                        """.formatted(aisyah, bala, amountJson))
                .exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        // Every 400 has a reasonCode since Build 08, including @NotNull failures (VALIDATION_FAILED).
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo(reasonCode);
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("2000.00");
        assertThat(balanceOf(bala)).isEqualByComparingTo("0.00");
        LedgerInvariants.assertHold(jdbc);
    }

    @ParameterizedTest(name = "missing {0}")
    @ValueSource(strings = {"fromAccountId", "toAccountId"})
    void missingAccountIdIsRejectedWithBadRequest(String missingField) throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String json = missingField.equals("fromAccountId")
                ? "{\"toAccountId\": \"" + aisyah + "\", \"amount\": \"5.00\"}"
                : "{\"fromAccountId\": \"" + aisyah + "\", \"amount\": \"5.00\"}";

        MvcTestResult result = mvc.post().uri("/api/v1/transfers")
                .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * PRD acceptance test 4 (rounding). In a double, 0.1 + 0.2 + 0.3 is 0.6000000000000001.
     * End to end (JSON → Money → Hibernate → NUMERIC → JSON) it must be exactly 0.60,
     * and a 3-decimal amount must be refused, not rounded.
     */
    @Test
    void tenPlusTwentyPlusThirtySenIsExactlySixtySen() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "1.00");

        assertThat(pay(aisyah, bala, "0.10")).hasStatus(201);
        assertThat(pay(aisyah, bala, "0.20")).hasStatus(201);
        assertThat(pay(aisyah, bala, "0.30")).hasStatus(201);

        assertThat(balanceOf(bala)).isEqualByComparingTo("0.60");
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("0.40");

        MvcTestResult threeDecimals = pay(aisyah, bala, "0.105");
        assertThat(threeDecimals).hasStatus(400);
        assertThat(threeDecimals).bodyJson().extractingPath("$.reasonCode").isEqualTo("INVALID_AMOUNT");
        assertThat(balanceOf(bala)).as("nothing moved for the refused amount").isEqualByComparingTo("0.60");
        LedgerInvariants.assertHold(jdbc);
    }

    // ---- helpers -------------------------------------------------------------

    private MvcTestResult pay(String fromAccountId, String toAccountId, String amount) {
        return mvc.post().uri("/api/v1/transfers")
                .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"fromAccountId": "%s", "toAccountId": "%s", "amount": "%s"}
                        """.formatted(fromAccountId, toAccountId, amount))
                .exchange();
    }

    private void deposit(String accountId, String amount) {
        MvcTestResult deposited = mvc.post().uri("/api/v1/deposits")
                .header("Idempotency-Key", "test-" + UUID.randomUUID())   // a fresh key: each call is a new Transfer
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\": \"" + accountId + "\", \"amount\": \"" + amount + "\"}")
                .exchange();
        assertThat(deposited).hasStatus(201);
    }

    private String openAccount(String ownerName) throws UnsupportedEncodingException {
        MvcTestResult created = mvc.post().uri("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ownerName\": \"" + ownerName + "\"}")
                .exchange();
        assertThat(created).hasStatus(201);
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    /** Balance as the API shows it ("100.00"), turned into a BigDecimal from its String (rule 1). */
    private BigDecimal balanceOf(String accountId) throws UnsupportedEncodingException {
        MvcTestResult fetched = mvc.get().uri("/api/v1/accounts/{id}", accountId).exchange();
        assertThat(fetched).hasStatusOk();
        String balance = JsonPath.read(fetched.getResponse().getContentAsString(), "$.balance");
        return new BigDecimal(balance);
    }

    private List<Map<String, Object>> linesOf(String transferId) {
        return jdbc.queryForList("""
                SELECT account_id::text AS account, amount
                FROM ledger.ledger_lines
                WHERE transfer_id = ?::uuid
                """, transferId);
    }
}
