package com.finledger.core.openapi;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What springdoc can't work out from the controllers alone: the API's name, and the error
 * shape. Errors are built in GlobalExceptionHandler, away from the controllers, so springdoc
 * doesn't see them; this adds them to every endpoint as the "default" (any other) response.
 */
@Configuration
class OpenApiConfig {

    static final String PROBLEM = "Problem";

    @Bean
    OpenAPI finLedgerApi() {
        return new OpenAPI().info(new Info()
                .title("FinLedger Core API")
                .version("v1")
                .description("""
                        Moves money between Accounts with double-entry, row locks and Idempotency Keys.
                        Every money request (deposits, withdrawals, transfers) needs an Idempotency-Key header.
                        Every error is RFC 7807 Problem Details with a stable reasonCode: branch on reasonCode,
                        never on detail, which is for people and may be reworded."""));
    }

    @Bean
    OpenApiCustomizer problemDetailsOnEveryEndpoint() {
        return openApi -> {
            openApi.getComponents().addSchemas(PROBLEM, problemSchema());
            ApiResponse error = new ApiResponse()
                    .description("Error: Problem Details with a stable reasonCode")
                    .content(new Content().addMediaType("application/problem+json",
                            new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM))));
            openApi.getPaths().values().forEach(path ->
                    path.readOperations().forEach(operation -> operation.getResponses().addApiResponse("default", error)));
        };
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema()
                .description("RFC 7807 Problem Details, plus FinLedger's reasonCode")
                .addProperty("type", new StringSchema().example("about:blank"))
                .addProperty("title", new StringSchema().example("Unprocessable Content"))
                .addProperty("status", new IntegerSchema().example(422))
                .addProperty("detail", new StringSchema().description("For people; may be reworded"))
                .addProperty("instance", new StringSchema().example("/api/v1/withdrawals"))
                .addProperty("reasonCode", new StringSchema()
                        .description("Stable; never changes once published")
                        .example("INSUFFICIENT_FUNDS"));
    }
}
