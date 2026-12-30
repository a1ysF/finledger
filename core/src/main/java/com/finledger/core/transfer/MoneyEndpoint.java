package com.finledger.core.transfer;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Swagger documentation shared by the three money endpoints: 201 when this request moved the
 * money, 200 when it was a Replay (Build 07). Errors are added to every endpoint by OpenApiConfig.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@ApiResponses({
        @ApiResponse(responseCode = "201", description = "Money moved: a new Completed Transfer",
                content = @Content(schema = @Schema(implementation = TransferResponse.class))),
        @ApiResponse(responseCode = "200",
                description = "Replay: this Idempotency-Key was already used for the same request. "
                        + "The stored Transfer is returned and no money moves.",
                content = @Content(schema = @Schema(implementation = TransferResponse.class)))
})
@interface MoneyEndpoint {
}
