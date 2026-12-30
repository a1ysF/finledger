package com.finledger.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Swagger lists every endpoint (Build 08 "done when"). The expected list isn't typed by hand:
 * it comes from Spring itself, so an endpoint added in a later build is checked automatically.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApiDocsTest {

    @Autowired
    MockMvcTester mvc;

    /** Spring's own table of every @GetMapping, @PostMapping... it registered. */
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test
    void everyApiEndpointIsInTheApiDocs() {
        Set<String> registered = new TreeSet<>();
        mappings.getHandlerMethods().keySet().forEach(info ->
                info.getPatternValues().stream()
                        .filter(path -> path.startsWith("/api/"))
                        .forEach(path -> info.getMethodsCondition().getMethods()
                                .forEach(method -> registered.add(method.name() + " " + path))));

        MvcTestResult docs = mvc.get().uri("/v3/api-docs").exchange();

        assertThat(docs).hasStatusOk();
        Map<String, Map<String, Object>> paths = JsonPath.read(body(docs), "$.paths");
        Set<String> documented = new TreeSet<>();
        paths.forEach((path, methods) -> methods.keySet()
                .forEach(method -> documented.add(method.toUpperCase() + " " + path)));
        assertThat(registered).as("sanity: Spring found our endpoints").contains("GET /api/v1/accounts/{id}/statement");
        assertThat(documented).containsAll(registered);
    }

    @Test
    void moneyEndpointsDocumentTheIdempotencyKeyHeader() {
        MvcTestResult docs = mvc.get().uri("/v3/api-docs").exchange();

        for (String path : new String[] {"/api/v1/deposits", "/api/v1/withdrawals", "/api/v1/transfers"}) {
            assertThat(JsonPath.<java.util.List<String>>read(body(docs),
                    "$.paths['" + path + "'].post.parameters[?(@.in == 'header')].name"))
                    .as(path).contains("Idempotency-Key");
            assertThat(JsonPath.<java.util.List<Boolean>>read(body(docs),
                    "$.paths['" + path + "'].post.parameters[?(@.name == 'Idempotency-Key')].required"))
                    .as(path + ": a client must send it").containsExactly(true);
        }
    }

    /** Every endpoint can fail; the docs must say how: Problem Details with a reasonCode. */
    @Test
    void everyEndpointDocumentsTheErrorShape() {
        String docs = body(mvc.get().uri("/v3/api-docs").exchange());

        Map<String, Map<String, Object>> paths = JsonPath.read(docs, "$.paths");
        paths.forEach((path, methods) -> methods.keySet().forEach(method -> {
            String ref = JsonPath.read(docs,
                    "$.paths['" + path + "']." + method + ".responses.default.content['application/problem+json'].schema.$ref");
            assertThat(ref).as(method + " " + path).isEqualTo("#/components/schemas/Problem");
        }));
        assertThat(JsonPath.<Map<String, Object>>read(docs, "$.components.schemas.Problem.properties"))
                .containsKeys("type", "title", "status", "detail", "instance", "reasonCode");
    }

    /** 201 = this request moved the money; 200 = a Replay of the stored Transfer (Build 07). */
    @Test
    void moneyEndpointsDocumentCreatedAndReplay() {
        String docs = body(mvc.get().uri("/v3/api-docs").exchange());

        for (String path : new String[] {"/api/v1/deposits", "/api/v1/withdrawals", "/api/v1/transfers"}) {
            assertThat(JsonPath.<Map<String, Object>>read(docs, "$.paths['" + path + "'].post.responses"))
                    .as(path).containsKeys("201", "200");
        }
    }

    @Test
    void theApiHasItsOwnName() {
        String docs = body(mvc.get().uri("/v3/api-docs").exchange());

        assertThat(JsonPath.<String>read(docs, "$.info.title")).isEqualTo("FinLedger Core API");
    }

    @Test
    void swaggerUiIsServed() {
        MvcTestResult entry = mvc.get().uri("/swagger-ui.html").exchange();
        assertThat(entry.getResponse().getStatus()).as("/swagger-ui.html redirects to the UI").isBetween(300, 399);

        MvcTestResult page = mvc.get().uri("/swagger-ui/index.html").exchange();
        assertThat(page).hasStatusOk();
        assertThat(body(page)).contains("Swagger UI");
    }

    private static String body(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }
}
