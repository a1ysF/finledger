package com.finledger.core.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import com.finledger.core.account.SystemAccount;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Every error the app can produce has the same shape: RFC 7807 Problem Details plus a stable
 * reasonCode (Build 08). One row per error. TRY_AGAIN is covered in LockTimeoutTest, which
 * needs a stuck transaction to provoke it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, ErrorFormatApiTest.BoomController.class})
class ErrorFormatApiTest {

    /** Something only the server knows. It must never reach a client. */
    static final String INTERNAL_SECRET = "relation ledger.secret_table violates constraint xyz";

    @Autowired
    MockMvcTester mvc;

    /** One way to provoke an error, given a running app. */
    interface Provoke {
        MvcTestResult send(ErrorFormatApiTest api);
    }

    static Stream<Arguments> everyError() {
        return Stream.of(
                // --- the request itself is wrong (400) ---
                row("blank owner name", 400, "VALIDATION_FAILED",
                        api -> api.postJson("/api/v1/accounts", "{\"ownerName\": \"\"}")),
                row("missing amount", 400, "VALIDATION_FAILED",
                        api -> api.postJson("/api/v1/deposits", "{\"accountId\": \"" + api.openAccount() + "\"}")),
                row("body is not valid JSON", 400, "MALFORMED_REQUEST",
                        api -> api.postJson("/api/v1/accounts", "{oops")),
                row("ID in the path is not a UUID", 400, "MALFORMED_REQUEST",
                        api -> api.mvc.get().uri("/api/v1/accounts/abc").exchange()),
                row("amount with 3 decimals", 400, "INVALID_AMOUNT",
                        api -> api.deposit(api.openAccount(), "10.001", key())),
                row("no Idempotency-Key", 400, "INVALID_IDEMPOTENCY_KEY",
                        api -> api.deposit(api.openAccount(), "10.00", null)),
                row("Payment to the same Account", 400, "SAME_ACCOUNT",
                        api -> { String a = api.openAccount(); return api.pay(a, a, "10.00"); }),
                row("Payment to the System Account", 400, "SYSTEM_ACCOUNT_NOT_ALLOWED",
                        api -> api.pay(api.openAccount(), SystemAccount.ID.toString(), "10.00")),
                row("statement page size too big", 400, "INVALID_PAGE",
                        api -> api.mvc.get().uri("/api/v1/accounts/" + api.openAccount() + "/statement?size=101").exchange()),
                // --- not found (404) ---
                row("unknown Account on GET", 404, "ACCOUNT_NOT_FOUND",
                        api -> api.mvc.get().uri("/api/v1/accounts/" + UUID.randomUUID()).exchange()),
                row("unknown Account on a Deposit", 404, "ACCOUNT_NOT_FOUND",
                        api -> api.deposit(UUID.randomUUID().toString(), "10.00", key())),
                row("no such URL", 404, "NOT_FOUND",
                        api -> api.mvc.get().uri("/api/v1/nope").exchange()),
                // --- wrong method or body type (405, 415) ---
                row("DELETE on an Account", 405, "METHOD_NOT_ALLOWED",
                        api -> api.mvc.delete().uri("/api/v1/accounts/" + UUID.randomUUID()).exchange()),
                row("body sent as plain text", 415, "UNSUPPORTED_MEDIA_TYPE",
                        api -> api.mvc.post().uri("/api/v1/accounts")
                                .contentType(MediaType.TEXT_PLAIN).content("Aisyah").exchange()),
                // --- a business rule says no (422) ---
                row("Withdrawal with no money", 422, "INSUFFICIENT_FUNDS",
                        api -> api.withdraw(api.openAccount(), "10.00")),
                row("same key, different amount", 422, "IDEMPOTENCY_KEY_REUSED",
                        api -> {
                            String a = api.openAccount();
                            String k = key();
                            api.deposit(a, "10.00", k);
                            return api.deposit(a, "20.00", k);
                        }),
                // --- our bug (500) ---
                row("an unexpected exception", 500, "INTERNAL_ERROR",
                        api -> api.mvc.get().uri("/test/boom").exchange())
        );
    }

    @ParameterizedTest(name = "{0} → {1} {2}")
    @MethodSource("everyError")
    void everyErrorHasTheSameShape(String description, int status, String reasonCode, Provoke provoke) {
        MvcTestResult result = provoke.send(this);

        assertThat(result).hasStatus(status);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.reasonCode").isEqualTo(reasonCode);
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status);
        assertThat(result).bodyJson().extractingPath("$.type").isNotNull();
        assertThat(result).bodyJson().extractingPath("$.title").isNotNull();
        assertThat(result).bodyJson().extractingPath("$.detail").isNotNull();
        assertThat(result).bodyJson().extractingPath("$.instance").isNotNull();
        assertThat(body(result)).as("no internal details reach the client").doesNotContain(INTERNAL_SECRET);
    }

    /** Only exists in this test: a bug we didn't expect, carrying internal details. */
    @RestController
    static class BoomController {
        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException(INTERNAL_SECRET);
        }
    }

    // --- helpers ---

    private static Arguments row(String description, int status, String reasonCode, Provoke provoke) {
        return Arguments.of(description, status, reasonCode, provoke);
    }

    private static String key() {
        return "test-" + UUID.randomUUID();
    }

    private MvcTestResult postJson(String path, String json) {
        return mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private String openAccount() {
        MvcTestResult created = postJson("/api/v1/accounts", "{\"ownerName\": \"Aisyah binti Ahmad\"}");
        assertThat(created).hasStatus(201);
        return JsonPath.read(body(created), "$.id");
    }

    private MvcTestResult deposit(String accountId, String amount, String key) {
        var request = mvc.post().uri("/api/v1/deposits")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\": \"" + accountId + "\", \"amount\": \"" + amount + "\"}");
        return (key == null ? request : request.header("Idempotency-Key", key)).exchange();
    }

    private MvcTestResult withdraw(String accountId, String amount) {
        return mvc.post().uri("/api/v1/withdrawals")
                .header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountId\": \"" + accountId + "\", \"amount\": \"" + amount + "\"}")
                .exchange();
    }

    private MvcTestResult pay(String from, String to, String amount) {
        return mvc.post().uri("/api/v1/transfers")
                .header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromAccountId\": \"" + from + "\", \"toAccountId\": \"" + to
                        + "\", \"amount\": \"" + amount + "\"}")
                .exchange();
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
