package com.finledger.core.transfer;

import com.finledger.core.error.FinLedgerException;

/**
 * The Idempotency-Key header is missing, blank or longer than 100 characters (rule 4).
 * Checked before anything else, so nothing was looked up or written and no key is used up.
 */
public class InvalidIdempotencyKeyException extends FinLedgerException {

    public static final String REASON_CODE = "INVALID_IDEMPOTENCY_KEY";

    /** Matches idempotency_key VARCHAR(100) in V6. */
    static final int MAX_LENGTH = 100;

    InvalidIdempotencyKeyException() {
        super(Category.INVALID_REQUEST, REASON_CODE,
                "Every money request needs an Idempotency-Key header of 1 to " + MAX_LENGTH + " characters");
    }

    /** The key, unchanged, if it's usable; otherwise this exception. */
    static String requireValid(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_LENGTH) {
            throw new InvalidIdempotencyKeyException();
        }
        return key;
    }
}
