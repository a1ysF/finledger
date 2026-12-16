package com.finledger.core.account;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/**
 * JPA entity: Java's view of one row in ledger.accounts.
 * Internal only. The API never returns it; it returns AccountResponse (rule 9).
 *
 * Implements Persistable so save() can ask the entity "are you new?" instead of
 * guessing from the ID. Our UUIDs are set in Java, so the ID is never null and
 * the default guess would run a SELECT before every INSERT.
 */
@Entity
@Table(name = "accounts")
public class Account implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "owner_name", nullable = false, length = 100)
    private String ownerName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AccountType type;

    @JdbcTypeCode(SqlTypes.CHAR)   // column is CHAR(3), not VARCHAR
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AccountStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Not a column. True for an Account made with `new`; false once stored or loaded. */
    @Transient
    private boolean isNew = true;

    /** Required by JPA, which builds the object first and then fills the fields from the row. */
    protected Account() {
    }

    Account(UUID id, String ownerName, AccountType type, String currency,
            BigDecimal balance, AccountStatus status, Instant createdAt) {
        this.id = id;
        this.ownerName = ownerName;
        this.type = type;
        this.currency = currency;
        this.balance = balance;
        this.status = status;
        this.createdAt = createdAt;
    }

    @Override
    public boolean isNew() { return isNew; }

    /** JPA calls this after INSERTing the row (PostPersist) or reading it (PostLoad). */
    @PostPersist
    @PostLoad
    void markNotNew() { isNew = false; }

    /**
     * Money arrives. No save() needed: inside a transaction Hibernate notices the
     * changed field at commit and writes the UPDATE itself (dirty checking).
     */
    public void credit(BigDecimal amount) {
        balance = balance.add(amount);
    }

    /** Money leaves. The caller checks funds first; the database CHECK is the last guard. */
    public void debit(BigDecimal amount) {
        balance = balance.subtract(amount);
    }

    @Override
    public UUID getId() { return id; }
    public String getOwnerName() { return ownerName; }
    public AccountType getType() { return type; }
    public String getCurrency() { return currency; }
    public BigDecimal getBalance() { return balance; }
    public AccountStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
