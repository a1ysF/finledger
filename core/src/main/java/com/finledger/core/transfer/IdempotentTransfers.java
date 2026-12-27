package com.finledger.core.transfer;

import com.finledger.core.account.SystemAccount;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * The door every money request comes through (rule 4, ADR 0003): a request whose
 * Idempotency Key this client already used gets the stored Transfer back, and no money moves.
 */
@Service
public class IdempotentTransfers {

    /** Whether the Transfer was made by this request or found from an earlier one. */
    public record Outcome(Transfer transfer, boolean replayed) {
    }

    static final String KEY_CONSTRAINT = "transfers_client_key_unique";

    private final TransferService transferService;
    private final TransferRepository transfers;
    private final String clientId;

    IdempotentTransfers(TransferService transferService, TransferRepository transfers,
                        @Value("${finledger.idempotency.default-client-id}") String clientId) {
        this.transferService = transferService;
        this.transfers = transfers;
        this.clientId = clientId;
    }

    public Outcome deposit(String key, UUID accountId, BigDecimal amount) {
        KeyedRequest request = keyed(key, RequestHash.of(TransferKind.DEPOSIT, SystemAccount.ID, accountId, amount));
        return run(request, () -> transferService.deposit(accountId, amount, request));
    }

    public Outcome withdraw(String key, UUID accountId, BigDecimal amount) {
        KeyedRequest request = keyed(key, RequestHash.of(TransferKind.WITHDRAWAL, accountId, SystemAccount.ID, amount));
        return run(request, () -> transferService.withdraw(accountId, amount, request));
    }

    public Outcome pay(String key, UUID fromAccountId, UUID toAccountId, BigDecimal amount) {
        KeyedRequest request = keyed(key, RequestHash.of(TransferKind.PAYMENT, fromAccountId, toAccountId, amount));
        return run(request, () -> transferService.pay(fromAccountId, toAccountId, amount, request));
    }

    private KeyedRequest keyed(String key, String requestHash) {
        return new KeyedRequest(clientId, key, requestHash);
    }

    private Outcome run(KeyedRequest request, Supplier<Transfer> transfer) {
        Optional<Transfer> earlier = transfers.findByClientIdAndIdempotencyKey(
                request.clientId(), request.idempotencyKey());
        if (earlier.isPresent()) {
            return replay(earlier.get(), request);   // the ordinary retry: no locks, no transaction
        }
        try {
            return new Outcome(transfer.get(), false);   // TransferService's own transaction
        } catch (KeyAlreadyUsedException raceLost) {
            // Another request with this key committed while we waited for the locks.
            return replayWinner(request);
        } catch (DataIntegrityViolationException e) {
            if (!isKeyConstraint(e)) {
                throw e;   // any other database refusal is a real error, not a race
            }
            // Same key, no Account in common, so no lock to wait on: Postgres's unique index
            // made our INSERT wait for the other transaction, then refused it.
            return replayWinner(request);
        }
    }

    /**
     * Our transaction has already rolled back (Postgres allows no more queries in a failed one),
     * so this lookup runs in a fresh one and sees the committed winner.
     */
    private Outcome replayWinner(KeyedRequest request) {
        Transfer winner = transfers.findByClientIdAndIdempotencyKey(
                request.clientId(), request.idempotencyKey()).orElseThrow();
        return replay(winner, request);
    }

    /** The name comes from V6; Hibernate reads it from Postgres's error. */
    private static boolean isKeyConstraint(DataIntegrityViolationException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return KEY_CONSTRAINT.equals(violation.getConstraintName());
            }
        }
        return false;
    }

    /** Same fingerprint: a genuine retry, so return what was done. Different: a client bug. */
    private static Outcome replay(Transfer earlier, KeyedRequest request) {
        if (!earlier.getRequestHash().equals(request.requestHash())) {
            throw new IdempotencyKeyReusedException(request.idempotencyKey());
        }
        return new Outcome(earlier, true);
    }
}
