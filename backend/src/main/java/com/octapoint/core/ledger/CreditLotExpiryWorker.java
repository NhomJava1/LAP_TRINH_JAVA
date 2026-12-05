package com.octapoint.core.ledger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

@Component
public class CreditLotExpiryWorker {

    private static final Logger log = LoggerFactory.getLogger(CreditLotExpiryWorker.class);

    private final CreditLotRepository creditLotRepository;
    private final CreditLotService creditLotService;
    private final boolean enabled;

    public CreditLotExpiryWorker(
            CreditLotRepository creditLotRepository,
            CreditLotService creditLotService,
            @Value("${app.expiry.worker-enabled:true}") boolean enabled) {
        this.creditLotRepository = creditLotRepository;
        this.creditLotService = creditLotService;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.expiry.poll-interval-ms:60000}")
    public void scheduledPoll() {
        if (!enabled) {
            return;
        }

        Set<CustomerKey> customers = new LinkedHashSet<>();
        creditLotRepository.findTop100ByExpiresAtLessThanEqualAndRemainingPointsGreaterThanOrderByExpiresAtAsc(
                        Instant.now(), 0L)
                .forEach(lot -> customers.add(new CustomerKey(lot.getTenantId(), lot.getCustomerId())));
        for (CustomerKey customer : customers) {
            try {
                creditLotService.expireDueForCustomer(customer.tenantId(), customer.customerId());
            } catch (RuntimeException exception) {
                log.error("Failed to expire due credit lots for a customer; will retry on the next poll", exception);
            }
        }
    }

    private record CustomerKey(String tenantId, String customerId) {}
}
