package com.finledger.core.transfer;

import com.finledger.core.account.Account;
import com.finledger.core.account.AccountNotFoundException;
import com.finledger.core.account.AccountRepository;
import com.finledger.core.account.SystemAccount;
import com.finledger.core.ledger.LedgerLine;
import com.finledger.core.ledger.LedgerLineRepository;
import com.finledger.core.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves money. Called only through IdempotentTransfers, which handles the Idempotency Key.
 * Every public method is one database transaction (rule 2): balances,
 * the transfer row and both ledger lines are committed together or not at all.
 *
 * Isolation is deliberately the database default, Postgres READ COMMITTED (ADR 0005).
 * The row locks depend on it: a Transfer that waited for a lock then reads the
 * newest committed balance. At REPEATABLE READ or SERIALIZABLE it would fail with
 * a serialization error instead and the client would have to retry.
 */
@Service
public class TransferService {

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final LedgerLineRepository ledgerLines;

    TransferService(AccountRepository accounts, TransferRepository transfers, LedgerLineRepository ledgerLines) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.ledgerLines = ledgerLines;
    }

    /** Money in: System Account → Customer Account. */
    @Transactional
    public Transfer deposit(UUID accountId, BigDecimal amount, KeyedRequest request) {
        requireCustomerSide(accountId);
        Locked locked = lockBoth(SystemAccount.ID, accountId);   // SYSTEM is locked too, in the same order
        requireUnusedKey(request);
        return move(TransferKind.DEPOSIT, locked.from(), locked.to(), amount, request);
    }

    /** Money out: Customer Account → System Account. */
    @Transactional
    public Transfer withdraw(UUID accountId, BigDecimal amount, KeyedRequest request) {
        requireCustomerSide(accountId);
        Locked locked = lockBoth(accountId, SystemAccount.ID);
        requireUnusedKey(request);   // before any business rule: a retry must replay, not be judged again
        requireFunds(locked.from(), amount);   // after the lock: the balance can't change under us
        return move(TransferKind.WITHDRAWAL, locked.from(), locked.to(), amount, request);
    }

    /** Customer Account → another Customer Account. */
    @Transactional
    public Transfer pay(UUID fromAccountId, UUID toAccountId, BigDecimal amount, KeyedRequest request) {
        // Cheap checks first: they need no database and name the real mistake.
        if (fromAccountId.equals(toAccountId)) {
            throw new SameAccountException(fromAccountId);
        }
        if (SystemAccount.ID.equals(fromAccountId) || SystemAccount.ID.equals(toAccountId)) {
            throw new SystemAccountNotAllowedException();
        }
        Locked locked = lockBoth(fromAccountId, toAccountId);
        requireUnusedKey(request);   // before any business rule: a retry must replay, not be judged again
        requireFunds(locked.from(), amount);   // after the lock: the balance can't change under us
        return move(TransferKind.PAYMENT, locked.from(), locked.to(), amount, request);
    }

    /** The two accounts of a Transfer, by role, both locked by this transaction. */
    private record Locked(Account from, Account to) {
    }

    /**
     * Lock both accounts, lower ID first whatever the direction (LockOrder, rule 3),
     * so opposite Transfers queue instead of deadlocking. Must be the FIRST load of
     * these accounts in the transaction: an earlier findById would leave Hibernate
     * holding a copy with a stale balance.
     */
    private Locked lockBoth(UUID fromId, UUID toId) {
        Map<UUID, Account> byId = new HashMap<>();
        for (UUID id : LockOrder.lowestFirst(fromId, toId)) {
            byId.put(id, accounts.findByIdForUpdate(id).orElseThrow(() -> notFound(id)));
        }
        return new Locked(byId.get(fromId), byId.get(toId));
    }

    /**
     * Double-entry: one Transfer row and two equal and opposite ledger lines.
     * Private, so it always runs inside the caller's transaction.
     */
    private Transfer move(TransferKind kind, Account from, Account to, BigDecimal amount, KeyedRequest request) {
        from.debit(amount);
        to.credit(amount);   // no save() for accounts: dirty checking writes both UPDATEs at commit

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);   // TIMESTAMPTZ stores microseconds
        Transfer transfer = transfers.save(new Transfer(
                UUID.randomUUID(), kind, from.getId(), to.getId(), amount, TransferStatus.COMPLETED, now, request));
        ledgerLines.save(new LedgerLine(
                UUID.randomUUID(), transfer.getId(), from.getId(), amount.negate(), from.getBalance(), now));
        ledgerLines.save(new LedgerLine(
                UUID.randomUUID(), transfer.getId(), to.getId(), amount, to.getBalance(), now));
        return transfer;
    }

    /**
     * The second key check (IdempotentTransfers did the first, before this transaction).
     * A request with the same key and body locks the same accounts, so it waited above until
     * the first one committed; READ COMMITTED now lets us see that row.
     */
    private void requireUnusedKey(KeyedRequest request) {
        if (transfers.findByClientIdAndIdempotencyKey(request.clientId(), request.idempotencyKey()).isPresent()) {
            throw new KeyAlreadyUsedException();
        }
    }

    /**
     * A Customer Account can't send more than it holds. Checked before anything changes,
     * so a rejection writes nothing; the accounts_customer_not_negative CHECK is the backstop.
     */
    private void requireFunds(Account from, BigDecimal amount) {
        if (Money.isLessThan(from.getBalance(), amount)) {   // compareTo inside: 100.0000 is not less than 100.00
            throw new InsufficientFundsException(from.getId());
        }
    }

    /** The customer side of a Deposit or Withdrawal must not be SYSTEM. Checked before any lock. */
    private void requireCustomerSide(UUID id) {
        if (SystemAccount.ID.equals(id)) {
            throw new SameAccountException();
        }
    }

    private static RuntimeException notFound(UUID id) {
        if (SystemAccount.ID.equals(id)) {
            // Seeded by V4; missing would mean a broken database, not a client error.
            return new IllegalStateException("System Account is missing");
        }
        return new AccountNotFoundException(id);
    }
}
