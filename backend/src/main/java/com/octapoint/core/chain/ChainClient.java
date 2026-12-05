package com.octapoint.core.chain;

import java.math.BigInteger;
import java.util.List;

public interface ChainClient {

    ChainAccount createAccount(CreateAccountRequest request);

    ChainTransaction settleIssue(ChainSettlementRequest request);

    ChainTransaction settleRedeem(ChainSettlementRequest request);

    ChainTransaction settleExpire(ChainSettlementRequest request);

    ChainBatchSettlementResult settleBatch(List<ChainBatchSettlementItem> items);

    BigInteger readTotalChainBalance();

    List<ChainAccountSnapshot> listChainAccounts(String tenantId);

    ChainTreasurySnapshot readTreasuryStatus();

    ChainTenantPolicyResult provisionTenantPolicy(
            String tenantId,
            long earnVndPerPoint,
            long redeemValueVndPerPoint,
            long maxSingleIssue,
            int expiryDays,
            long silverThreshold,
            long goldThreshold,
            int silverMultiplierBps,
            int goldMultiplierBps);

    EnokiSponsorResponse sponsorTransaction(EnokiSponsorRequest request);

    ChainTransaction anchorLedgerHash(String sha256Hex, long entryCount);

}
