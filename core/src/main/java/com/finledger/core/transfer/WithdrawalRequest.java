package com.finledger.core.transfer;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * POST /withdrawals body. amount is a JSON string ("30.00") so it never passes through a float.
 * Checked at the edge (rule 9): more than zero, whole sen only. Anything else is a 400
 * before the money code runs. The full Money helper arrives in Build 05.
 */
public record WithdrawalRequest(
        @NotNull UUID accountId,
        @NotNull
        @DecimalMin(value = "0", inclusive = false)   // "0", "0.00", "-5.00" and "abc" fail here
        @Digits(integer = 15, fraction = 2)             // "1.005" (half a sen) fails here; 15 fits NUMERIC(19,4)
        String amount) {
}
