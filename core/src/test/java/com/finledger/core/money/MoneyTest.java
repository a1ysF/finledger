package com.finledger.core.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Unit tests for the one door every amount comes through. Plain Java: no Spring,
 * no database, so each case runs in milliseconds and a failure points straight at Money.
 */
class MoneyTest {

    @ParameterizedTest(name = "\"{0}\" → {1}")
    @CsvSource({
            "10,     10.00",
            "10.5,   10.50",
            "10.50,  10.50",
            "0.01,   0.01",
            "2.0,    2.00",
    })
    void parseGivesTheSameValueWithExactlyTwoDecimals(String text, String expected) {
        BigDecimal amount = Money.parse(text);

        assertThat(amount.scale()).as("always scale 2 for MYR").isEqualTo(2);
        assertThat(amount).isEqualByComparingTo(expected);
        assertThat(amount.toPlainString()).isEqualTo(expected);
    }

    /**
     * Balances come back from NUMERIC(19,4) with scale 4; request amounts have scale 2.
     * The value is what counts, never the number of decimals.
     */
    @ParameterizedTest(name = "{0} < {1} is {2}")
    @CsvSource({
            "100.0000, 100.00, false",   // same value, different scale: equals() would call these different
            "100.00,   100.0000, false",
            "99.9900,  100.00, true",
            "100.0100, 100.00, false",
            "0.0000,   0.01,   true",
    })
    void isLessThanComparesValueNotScale(String balance, String amount, boolean expected) {
        assertThat(Money.isLessThan(new BigDecimal(balance), new BigDecimal(amount))).isEqualTo(expected);
    }

    /** Money is never guessed: anything that would change the value or is not plainly an amount is refused. */
    @ParameterizedTest(name = "{1}: \"{0}\"")
    @CsvSource(nullValues = "NULL", value = {
            "0,        zero",
            "0.00,     zero with decimals",
            "-5.00,    negative",
            "1.005,    half a sen (3 decimals)",
            "abc,      not a number",
            "'',       empty",
            "' 10',    leading space",
            "1E+3,     scientific notation",
            "+5,       plus sign",
            ".5,       no digit before the point",
            "10.,      no digit after the point",
            "1234567890123456,  more than 15 digits before the point",
            "NULL,     null",
    })
    void parseRejectsAnythingThatIsNotAPlainPositiveAmountInWholeSen(String text, String description) {
        assertThatThrownBy(() -> Money.parse(text))
                .isInstanceOf(InvalidAmountException.class);
    }
}
