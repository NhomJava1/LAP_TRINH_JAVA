package com.octapoint.core.customerportal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CustomerAccountRepository extends JpaRepository<CustomerAccount, String> {

    Optional<CustomerAccount> findByTenantIdAndPhone(String tenantId, String phone);

    Optional<CustomerAccount> findByIdAndTenantId(String id, String tenantId);

    Optional<CustomerAccount> findByTenantIdAndCustomerId(String tenantId, String customerId);
}
