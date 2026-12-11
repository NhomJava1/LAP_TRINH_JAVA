package com.octapoint.core.customerportal;

public interface QrNonceStore {

    void store(String nonce, long ttlSeconds);

    /**
     * Atomically consumes a previously stored nonce.
     *
     * @return {@code true} if the nonce was present and unexpired; {@code false} on replay or expiry.
     */
    boolean consumeOnce(String nonce);
}
