package com.finledger.core.money;

import com.finledger.core.error.FinLedgerException;

/**
 * The request's amount is not a plain, positive MYR amount in whole sen.
 * A 400: the request itself is wrong, so nothing is looked up or written.
 */
public class InvalidAmountException extends FinLedgerException {

    public static final String REASON_CODE = "INVALID_AMOUNT";

    public InvalidAmountException(String text) {
        super(Category.INVALID_REQUEST, REASON_CODE,
                "Invalid amount \"" + text + "\": use a positive number with at most 2 decimals, like \"10.50\"");
    }
}
