package com.octapoint.core.chain;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/** Test-only in-memory adapter. Production wiring always uses SignerChainClient. */
public class MockChainClient implements ChainClient {
    private final ConcurrentHashMap<String, AccountState> accounts = new ConcurrentHashMap<>();
    private final AtomicReference<BigInteger> totalBalance = new AtomicReference<>(BigInteger.ZERO);
    private volatile boolean enokiConfigured = false;

    @Override
    public ChainAccount createAccount(CreateAccountRequest request) {
        String accountId = "mock_acc_" + request.ownerId();
        AccountState requested = new AccountState(
                request.tenantId(), request.customerId(), request.initialBalance(), request.nextSequence());
        AccountState state = accounts.compute(accountId, (ignored, existing) -> {
            if (existing == null) {
                if (request.initialBalance().signum() > 0) {
                    totalBalance.updateAndGet(b -> b.add(request.initialBalance()));
                }
                return requested;
            }
            if (!existing.equals(requested)) throw new IllegalStateException("Test account baseline changed");
            return existing;
        });
        return new ChainAccount(accountId, state.balance());
    }

    @Override
    public ChainTransaction settleIssue(ChainSettlementRequest request) {
        accounts.compute(request.accountId(), (key, state) -> {
            AccountState current = requireSequence(key, state, request.expectedSequence());
            return new AccountState(current.tenantId(), current.customerId(),
                    current.balance().add(request.amount()), current.sequence() + 1);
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
            return new AccountState(current.tenantId(), current.customerId(),
                    current.balance().subtract(request.amount()), current.sequence() + 1);
        });
        totalBalance.updateAndGet(balance -> balance.subtract(request.amount()).max(BigInteger.ZERO));
        return transaction("mock_tx_", 1_000_000L);
    }

    @Override
    public ChainTransaction settleExpire(ChainSettlementRequest request) {
        return debit(request);
    }

    @Override
    public synchronized ChainBatchSettlementResult settleBatch(List<ChainBatchSettlementItem> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("Batch requires at least one item");
        }
        // Validate all items first so batch acts atomically like a Sui PTB
        ConcurrentHashMap<String, AccountState> staged = new ConcurrentHashMap<>(accounts);
        BigInteger stagedTotal = totalBalance.get();
        List<String> eventIds = new ArrayList<>();
        for (ChainBatchSettlementItem item : items) {
            AccountState current = requireSequence(item.accountId(), staged.get(item.accountId()), item.expectedSequence());
            BigInteger nextBal;
            if ("ISSUE".equalsIgnoreCase(item.action())) {
                nextBal = current.balance().add(item.amount());
                stagedTotal = stagedTotal.add(item.amount());
            } else if ("REDEEM".equalsIgnoreCase(item.action()) || "EXPIRE".equalsIgnoreCase(item.action())) {
                if (current.balance().compareTo(item.amount()) < 0) {
                    throw new IllegalStateException("Insufficient test account balance for " + item.accountId());
                }
                nextBal = current.balance().subtract(item.amount());
                stagedTotal = stagedTotal.subtract(item.amount()).max(BigInteger.ZERO);
            } else {
                throw new IllegalArgumentException("Unsupported batch action: " + item.action());
            }
            staged.put(item.accountId(), new AccountState(
                    current.tenantId(), current.customerId(), nextBal, current.sequence() + 1));
            eventIds.add(item.eventId());
        }
        accounts.clear();
        accounts.putAll(staged);
        totalBalance.set(stagedTotal);
        String digest = "mock_ptb_" + UUID.randomUUID().toString().replace("-", "");
        return new ChainBatchSettlementResult(digest, 1_000_000L * items.size(), items.size(), List.copyOf(eventIds));
    }

    private ChainTransaction debit(ChainSettlementRequest request) {
        accounts.compute(request.accountId(), (key, state) -> {
            AccountState current = requireSequence(key, state, request.expectedSequence());
            if (current.balance().compareTo(request.amount()) < 0) {
                throw new IllegalStateException("Insufficient test account balance for " + key);
            }
            return new AccountState(current.tenantId(), current.customerId(),
                    current.balance().subtract(request.amount()), current.sequence() + 1);
        });
        totalBalance.updateAndGet(balance -> balance.subtract(request.amount()).max(BigInteger.ZERO));
        return transaction("mock_expire_", 1_000_000L);
    }

    @Override
    public BigInteger readTotalChainBalance() {
        return totalBalance.get();
    }

    @Override
    public List<ChainAccountSnapshot> listChainAccounts(String tenantId) {
        List<ChainAccountSnapshot> list = new ArrayList<>();
        accounts.forEach((objectId, state) -> {
            if (tenantId == null || tenantId.isBlank() || tenantId.equals(state.tenantId())) {
                list.add(new ChainAccountSnapshot(
                        objectId, state.tenantId(), state.customerId(),
                        state.balance(), state.sequence(), "mock_package_v2", "mock-testnet"));
            }
        });
        return list;
    }

    @Override
    public ChainTreasurySnapshot readTreasuryStatus() {
        return new ChainTreasurySnapshot(
                "mock-testnet",
                "mock_package_v2",
                "0xmock_signer",
                "5000000000",
                enokiConfigured,
                enokiConfigured ? "ENOKI" : "SIGNER_DIRECT",
                Instant.now().toString());
    }

    @Override
    public ChainTenantPolicyResult provisionTenantPolicy(
            String tenantId, long earnVndPerPoint, long redeemValueVndPerPoint, long maxSingleIssue,
            int expiryDays, long silverThreshold, long goldThreshold,
            int silverMultiplierBps, int goldMultiplierBps) {
        return new ChainTenantPolicyResult(
                tenantId,
                "mock_cap_" + tenantId,
                "mock_policy_" + tenantId,
                "mock_cap_tx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                "mock_pol_tx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                1_200_000L);
    }

    @Override
    public EnokiSponsorResponse sponsorTransaction(EnokiSponsorRequest request) {
        if (!enokiConfigured) {
            throw new SignerChainClient.SignerCallException(503, "Enoki API key is not configured");
        }
        return new EnokiSponsorResponse("mock_enoki_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                request.transactionBlockKindBytes());
    }

    @Override
    public ChainTransaction anchorLedgerHash(String sha256Hex, long entryCount) {
        return transaction("mock_anchor_", 800_000L);
    }

    public Optional<ChainAccount> getAccount(String accountId) {
        return Optional.ofNullable(accounts.get(accountId))
                .map(state -> new ChainAccount(accountId, state.balance()));
    }

    public void putExternalAccountForTest(String accountId, String tenantId, String customerId, BigInteger balance, long sequence) {
        accounts.put(accountId, new AccountState(tenantId, customerId, balance, sequence));
        totalBalance.set(accounts.values().stream().map(AccountState::balance).reduce(BigInteger.ZERO, BigInteger::add));
    }

    public void setEnokiConfigured(boolean configured) {
        this.enokiConfigured = configured;
    }

    private AccountState requireSequence(String accountId, AccountState state, long expectedSequence) {
        if (state == null) throw new IllegalStateException("Unknown test account " + accountId);
        if (state.sequence() != expectedSequence) throw new IllegalStateException("Test account sequence mismatch");
        return state;
    }

    private ChainTransaction transaction(String prefix, long gasMist) {
        return new ChainTransaction(prefix + UUID.randomUUID().toString().replace("-", ""), gasMist);
    }

    private record AccountState(String tenantId, String customerId, BigInteger balance, long sequence) {}
}
