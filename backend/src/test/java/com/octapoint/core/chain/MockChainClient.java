package com.octapoint.core.chain;

import java.math.BigInteger;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/** Test-only in-memory adapter. Production wiring always uses SignerChainClient. */
public class MockChainClient implements ChainClient {
    private final ConcurrentHashMap<String, AccountState> accounts = new ConcurrentHashMap<>();
    private final AtomicReference<BigInteger> totalBalance = new AtomicReference<>(BigInteger.ZERO);

    @Override
    public ChainAccount createAccount(CreateAccountRequest request) {
        String accountId = "mock_acc_" + request.ownerId();
        AccountState requested = new AccountState(request.initialBalance(), request.nextSequence());
        AccountState state = accounts.compute(accountId, (ignored, existing) -> {
            if (existing == null) return requested;
            if (!existing.equals(requested)) throw new IllegalStateException("Test account baseline changed");
            return existing;
        });
        return new ChainAccount(accountId, state.balance());
    }

    @Override
    public ChainTransaction settleIssue(ChainSettlementRequest request) {
        accounts.compute(request.accountId(), (key, state) -> {
            AccountState current = requireSequence(key, state, request.expectedSequence());
            return new AccountState(current.balance().add(request.amount()), current.sequence() + 1);
        });
        totalBalance.updateAndGet(balance -> balance.add(request.amount()));
        return transaction("mock_tx_", 1_000_000L);
    }

    @Override
    public ChainTransaction settleRedeem(ChainSettlementRequest request) {
        accounts.compute(request.accountId(), (key, state) -> {
            AccountState current = requireSequence(key, state, request.expectedSequence());
            if (current.balance().compareTo(request.amount()) < 0) {
                throw new IllegalStateException("Insufficient test account balance for " + key);
            }
            return new AccountState(current.balance().subtract(request.amount()), current.sequence() + 1);
        });
        totalBalance.updateAndGet(balance -> balance.subtract(request.amount()).max(BigInteger.ZERO));
        return transaction("mock_tx_", 1_000_000L);
    }

    @Override
    public BigInteger readTotalChainBalance() {
        return totalBalance.get();
    }

    @Override
    public ChainTransaction anchorLedgerHash(String sha256Hex, long entryCount) {
        return transaction("mock_anchor_", 800_000L);
    }

    public Optional<ChainAccount> getAccount(String accountId) {
        return Optional.ofNullable(accounts.get(accountId))
                .map(state -> new ChainAccount(accountId, state.balance()));
    }

    private AccountState requireSequence(String accountId, AccountState state, long expectedSequence) {
        if (state == null) throw new IllegalStateException("Unknown test account " + accountId);
        if (state.sequence() != expectedSequence) throw new IllegalStateException("Test account sequence mismatch");
        return state;
    }

    private ChainTransaction transaction(String prefix, long gasMist) {
        return new ChainTransaction(prefix + UUID.randomUUID().toString().replace("-", ""), gasMist);
    }

    private record AccountState(BigInteger balance, long sequence) {}
}
