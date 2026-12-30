package com.finledger.core.ledger;

import com.finledger.core.error.FinLedgerException;

/** The statement page asked for is outside the limits: page below 0, or size not 1 to 100. */
public class InvalidPageException extends FinLedgerException {

    public static final String REASON_CODE = "INVALID_PAGE";

    InvalidPageException(int maxSize) {
        super(Category.INVALID_REQUEST, REASON_CODE,
                "page must be 0 or more, and size between 1 and " + maxSize);
    }
}
