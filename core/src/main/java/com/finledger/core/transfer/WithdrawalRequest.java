package com.finledger.core.transfer;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * POST /withdrawals body. amount is a JSON string ("30.00") so it never passes through a float.
 * Only presence is checked here; whether it's a valid amount is decided in one place, Money.parse.
 */
public record WithdrawalRequest(
        @NotNull UUID accountId,
        @NotNull String amount) {
}
