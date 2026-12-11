package com.octapoint.core.security;

public interface TokenRevocationStore {

    void revoke(String jti, long ttlSeconds);

    boolean isRevoked(String jti);
}
