package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.account.SystemAccount;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the one place the lock order is defined (rule 3). No Spring, no Docker.
 * What prevents deadlock is that EVERY Transfer uses the SAME order, whichever way round
 * the money flows; which order it is matters less.
 */
class LockOrderTest {

    static final UUID LOW = UUID.fromString("10000000-0000-0000-0000-000000000000");
    static final UUID HIGH = UUID.fromString("20000000-0000-0000-0000-000000000000");

    @Test
    void lowerIdComesFirst() {
        assertThat(LockOrder.lowestFirst(LOW, HIGH)).containsExactly(LOW, HIGH);
    }

    @Test
    void orderIsTheSameWhicheverWayTheMoneyFlows() {
        // A→B and B→A must lock in the same order, or they can deadlock.
        assertThat(LockOrder.lowestFirst(HIGH, LOW)).containsExactly(LOW, HIGH);
    }

    /**
     * The trap from the primer: Java's UUID.compareTo compares signed longs, so a UUID
     * starting with 8–f counts as NEGATIVE and sorts BEFORE one starting with 0–7.
     * Postgres compares bytes and says the opposite. We lock one row at a time in Java's
     * order, so this is fine, as long as no code path locks both rows with a single
     * SQL "ORDER BY id" (Postgres's order). This test pins the behaviour down.
     */
    @Test
    void usesJavasSignedOrderWhichDiffersFromPostgres() {
        UUID startsWithNine = UUID.fromString("90000000-0000-0000-0000-000000000000");

        assertThat(LockOrder.lowestFirst(LOW, startsWithNine)).containsExactly(startsWithNine, LOW);
        assertThat(LockOrder.lowestFirst(startsWithNine, LOW)).containsExactly(startsWithNine, LOW);
    }

    @Test
    void systemAccountIsOrderedLikeAnyOtherAccount() {
        // SYSTEM is 00000000-…-0001: after 8–f customers, before 1–7 ones. No special case.
        UUID customer = UUID.fromString("c0000000-0000-0000-0000-000000000000");

        assertThat(LockOrder.lowestFirst(SystemAccount.ID, customer)).containsExactly(customer, SystemAccount.ID);
        assertThat(LockOrder.lowestFirst(SystemAccount.ID, LOW)).containsExactly(SystemAccount.ID, LOW);
    }
}
