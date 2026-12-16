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
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves money. Every public method is one database transaction (rule 2): balances,
 * the transfer row and both ledger lines are committed together or not at all.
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
    public Transfer deposit(UUID accountId, BigDecimal amount) {
        Account customer = findAccount(accountId);
        Account system = systemAccount();
        return move(TransferKind.DEPOSIT, system, customer, amount);
    }

    /** Money out: Customer Account → System Account. */
    @Transactional
    public Transfer withdraw(UUID accountId, BigDecimal amount) {
        Account customer = findAccount(accountId);
        requireFunds(customer, amount);
        Account system = systemAccount();
        return move(TransferKind.WITHDRAWAL, customer, system, amount);
    }

    /** Customer Account → another Customer Account. */
    @Transactional
    public Transfer pay(UUID fromAccountId, UUID toAccountId, BigDecimal amount) {
        // Cheap checks first: they need no database and name the real mistake.
        if (fromAccountId.equals(toAccountId)) {
            throw new SameAccountException(fromAccountId);
        }
        if (SystemAccount.ID.equals(fromAccountId) || SystemAccount.ID.equals(toAccountId)) {
            throw new SystemAccountNotAllowedException();
        }
        Account from = accounts.findById(fromAccountId).orElseThrow(() -> new AccountNotFoundException(fromAccountId));
        Account to = accounts.findById(toAccountId).orElseThrow(() -> new AccountNotFoundException(toAccountId));
        requireFunds(from, amount);
        return move(TransferKind.PAYMENT, from, to, amount);
    }

    /**
     * Double-entry: one Transfer row and two equal and opposite ledger lines.
     * Private, so it always runs inside the caller's transaction.
     */
    private Transfer move(TransferKind kind, Account from, Account to, BigDecimal amount) {
        from.debit(amount);
        to.credit(amount);   // no save() for accounts: dirty checking writes both UPDATEs at commit

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);   // TIMESTAMPTZ stores microseconds
        Transfer transfer = transfers.save(new Transfer(
                UUID.randomUUID(), kind, from.getId(), to.getId(), amount, TransferStatus.COMPLETED, now));
        ledgerLines.save(new LedgerLine(
                UUID.randomUUID(), transfer.getId(), from.getId(), amount.negate(), from.getBalance(), now));
        ledgerLines.save(new LedgerLine(
                UUID.randomUUID(), transfer.getId(), to.getId(), amount, to.getBalance(), now));
        return transfer;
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

    /** The customer side of a Deposit or Withdrawal: must exist and must not be SYSTEM. */
    private Account findAccount(UUID id) {
        if (SystemAccount.ID.equals(id)) {
            throw new SameAccountException();
        }
        return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

    private Account systemAccount() {
        // Seeded by V4; missing would mean a broken database, not a client error.
        return accounts.findById(SystemAccount.ID)
                .orElseThrow(() -> new IllegalStateException("System Account is missing"));
    }
}
