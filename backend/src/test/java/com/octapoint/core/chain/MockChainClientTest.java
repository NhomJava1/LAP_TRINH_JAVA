package com.octapoint.core.chain;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockChainClientTest {

    @Test
    void mockChainClientImplementsChainClient() {
        ChainClient client = new MockChainClient();
        assertNotNull(client, "MockChainClient should not be null");
    }

    @Test
    void operationsTrackMockBalanceAndValidateSequenceAndInsufficientRedeem() {
        MockChainClient client = new MockChainClient();
        ChainAccount account = client.createAccount(new CreateAccountRequest("tenant-1", "owner-1", BigInteger.ZERO, 0));
        assertEquals("mock_acc_tenant-1:owner-1", account.accountId());
        assertEquals(BigInteger.ZERO, account.balance());

        ChainTransaction mintTx = client.settleIssue(new ChainSettlementRequest(
                account.accountId(), BigInteger.valueOf(100), 0, "evt-1"));
        assertTrue(mintTx.digest().startsWith("mock_tx_"));

        ChainTransaction redeemTx = client.settleRedeem(new ChainSettlementRequest(
                account.accountId(), BigInteger.valueOf(30), 1, "evt-2"));
        assertTrue(redeemTx.digest().startsWith("mock_tx_"));

        ChainAccount updated = client.getAccount(account.accountId()).orElseThrow();
        assertEquals(BigInteger.valueOf(70), updated.balance());

        assertThrows(IllegalStateException.class, () -> client.settleRedeem(new ChainSettlementRequest(
                account.accountId(), BigInteger.valueOf(100), 2, "evt-3")));
        assertThrows(IllegalStateException.class, () -> client.settleIssue(new ChainSettlementRequest(
                account.accountId(), BigInteger.ONE, 0, "evt-replay")));
        assertFalse(client.getAccount("non-existent").isPresent());
    }
}
