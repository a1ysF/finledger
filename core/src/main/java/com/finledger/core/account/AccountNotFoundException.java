package com.finledger.core.account;

import com.finledger.core.error.FinLedgerException;
import java.util.UUID;

/**
 * Domain error: no Account has this ID. Says nothing about HTTP; GlobalExceptionHandler
 * turns the NOT_FOUND category into a 404, on every endpoint.
 */
public class AccountNotFoundException extends FinLedgerException {

    public static final String REASON_CODE = "ACCOUNT_NOT_FOUND";

    public AccountNotFoundException(UUID id) {
        super(Category.NOT_FOUND, REASON_CODE, "Account " + id + " does not exist");
    }
}
