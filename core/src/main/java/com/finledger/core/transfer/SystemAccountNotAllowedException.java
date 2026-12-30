package com.finledger.core.transfer;

import com.finledger.core.error.FinLedgerException;

/**
 * A Payment is customer to customer. With the System Account on one side it would really be
 * a Deposit or a Withdrawal, recorded under the wrong kind. Those have their own endpoints.
 */
public class SystemAccountNotAllowedException extends FinLedgerException {

    public static final String REASON_CODE = "SYSTEM_ACCOUNT_NOT_ALLOWED";

    public SystemAccountNotAllowedException() {
        super(Category.INVALID_REQUEST, REASON_CODE,
                "A Payment is between two Customer Accounts; use /deposits or /withdrawals for the System Account");
    }
}
