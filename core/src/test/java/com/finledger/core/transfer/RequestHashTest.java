package com.finledger.core.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The request fingerprint (ADR 0003): plain Java, no Spring, no database. */
class RequestHashTest {

    private static final UUID AISYAH = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BALA = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void theSameRequestAlwaysHasTheSameFingerprint() {
        assertThat(RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.00")))
                .isEqualTo(RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.00")));
    }

    /** A client that writes "10.0" on the retry is still sending the same request. */
    @Test
    void theAmountsScaleDoesNotMatter() {
        assertThat(RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.0")))
                .isEqualTo(RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.00")));
    }

    /** ADR 0003: the kind is part of the request, so a key reused on another endpoint is caught. */
    @Test
    void theKindIsPartOfTheFingerprint() {
        assertThat(RequestHash.of(TransferKind.DEPOSIT, AISYAH, BALA, new BigDecimal("10.00")))
                .isNotEqualTo(RequestHash.of(TransferKind.WITHDRAWAL, AISYAH, BALA, new BigDecimal("10.00")));
    }

    @Test
    void aDifferentAmountOrAccountOrDirectionIsADifferentRequest() {
        String original = RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.00"));

        assertThat(RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.01"))).isNotEqualTo(original);
        assertThat(RequestHash.of(TransferKind.PAYMENT, BALA, AISYAH, new BigDecimal("10.00"))).isNotEqualTo(original);
        assertThat(RequestHash.of(TransferKind.PAYMENT, AISYAH, UUID.randomUUID(), new BigDecimal("10.00")))
                .isNotEqualTo(original);
    }

    /** Fits request_hash VARCHAR(64) in V6. */
    @Test
    void theFingerprintIsSixtyFourHexCharacters() {
        assertThat(RequestHash.of(TransferKind.PAYMENT, AISYAH, BALA, new BigDecimal("10.00")))
                .matches("[0-9a-f]{64}");
    }
}
