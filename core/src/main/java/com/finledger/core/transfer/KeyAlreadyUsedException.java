package com.finledger.core.transfer;

/**
 * Inside the transaction, after the locks: another request with the same key committed while
 * this one waited. Internal only: it rolls this transaction back (nothing was written yet),
 * and IdempotentTransfers turns it into a replay of the winner or a 422.
 */
class KeyAlreadyUsedException extends RuntimeException {

    KeyAlreadyUsedException() {
        super(null, null, false, false);   // control flow, not an error: no stack trace needed
    }
}
