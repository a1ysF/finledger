package com.finledger.core.transfer;

/**
 * A Transfer must move money between two different Accounts. For a Deposit or Withdrawal
 * that means the customer side can't be the System Account (SYSTEM → SYSTEM).
 */
public class SameAccountException extends RuntimeException {

    public static final String REASON_CODE = "SAME_ACCOUNT";

    public SameAccountException() {
        super("A Transfer needs two different Accounts; the System Account can't be the customer side");
    }
}
