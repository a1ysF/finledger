package com.finledger.core.ledger;

import com.finledger.core.account.AccountService;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An Account's statement. It only reads: balance_after was written by TransferService when
 * the money moved, inside the lock, so nothing is recalculated here.
 */
@Service
public class StatementService {

    static final int MAX_SIZE = 100;

    /** Newest first. seq, not created_at: two lines can share a timestamp, never a seq (V7). */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "seq");

    private final AccountService accounts;
    private final LedgerLineRepository ledgerLines;

    StatementService(AccountService accounts, LedgerLineRepository ledgerLines) {
        this.accounts = accounts;
        this.ledgerLines = ledgerLines;
    }

    /** One transaction, so the page and its COUNT see the same committed lines. */
    @Transactional(readOnly = true)
    public StatementResponse statement(UUID accountId, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw new InvalidPageException(MAX_SIZE);
        }
        accounts.get(accountId);   // 404 ACCOUNT_NOT_FOUND, instead of an empty page for a typo'd ID
        return StatementResponse.from(accountId,
                ledgerLines.findByAccountId(accountId, PageRequest.of(page, size, NEWEST_FIRST)));
    }
}
