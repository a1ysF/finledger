package com.finledger.core.transfer;

/**
 * Who asked, with which Idempotency Key, for what (the request's fingerprint).
 * Stored on the Transfer row it creates.
 */
record KeyedRequest(String clientId, String idempotencyKey, String requestHash) {
}
