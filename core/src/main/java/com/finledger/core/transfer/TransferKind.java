package com.finledger.core.transfer;

/** Which way money moved. REVERSAL arrives in Build 10. */
public enum TransferKind {
    /** System Account → Customer Account. */
    DEPOSIT,
    /** Customer Account → System Account. */
    WITHDRAWAL,
    /** Customer Account → another Customer Account. */
    PAYMENT
}
