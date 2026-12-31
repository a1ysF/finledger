package com.finledger.core.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
 * JPA entity for one row in ledger.ledger_lines: one signed amount against one Account,
 * written by a Completed Transfer. Negative = money left the Account. Append-only (rule 6).
 */
@Entity
@Table(name = "ledger_lines")
public class LedgerLine implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "transfer_id", nullable = false)
    private UUID transferId;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "balance_after", nullable = false, precision = 19, scale = 4)
    private BigDecimal balanceAfter;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * Postgres numbers each line on INSERT (V7); Java never sets it, so Hibernate leaves it out
     * of its INSERT and UPDATE. Only read, to sort statements. Null on a line saved in this
     * transaction, until it is read back.
     */
    @Column(insertable = false, updatable = false)
    private Long seq;

    /** Same pattern as Account: a new line is a single INSERT, no SELECT first. */
    @Transient
    private boolean isNew = true;

    protected LedgerLine() {
    }

    public LedgerLine(UUID id, UUID transferId, UUID accountId,
                      BigDecimal amount, BigDecimal balanceAfter, Instant createdAt) {
        this.id = id;
        this.transferId = transferId;
        this.accountId = accountId;
        this.amount = amount;
        this.balanceAfter = balanceAfter;
        this.createdAt = createdAt;
    }

    @Override
    public boolean isNew() { return isNew; }

    @PostPersist
    @PostLoad
    void markNotNew() { isNew = false; }

    @Override
    public UUID getId() { return id; }
    public UUID getTransferId() { return transferId; }
    public UUID getAccountId() { return accountId; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getBalanceAfter() { return balanceAfter; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getSeq() { return seq; }
}
