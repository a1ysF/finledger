package com.finledger.core.transfer;

import com.finledger.core.error.FinLedgerException;

/**
 * The client reused an Idempotency Key for a different request: another amount, other
 * accounts, or another endpoint (ADR 0003). A client bug, so it's refused and nothing moves.
 */
public class IdempotencyKeyReusedException extends FinLedgerException {

    public static final String REASON_CODE = "IDEMPOTENCY_KEY_REUSED";

    IdempotencyKeyReusedException(String key) {
        super(Category.REJECTED, REASON_CODE,
                "Idempotency-Key '" + key + "' was already used for a different request");
    }
}
