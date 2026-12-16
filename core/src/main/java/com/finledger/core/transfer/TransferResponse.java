package com.finledger.core.transfer;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** What a client sees for one Transfer. amount is a String with 2 decimals, like balances. */
public record TransferResponse(
        UUID id,
        TransferKind kind,
        UUID fromAccountId,
        UUID toAccountId,
        String amount,
        TransferStatus status,
        Instant createdAt) {

    static TransferResponse from(Transfer transfer) {
        return new TransferResponse(
                transfer.getId(),
                transfer.getKind(),
                transfer.getFromAccountId(),
                transfer.getToAccountId(),
                transfer.getAmount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                transfer.getStatus(),
                transfer.getCreatedAt());
    }
}
