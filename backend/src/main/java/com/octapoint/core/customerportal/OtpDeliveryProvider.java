package com.octapoint.core.customerportal;

import java.util.Optional;

public interface OtpDeliveryProvider {

    /**
     * Dispatches a one-time login code to the customer's phone.
     *
     * @return optional plaintext code ONLY when dev exposure is explicitly enabled.
     */
    Optional<String> deliverOtp(String tenantId, String tenantName, String phone, String otpCode, long ttlSeconds);
}
