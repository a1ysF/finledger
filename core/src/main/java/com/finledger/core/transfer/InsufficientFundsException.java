package com.finledger.core.transfer;

import java.util.UUID;

/**
 * Business rule: a Customer Account can't send more than it holds.
 * Thrown before anything is written, so nothing needs undoing.
 * A RuntimeException, so if it were thrown later, @Transactional would roll back.
 */
public class InsufficientFundsException extends RuntimeException {

    public static final String REASON_CODE = "INSUFFICIENT_FUNDS";

    public InsufficientFundsException(UUID accountId) {
        super("Account " + accountId + " has insufficient funds");
    }
}
