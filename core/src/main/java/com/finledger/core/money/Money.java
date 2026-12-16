package com.finledger.core.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;

/**
 * The one door every amount comes through (rule 1): built from a String, scale 2 for MYR.
 * It never guesses. Adding zeros ("10" → 10.00) keeps the value, so it's allowed;
 * anything that would change the value or isn't plainly an amount is refused.
 */
public final class Money {

    /**
     * Plain digits, then optionally a point and 1 or 2 decimals. Nothing else:
     * no sign, no spaces, no "1E+3" (BigDecimal would read that as 1000).
     * At most 15 digits before the point, so it fits NUMERIC(19,4).
     */
    private static final Pattern PLAIN_AMOUNT = Pattern.compile("\\d{1,15}(\\.\\d{1,2})?");

    private Money() {
    }

    /** "10" → 10.00, "10.5" → 10.50. Anything else → InvalidAmountException. */
    public static BigDecimal parse(String text) {
        if (text == null || !PLAIN_AMOUNT.matcher(text).matches()) {
            throw new InvalidAmountException(text);
        }
        BigDecimal amount = new BigDecimal(text);              // from the String, never a double
        if (amount.signum() <= 0) {                            // "0" and "0.00"; the pattern already stops "-"
            throw new InvalidAmountException(text);
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);   // only adds zeros; the pattern stops a third decimal
    }

    /**
     * The funds check. compareTo looks at the value only, so a balance read as 100.0000
     * is not less than 100.00. equals() would also compare the scale and get this wrong.
     */
    public static boolean isLessThan(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) < 0;
    }
}
