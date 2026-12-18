package com.finledger.core.account;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

/** Spring Data writes the implementation: save, findById, ... become SQL via Hibernate. */
public interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * Load an account AND lock its row until the transaction ends:
     * SELECT ... FROM accounts WHERE id = ? FOR UPDATE.
     * Another transaction locking the same row waits here until we COMMIT or ROLLBACK,
     * at most 5 s; then the lock attempt fails and the caller answers 503 TRY_AGAIN.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))   // ms: give up instead of hanging
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(UUID id);
}
