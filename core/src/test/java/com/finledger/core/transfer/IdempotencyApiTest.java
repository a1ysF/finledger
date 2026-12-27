package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.SystemAccount;
import com.finledger.core.ledger.LedgerInvariants;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
 * Idempotency-Key on every money endpoint (rule 4, ADR 0003), through real HTTP against
 * a real Postgres. A retry with the same key must never move money twice.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class IdempotencyApiTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcTemplate jdbc;

    /**
     * The Build 06 quiz question: Aisyah can afford two RM10 Payments but meant to pay once.
     * Locks can't tell a retry from a second Payment; only the key can.
     */
    @Test
    void aRetriedPaymentMovesMoneyOnce() throws Exception {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "50.00");
        String key = newKey();

        MvcTestResult first = pay(key, aisyah, bala, "10.00");
        MvcTestResult retry = pay(key, aisyah, bala, "10.00");

        // Soft: report every broken expectation at once, so a failure shows how much money moved.
        SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(balanceOf(aisyah)).as("Aisyah paid once").isEqualByComparingTo("40.00");
            soft.assertThat(balanceOf(bala)).as("Bala received once").isEqualByComparingTo("10.00");
            soft.assertThat(first.getResponse().getStatus()).isEqualTo(201);
            soft.assertThat(retry.getResponse().getStatus()).as("a replay answers 200, not 201").isEqualTo(200);
            soft.assertThat(idOf(retry)).as("the replay returns the original Transfer").isEqualTo(idOf(first));
        });
        LedgerInvariants.assertHold(jdbc);
    }

    /** The Build 04 before/after: under Build 04 code this retry made RM200 out of RM100. */
    @Test
    void aRetriedDepositMovesMoneyOnce() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String key = newKey();

        MvcTestResult first = deposit(key, aisyah, "100.00");
        MvcTestResult retry = deposit(key, aisyah, "100.00");

        assertThat(first).hasStatus(201);
        assertThat(retry).hasStatus(200);
        assertThat(idOf(retry)).isEqualTo(idOf(first));
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("100.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * Concept 4: the key is checked before any business rule. After the Payment, Aisyah has
     * RM0, so a retry that reached the funds check would wrongly answer INSUFFICIENT_FUNDS.
     */
    @Test
    void aRetryAfterTheMoneyIsGoneStillReplaysTheOriginal() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "10.00");
        String key = newKey();

        MvcTestResult first = pay(key, aisyah, bala, "10.00");
        MvcTestResult retry = pay(key, aisyah, bala, "10.00");

        assertThat(first).hasStatus(201);
        assertThat(retry).hasStatus(200);
        assertThat(idOf(retry)).isEqualTo(idOf(first));
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("0.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /** Same key, different body: a client bug, refused loudly instead of silently replaying RM10. */
    @Test
    void theSameKeyWithADifferentAmountIsRefused() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "100.00");
        String key = newKey();
        assertThat(pay(key, aisyah, bala, "10.00")).hasStatus(201);

        MvcTestResult reused = pay(key, aisyah, bala, "50.00");

        assertThat(reused).hasStatus(422);
        assertThat(reused).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(reused).bodyJson().extractingPath("$.reasonCode").isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(balanceOf(aisyah)).as("only the first RM10 moved").isEqualByComparingTo("90.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /** Keys are shared across all money endpoints (ADR 0003); the kind is in the fingerprint. */
    @Test
    void aKeyUsedForAPaymentCannotBeReusedForADeposit() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "100.00");
        String key = newKey();
        assertThat(pay(key, aisyah, bala, "10.00")).hasStatus(201);

        MvcTestResult reused = deposit(key, bala, "10.00");

        assertThat(reused).hasStatus(422);
        assertThat(reused).bodyJson().extractingPath("$.reasonCode").isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(balanceOf(bala)).as("no Deposit happened").isEqualByComparingTo("10.00");
        LedgerInvariants.assertHold(jdbc);
    }

    /** Rule 4: no key, no money movement. 1 to 100 characters, and not only spaces. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"missing", "empty", "only spaces", "101 characters"})
    void aPaymentWithoutAUsableKeyIsRejectedBeforeAnythingHappens(String badKey) {
        String key = switch (badKey) {
            case "missing" -> null;
            case "empty" -> "";
            case "only spaces" -> "   ";
            case "101 characters" -> "k".repeat(65) + UUID.randomUUID();   // 65 + 36
            default -> throw new IllegalArgumentException(badKey);
        };
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "100.00");

        var request = mvc.post().uri("/api/v1/transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"fromAccountId": "%s", "toAccountId": "%s", "amount": "10.00"}
                        """.formatted(aisyah, bala));
        MvcTestResult result = (key == null ? request : request.header("Idempotency-Key", key)).exchange();

        assertThat(result).hasStatus(400);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo("INVALID_IDEMPOTENCY_KEY");
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("100.00");
        assertThat(paymentsFrom(aisyah)).isZero();
        LedgerInvariants.assertHold(jdbc);
    }

    /** The boundary: exactly 100 characters is allowed. */
    @Test
    void aOneHundredCharacterKeyIsAccepted() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "100.00");

        assertThat(pay("k".repeat(64) + UUID.randomUUID(), aisyah, bala, "10.00"))   // 64 + 36
                .hasStatus(201);
    }

    /**
     * ADR 0003: a request that never reached a decision stores nothing, so the client can fix
     * the request and send it with the same key.
     */
    @ParameterizedTest(name = "after {0}")
    @ValueSource(strings = {"SYSTEM_ACCOUNT_NOT_ALLOWED", "SAME_ACCOUNT", "ACCOUNT_NOT_FOUND", "INVALID_AMOUNT"})
    void aKeyStaysFreeAfterARequestThatReachedNoDecision(String reasonCode) {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String bala = openAccount("Bala a/l Kumar");
        deposit(aisyah, "100.00");
        String key = newKey();

        MvcTestResult refused = switch (reasonCode) {
            case "SYSTEM_ACCOUNT_NOT_ALLOWED" -> pay(key, aisyah, SystemAccount.ID.toString(), "10.00");
            case "SAME_ACCOUNT" -> pay(key, aisyah, aisyah, "10.00");
            case "ACCOUNT_NOT_FOUND" -> pay(key, aisyah, "00000000-0000-0000-0000-00000000dead", "10.00");
            case "INVALID_AMOUNT" -> pay(key, aisyah, bala, "1.005");
            default -> throw new IllegalArgumentException(reasonCode);
        };
        assertThat(refused).bodyJson().extractingPath("$.reasonCode").isEqualTo(reasonCode);

        MvcTestResult fixed = pay(key, aisyah, bala, "10.00");

        assertThat(fixed).as("the same key, now with a correct request").hasStatus(201);
        assertThat(balanceOf(aisyah)).isEqualByComparingTo("90.00");
        LedgerInvariants.assertHold(jdbc);
    }

    // ---- helpers -------------------------------------------------------------

    private static String newKey() {
        return "test-" + UUID.randomUUID();
    }

    private MvcTestResult pay(String key, String fromAccountId, String toAccountId, String amount) {
        return mvc.post().uri("/api/v1/transfers")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"fromAccountId": "%s", "toAccountId": "%s", "amount": "%s"}
                        """.formatted(fromAccountId, toAccountId, amount))
                .exchange();
    }

    private MvcTestResult deposit(String key, String accountId, String amount) {
        return mvc.post().uri("/api/v1/deposits")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\": \"" + accountId + "\", \"amount\": \"" + amount + "\"}")
                .exchange();
    }

    private void deposit(String accountId, String amount) {
        assertThat(deposit(newKey(), accountId, amount)).hasStatus(201);
    }

    private String openAccount(String ownerName) {
        MvcTestResult created = mvc.post().uri("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ownerName\": \"" + ownerName + "\"}")
                .exchange();
        assertThat(created).hasStatus(201);
        return idOf(created);
    }

    private static String idOf(MvcTestResult result) {
        return JsonPath.read(new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), "$.id");
    }

    private Integer paymentsFrom(String accountId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger.transfers WHERE kind = 'PAYMENT' AND from_account_id = ?::uuid",
                Integer.class, accountId);
    }

    private BigDecimal balanceOf(String accountId) {
        return jdbc.queryForObject("SELECT balance FROM ledger.accounts WHERE id = ?::uuid",
                BigDecimal.class, accountId);
    }
}
