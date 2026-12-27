package com.finledger.core.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * The fingerprint of what a request asked for, stored next to its Idempotency Key (ADR 0003).
 * A retry with the same key must have the same fingerprint; a different one is a client bug.
 *
 * The kind is included, so a key reused on another endpoint is caught. The amount is
 * normalised to 2 decimals, so "10.0" and "10.00" are the same request.
 */
final class RequestHash {

    private RequestHash() {
    }

    /** SHA-256 of "KIND|from|to|amount", as 64 lowercase hex characters. */
    static String of(TransferKind kind, UUID fromAccountId, UUID toAccountId, BigDecimal amount) {
        String text = kind + "|" + fromAccountId + "|" + toAccountId + "|"
                + amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
        return HexFormat.of().formatHex(sha256().digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java runtime must provide SHA-256", e);
        }
    }
}
