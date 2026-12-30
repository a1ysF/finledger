package com.finledger.core.ledger;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerLineRepository extends JpaRepository<LedgerLine, UUID> {

    /**
     * One page of an Account's lines. Spring Data writes both queries from the method name:
     * the page (WHERE account_id = ? ORDER BY … LIMIT … OFFSET …) and a COUNT for the totals.
     */
    Page<LedgerLine> findByAccountId(UUID accountId, Pageable pageable);
}
