package com.finledger.core.transfer;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * POST /transfers body: a Payment from one Customer Account to another.
 * amount is a JSON string ("40.00") so it never passes through a float.
 * Only presence is checked here; whether it's a valid amount is decided in one place, Money.parse.
 */
public record TransferRequest(
        @NotNull UUID fromAccountId,
        @NotNull UUID toAccountId,
        @NotNull String amount) {
}
