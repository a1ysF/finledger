package com.finledger.core.error;

/**
 * Base for every error FinLedger's own rules raise. Each one carries a stable Reason Code,
 * a contract with client systems that never changes, and a Category saying what kind of
 * error it is. It says nothing about HTTP: only GlobalExceptionHandler turns a Category
 * into a status code.
 */
public abstract class FinLedgerException extends RuntimeException {

    /** What kind of error, in domain words. */
    public enum Category {
        /** The request itself is wrong; nothing was looked up or written. */
        INVALID_REQUEST,
        /** Something the request names doesn't exist. */
        NOT_FOUND,
        /** A valid request that a business rule refused. */
        REJECTED
    }

    private final Category category;
    private final String reasonCode;

    protected FinLedgerException(Category category, String reasonCode, String message) {
        super(message);
        this.category = category;
        this.reasonCode = reasonCode;
    }

    public Category category() {
        return category;
    }

    public String reasonCode() {
        return reasonCode;
    }
}
