package com.finledger.core.transfer;

import com.finledger.core.error.FinLedgerException;
import java.util.UUID;

/**
 * Business rule: a Customer Account can't send more than it holds.
 * Thrown before anything is written, so nothing needs undoing.
 * A RuntimeException, so if it were thrown later, @Transactional would roll back.
 */
public class InsufficientFundsException extends FinLedgerException {

    public static final String REASON_CODE = "INSUFFICIENT_FUNDS";

    public InsufficientFundsException(UUID accountId) {
        super(Category.REJECTED, REASON_CODE, "Account " + accountId + " has insufficient funds");
    }
}
