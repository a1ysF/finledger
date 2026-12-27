package com.finledger.core.transfer;

/**
 * The client reused an Idempotency Key for a different request: another amount, other
 * accounts, or another endpoint (ADR 0003). A client bug, so it's refused and nothing moves.
 */
public class IdempotencyKeyReusedException extends RuntimeException {

    public static final String REASON_CODE = "IDEMPOTENCY_KEY_REUSED";

    IdempotencyKeyReusedException(String key) {
        super("Idempotency-Key '" + key + "' was already used for a different request");
    }
}
