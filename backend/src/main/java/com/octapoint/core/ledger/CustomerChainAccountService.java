package com.octapoint.core.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.ChainAccount;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.CreateAccountRequest;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.util.List;

@Service
public class CustomerChainAccountService {

    private final CustomerRepository customerRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ChainClient chainClient;
    private final ObjectMapper objectMapper;

    public CustomerChainAccountService(
            CustomerRepository customerRepository,
            OutboxEventRepository outboxEventRepository,
            ChainClient chainClient,
            ObjectMapper objectMapper) {
        this.customerRepository = customerRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.chainClient = chainClient;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public String ensureAccount(String tenantId, String customerId) {
        Customer customer = customerRepository.findByTenantAndExternalCustomerIdForUpdate(tenantId, customerId)
                .orElseThrow(() -> new IllegalStateException(
                        "Customer ledger row not found for tenant=" + tenantId + ", customer=" + customerId));
        if (customer.getSuiAccountId() != null && !customer.getSuiAccountId().isBlank()) {
            return customer.getSuiAccountId();
        }

        AccountBaseline baseline = initialState(customer);
        ChainAccount account = chainClient.createAccount(new CreateAccountRequest(
                tenantId, customerId, baseline.balance(), baseline.nextSequence()));
        customer.setSuiAccountId(account.accountId());
        customerRepository.saveAndFlush(customer);
        return account.accountId();
    }

    private AccountBaseline initialState(Customer customer) {
        List<OutboxEvent> settledEvents = outboxEventRepository
                .findByTenantIdAndCustomerIdAndStatusOrderByChainSeqAsc(
                        customer.getTenantId(), customer.getExternalCustomerId(), "SETTLED");
        BigInteger balance = BigInteger.valueOf(customer.getOnchainBaselinePoints());
        long nextSequence = 0L;

        for (OutboxEvent event : settledEvents) {
            long points = pointsFromPayload(event.getPayload());
            if ("ISSUE".equalsIgnoreCase(event.getEventType())) {
                balance = balance.add(BigInteger.valueOf(points));
            } else if ("REDEEM".equalsIgnoreCase(event.getEventType())
                    || "EXPIRE".equalsIgnoreCase(event.getEventType())) {
                balance = balance.subtract(BigInteger.valueOf(points));
            }
            if (event.getChainSeq() != null) {
                nextSequence = Math.max(nextSequence, Math.addExact(event.getChainSeq(), 1L));
            }
        }

        if (balance.signum() < 0) {
            throw new IllegalStateException("Settled ledger history produced a negative customer balance");
        }
        return new AccountBaseline(balance, nextSequence);
    }

    private long pointsFromPayload(String payload) {
        try {
            long points = objectMapper.readTree(payload).path("points").asLong(0L);
            if (points <= 0) {
                throw new IllegalStateException("Settled outbox event has no positive point amount");
            }
            return points;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read settled event amount", e);
        }
    }

    private record AccountBaseline(BigInteger balance, long nextSequence) {}
}
