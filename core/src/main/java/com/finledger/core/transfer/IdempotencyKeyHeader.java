package com.finledger.core.transfer;

import io.swagger.v3.oas.annotations.Parameter;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Swagger documentation for the Idempotency-Key header. Spring reads the header as optional
 * (see TransferController), but for a client it is required: without it the answer is
 * 400 INVALID_IDEMPOTENCY_KEY.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Parameter(name = TransferController.IDEMPOTENCY_KEY, required = true,
        description = "1 to 100 characters, chosen by the client, one per Transfer attempt. "
                + "Send the same key when retrying, so the money moves at most once.",
        example = "pay-aisyah-001")
@interface IdempotencyKeyHeader {
}
