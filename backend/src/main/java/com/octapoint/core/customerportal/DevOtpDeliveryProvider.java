package com.octapoint.core.customerportal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class DevOtpDeliveryProvider implements OtpDeliveryProvider {

    private static final Logger log = LoggerFactory.getLogger(DevOtpDeliveryProvider.class);

    private final boolean exposeInResponse;

    @Autowired
    public DevOtpDeliveryProvider(
            @Value("${app.customer.otp.expose-in-response:false}") boolean exposeInResponse) {
        this.exposeInResponse = exposeInResponse;
    }

    @Override
    public Optional<String> deliverOtp(String tenantId, String tenantName, String phone, String otpCode, long ttlSeconds) {
        if (exposeInResponse) {
            log.info("[DEV OTP] tenant={} ({}) phone={} code={} ttl={}s",
                    tenantId, tenantName, maskPhone(phone), otpCode, ttlSeconds);
            return Optional.of(otpCode);
        }
        log.info("[OTP DISPATCH] tenant={} phone={} ttl={}s", tenantId, maskPhone(phone), ttlSeconds);
        return Optional.empty();
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 6) {
            return "***";
        }
        return phone.substring(0, 4) + "***" + phone.substring(phone.length() - 3);
    }
}
