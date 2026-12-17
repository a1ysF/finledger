package com.finledger.core.transfer;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * POST /deposits body. amount is a JSON string ("100.00") so it never passes through a float.
 * Only presence is checked here; whether it's a valid amount is decided in one place, Money.parse.
 */
public record DepositRequest(
        @NotNull UUID accountId,
        @NotNull String amount) {
}
