package com.finledger.core.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The two rules that must hold after every money test, checked over the WHOLE
 * database (tests share it, so each check also re-checks earlier tests):
 *
 *   1. All ledger lines sum to zero (double-entry worked).
 *   2. Every account's balance equals the sum of its own lines (the cached balance didn't drift).
 *
 * Plain SQL on purpose: the invariant is a property of the stored data itself.
 * Build 14 turns these same checks into GET /admin/reconciliation.
 */
public final class LedgerInvariants {

    private LedgerInvariants() {
    }

    public static void assertHold(JdbcTemplate jdbc) {
        BigDecimal total = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM ledger.ledger_lines", BigDecimal.class);
        assertThat(total)
                .as("all ledger lines must sum to zero")
                .isEqualByComparingTo("0");   // compareTo, not equals: 0 and 0.0000 are the same money (rule 1)

        List<String> drifted = jdbc.queryForList("""
                SELECT a.id || ' balance=' || a.balance || ' lines=' || COALESCE(l.total, 0)
                FROM ledger.accounts a
                LEFT JOIN (SELECT account_id, SUM(amount) AS total
                           FROM ledger.ledger_lines
                           GROUP BY account_id) l ON l.account_id = a.id
                WHERE a.balance <> COALESCE(l.total, 0)
                """, String.class);
        assertThat(drifted)
                .as("every account's balance must equal the sum of its ledger lines")
                .isEmpty();
    }
}
