package com.finledger.core.transfer;

/** Which way money moved. PAYMENT arrives in Build 05, REVERSAL in Build 10. */
public enum TransferKind {
    /** System Account → Customer Account. */
    DEPOSIT,
    /** Customer Account → System Account. */
    WITHDRAWAL
}
