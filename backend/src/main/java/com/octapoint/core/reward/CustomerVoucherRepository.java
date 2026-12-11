package com.octapoint.core.reward;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CustomerVoucherRepository extends JpaRepository<CustomerVoucher, String> {

    List<CustomerVoucher> findByTenantIdAndCustomerIdOrderByCreatedAtDesc(String tenantId, String customerId);

    List<CustomerVoucher> findByTenantIdAndCustomerIdInOrderByCreatedAtDesc(
            String tenantId, Collection<String> customerIds);

    List<CustomerVoucher> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    Optional<CustomerVoucher> findByTenantIdAndCode(String tenantId, String code);

    Optional<CustomerVoucher> findByTenantIdAndLedgerTxId(String tenantId, String ledgerTxId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM CustomerVoucher v WHERE v.code = :code AND v.tenantId = :tenantId")
    Optional<CustomerVoucher> findByCodeAndTenantIdForUpdate(
            @Param("code") String code,
            @Param("tenantId") String tenantId);
}
