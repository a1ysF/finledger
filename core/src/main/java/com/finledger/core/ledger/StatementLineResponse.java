package com.finledger.core.ledger;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * One line of a statement. amount is signed (negative = money left the Account); balanceAfter
 * is the Account's balance right after this line, written when the money moved. Both are
 * Strings with 2 decimals, like every amount in the API.
 */
public record StatementLineResponse(
        UUID transferId,
        String amount,
        String balanceAfter,
        Instant createdAt) {

    static StatementLineResponse from(LedgerLine line) {
        return new StatementLineResponse(
                line.getTransferId(),
                line.getAmount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                line.getBalanceAfter().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                line.getCreatedAt());
    }
}
