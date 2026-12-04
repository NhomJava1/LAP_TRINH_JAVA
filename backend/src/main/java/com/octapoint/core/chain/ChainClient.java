package com.octapoint.core.chain;

import java.math.BigInteger;

public interface ChainClient {

    ChainAccount createAccount(CreateAccountRequest request);

    ChainTransaction settleIssue(ChainSettlementRequest request);

    ChainTransaction settleRedeem(ChainSettlementRequest request);

    BigInteger readTotalChainBalance();

    ChainTransaction anchorLedgerHash(String sha256Hex, long entryCount);

}
