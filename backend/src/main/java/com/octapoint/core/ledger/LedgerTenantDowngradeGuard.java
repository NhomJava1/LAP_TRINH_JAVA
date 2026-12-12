package com.octapoint.core.ledger;

import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.tenant.TenantDowngradeGuard;
import org.springframework.stereotype.Component;

@Component
public class LedgerTenantDowngradeGuard implements TenantDowngradeGuard {

    private final CustomerRepository customerRepository;
    private final OutboxEventRepository outboxEventRepository;

    public LedgerTenantDowngradeGuard(CustomerRepository customerRepository,
                                     OutboxEventRepository outboxEventRepository) {
        this.customerRepository = customerRepository;
        this.outboxEventRepository = outboxEventRepository;
    }

    @Override
    public boolean hasOnchainAccountsOrSettlements(String tenantId) {
        return customerRepository.existsByTenantIdAndSuiAccountIdIsNotNull(tenantId)
                || outboxEventRepository.existsByTenantIdAndStatus(tenantId, "SETTLED");
    }
}
