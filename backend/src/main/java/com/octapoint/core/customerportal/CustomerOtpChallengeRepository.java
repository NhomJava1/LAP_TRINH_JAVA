package com.octapoint.core.customerportal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CustomerOtpChallengeRepository extends JpaRepository<CustomerOtpChallenge, String> {

    Optional<CustomerOtpChallenge> findTopByTenantIdAndPhoneOrderByCreatedAtDesc(String tenantId, String phone);

    Optional<CustomerOtpChallenge> findByIdAndTenantIdAndPhone(String id, String tenantId, String phone);
}
