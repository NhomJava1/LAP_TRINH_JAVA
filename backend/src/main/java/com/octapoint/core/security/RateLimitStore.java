package com.octapoint.core.security;

/** An atomic counter shared by requests in one fixed minute window. */
public interface RateLimitStore {
    long increment(String bucketKey, long minuteEpoch);
}
