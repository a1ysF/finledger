package com.finledger.core.transfer;

import com.finledger.core.error.FinLedgerException;
import java.util.UUID;

/**
 * A Transfer must move money between two different Accounts. For a Payment that means
 * from ≠ to; for a Deposit or Withdrawal, the customer side can't be the System Account
 * (SYSTEM → SYSTEM).
 */
public class SameAccountException extends FinLedgerException {

    public static final String REASON_CODE = "SAME_ACCOUNT";

    /** Deposit or Withdrawal with SYSTEM as the customer side. */
    public SameAccountException() {
        super(Category.INVALID_REQUEST, REASON_CODE,
                "A Transfer needs two different Accounts; the System Account can't be the customer side");
    }

    /** Payment from an Account to itself. */
    public SameAccountException(UUID accountId) {
        super(Category.INVALID_REQUEST, REASON_CODE,
                "A Transfer needs two different Accounts; " + accountId + " is on both sides");
    }
}
