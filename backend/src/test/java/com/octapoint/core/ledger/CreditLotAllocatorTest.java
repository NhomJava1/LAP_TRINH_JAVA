package com.octapoint.core.ledger;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CreditLotAllocatorTest {

    private final CreditLotAllocator allocator = new CreditLotAllocator();
    private final Instant now = Instant.parse("2026-12-04T00:00:00Z");

    @Test
    void allocatesOnlyUnexpiredPointsBySoonestExpiryThenIssueTime() {
        List<CreditLotAllocator.LotBalance> lots = List.of(
                new CreditLotAllocator.LotBalance("older-expiry", 50, now.plusSeconds(86_400), now.minusSeconds(20)),
                new CreditLotAllocator.LotBalance("soonest-expiry", 30, now.plusSeconds(3_600), now.minusSeconds(10)),
                new CreditLotAllocator.LotBalance("already-expired", 500, now, now.minusSeconds(30)),
                new CreditLotAllocator.LotBalance("non-expiring", 25, null, now.minusSeconds(40)));

        assertEquals(List.of(
                new CreditLotAllocator.Allocation("soonest-expiry", 30),
                new CreditLotAllocator.Allocation("older-expiry", 20)),
                allocator.allocate(lots, 50, now));
    }

    @Test
    void usesIssueTimeAndStableIdToBreakEqualExpiryTies() {
        Instant expiry = now.plusSeconds(86_400);
        List<CreditLotAllocator.LotBalance> lots = List.of(
                new CreditLotAllocator.LotBalance("newer", 10, expiry, now.minusSeconds(10)),
                new CreditLotAllocator.LotBalance("z-oldest", 10, expiry, now.minusSeconds(20)),
                new CreditLotAllocator.LotBalance("a-oldest", 10, expiry, now.minusSeconds(20)));

        assertEquals(List.of(
                new CreditLotAllocator.Allocation("a-oldest", 10),
                new CreditLotAllocator.Allocation("z-oldest", 5)),
                allocator.allocate(lots, 15, now));
    }

    @Test
    void rejectsRedemptionWhenSpendableLotsCannotCoverIt() {
        List<CreditLotAllocator.LotBalance> lots = List.of(
                new CreditLotAllocator.LotBalance("expired", 100, now.minusSeconds(1), now.minusSeconds(20)),
                new CreditLotAllocator.LotBalance("valid", 9, now.plusSeconds(60), now.minusSeconds(10)));

        assertThrows(IllegalArgumentException.class, () -> allocator.allocate(lots, 10, now));
    }

    @Test
    void rejectsNonPositiveRedemptionAndInvalidLotBalances() {
        assertThrows(IllegalArgumentException.class, () -> allocator.allocate(List.of(), 0, now));
        assertThrows(IllegalArgumentException.class, () -> allocator.allocate(List.of(
                new CreditLotAllocator.LotBalance("invalid", -1, now.plusSeconds(60), now)), 1, now));
    }
}
