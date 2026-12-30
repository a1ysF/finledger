package com.finledger.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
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
 * GET /api/v1/accounts/{id}/statement: an Account's Ledger Lines, newest first, each with the
 * balance right after it (balance_after, written when the money moved), one page at a time.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class StatementApiTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void theStatementListsLinesNewestFirstWithTheBalanceAfterEach() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String ben = openAccount("Ben Tan");
        String depositId = post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"100.00\"}".formatted(aisyah));
        String withdrawalId = post("/api/v1/withdrawals", "{\"accountId\": \"%s\", \"amount\": \"30.00\"}".formatted(aisyah));
        String paymentId = post("/api/v1/transfers",
                "{\"fromAccountId\": \"%s\", \"toAccountId\": \"%s\", \"amount\": \"20.00\"}".formatted(aisyah, ben));

        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/{id}/statement", aisyah).exchange();

        assertThat(statement).hasStatusOk();
        assertThat(text(statement, "$.accountId")).isEqualTo(aisyah);
        assertThat(list(statement, "$.lines[*].transferId")).containsExactly(paymentId, withdrawalId, depositId);
        assertThat(list(statement, "$.lines[*].amount")).containsExactly("-20.00", "-30.00", "100.00");
        assertThat(list(statement, "$.lines[*].balanceAfter")).containsExactly("50.00", "70.00", "100.00");
        assertThat(text(statement, "$.lines[0].createdAt")).isNotBlank();
        assertThat(number(statement, "$.totalLines")).isEqualTo(3);
        LedgerInvariants.assertHold(jdbc);
    }

    /**
     * The order must make the running balance add up: each line's balanceAfter is the older
     * line's balanceAfter plus this line's amount. Many lines, so ties in time would show.
     */
    @Test
    void eachBalanceAfterIsTheOlderOnePlusThisAmount() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        for (int i = 1; i <= 15; i++) {
            post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"%d.00\"}".formatted(aisyah, i));
            post("/api/v1/withdrawals", "{\"accountId\": \"%s\", \"amount\": \"1.00\"}".formatted(aisyah));
        }

        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/{id}/statement?size=100", aisyah).exchange();

        List<String> amounts = list(statement, "$.lines[*].amount");
        List<String> balances = list(statement, "$.lines[*].balanceAfter");
        assertThat(amounts).hasSize(30);
        assertThat(balances.getFirst()).as("newest line = current balance").isEqualTo("105.00");
        assertThat(balances.getLast()).as("oldest line = the first Deposit").isEqualTo("1.00");
        for (int i = 0; i < balances.size() - 1; i++) {
            BigDecimal older = new BigDecimal(balances.get(i + 1));
            assertThat(new BigDecimal(balances.get(i)))
                    .as("line %d: %s + %s", i, older, amounts.get(i))
                    .isEqualByComparingTo(older.add(new BigDecimal(amounts.get(i))));
        }
    }

    @Test
    void pagesSplitTheLinesNewestFirst() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"10.00\"}".formatted(aisyah));
        post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"20.00\"}".formatted(aisyah));
        post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"30.00\"}".formatted(aisyah));

        MvcTestResult first = mvc.get().uri("/api/v1/accounts/{id}/statement?page=0&size=2", aisyah).exchange();
        MvcTestResult second = mvc.get().uri("/api/v1/accounts/{id}/statement?page=1&size=2", aisyah).exchange();
        MvcTestResult beyond = mvc.get().uri("/api/v1/accounts/{id}/statement?page=2&size=2", aisyah).exchange();

        assertThat(list(first, "$.lines[*].amount")).containsExactly("30.00", "20.00");
        assertThat(list(second, "$.lines[*].amount")).containsExactly("10.00");
        assertThat(list(beyond, "$.lines")).isEmpty();
        assertThat(number(second, "$.page")).isEqualTo(1);
        assertThat(number(second, "$.size")).isEqualTo(2);
        assertThat(number(second, "$.totalLines")).isEqualTo(3);
        assertThat(number(second, "$.totalPages")).isEqualTo(2);
    }

    @Test
    void withoutParametersTheFirstTwentyLinesAreShown() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"10.00\"}".formatted(aisyah));

        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/{id}/statement", aisyah).exchange();

        assertThat(number(statement, "$.page")).isEqualTo(0);
        assertThat(number(statement, "$.size")).isEqualTo(20);
    }

    @Test
    void onlyThisAccountsLinesAreShown() {
        String aisyah = openAccount("Aisyah binti Ahmad");
        String ben = openAccount("Ben Tan");
        post("/api/v1/deposits", "{\"accountId\": \"%s\", \"amount\": \"100.00\"}".formatted(aisyah));
        post("/api/v1/transfers",
                "{\"fromAccountId\": \"%s\", \"toAccountId\": \"%s\", \"amount\": \"20.00\"}".formatted(aisyah, ben));

        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/{id}/statement", ben).exchange();

        assertThat(list(statement, "$.lines[*].amount")).containsExactly("20.00");
        assertThat(list(statement, "$.lines[*].balanceAfter")).containsExactly("20.00");
    }

    @Test
    void aNewAccountHasAnEmptyStatement() {
        String aisyah = openAccount("Aisyah binti Ahmad");

        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/{id}/statement", aisyah).exchange();

        assertThat(statement).hasStatusOk();
        assertThat(list(statement, "$.lines")).isEmpty();
        assertThat(number(statement, "$.totalLines")).isEqualTo(0);
        assertThat(number(statement, "$.totalPages")).isEqualTo(0);
    }

    @Test
    void anUnknownAccountHasNoStatement() {
        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/{id}/statement", UUID.randomUUID()).exchange();

        assertThat(statement).hasStatus(404);
        assertThat(statement).bodyJson().extractingPath("$.reasonCode").isEqualTo("ACCOUNT_NOT_FOUND");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "size=-5"})
    void aPageOutsideTheLimitsIsRefused(String query) {
        String aisyah = openAccount("Aisyah binti Ahmad");

        MvcTestResult statement = mvc.get().uri("/api/v1/accounts/" + aisyah + "/statement?" + query).exchange();

        assertThat(statement).hasStatus(400);
        assertThat(statement).bodyJson().extractingPath("$.reasonCode").isEqualTo("INVALID_PAGE");
    }

    // --- helpers ---

    private String openAccount(String ownerName) {
        MvcTestResult created = mvc.post().uri("/api/v1/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ownerName\": \"" + ownerName + "\"}")
                .exchange();
        assertThat(created).hasStatus(201);
        return text(created, "$.id");
    }

    /** A money request with a fresh key; returns the new Transfer's ID. */
    private String post(String path, String json) {
        MvcTestResult result = mvc.post().uri(path)
                .header("Idempotency-Key", "test-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
        assertThat(result).hasStatus(201);
        return text(result, "$.id");
    }

    private static String text(MvcTestResult result, String path) {
        return JsonPath.read(body(result), path);
    }

    private static Integer number(MvcTestResult result, String path) {
        return JsonPath.read(body(result), path);
    }

    private static List<String> list(MvcTestResult result, String path) {
        return JsonPath.read(body(result), path);
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
