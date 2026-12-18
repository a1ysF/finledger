package com.finledger.core.transfer;

import java.util.List;
import java.util.UUID;

/**
 * The one place the lock order is defined (rule 3, ADR 0005): lower ID first.
 * If every Transfer locks its two accounts in this order, A→B and B→A can only
 * queue behind each other, never hold one lock each and wait forever (deadlock).
 *
 * "Lower" is Java's UUID.compareTo, which differs from Postgres's ORDER BY id.
 * That is safe because we lock one row at a time in this order; never lock both
 * rows with a single SQL "ORDER BY id ... FOR UPDATE" elsewhere.
 */
final class LockOrder {

    private LockOrder() {
    }

    static List<UUID> lowestFirst(UUID a, UUID b) {
        return a.compareTo(b) <= 0 ? List.of(a, b) : List.of(b, a);
    }
}
