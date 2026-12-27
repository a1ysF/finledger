package com.finledger.core.transfer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * JPA entity for one row in ledger.transfers: one movement of money, written once
 * and never changed. Accounts are referenced by ID only, not as loaded objects.
 */
@Entity
@Table(name = "transfers")
public class Transfer implements Persistable<UUID> {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private TransferKind kind;

    @Column(name = "from_account_id", nullable = false)
    private UUID fromAccountId;

    @Column(name = "to_account_id", nullable = false)
    private UUID toAccountId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private TransferStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Who sent the request; until Build 15 always the configured default client. */
    @Column(name = "client_id", nullable = false, length = 100)
    private String clientId;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    /** The request's fingerprint (RequestHash): a retry with this key must match it. */
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    /** Same pattern as Account: a new Transfer is a single INSERT, no SELECT first. */
    @Transient
    private boolean isNew = true;

    protected Transfer() {
    }

    Transfer(UUID id, TransferKind kind, UUID fromAccountId, UUID toAccountId,
             BigDecimal amount, TransferStatus status, Instant createdAt, KeyedRequest request) {
        this.id = id;
        this.kind = kind;
        this.fromAccountId = fromAccountId;
        this.toAccountId = toAccountId;
        this.amount = amount;
        this.status = status;
        this.createdAt = createdAt;
        this.clientId = request.clientId();
        this.idempotencyKey = request.idempotencyKey();
        this.requestHash = request.requestHash();
    }

    @Override
    public boolean isNew() { return isNew; }

    @PostPersist
    @PostLoad
    void markNotNew() { isNew = false; }

    @Override
    public UUID getId() { return id; }
    public TransferKind getKind() { return kind; }
    public UUID getFromAccountId() { return fromAccountId; }
    public UUID getToAccountId() { return toAccountId; }
    public BigDecimal getAmount() { return amount; }
    public TransferStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public String getClientId() { return clientId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
}
