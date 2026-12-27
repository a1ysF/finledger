package com.finledger.core.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    /** "Has this client used this key before?" Spring Data writes the SQL from the method name. */
    Optional<Transfer> findByClientIdAndIdempotencyKey(String clientId, String idempotencyKey);
}
