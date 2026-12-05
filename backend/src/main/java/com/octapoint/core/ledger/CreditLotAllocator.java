package com.octapoint.core.ledger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Deterministically allocates a redemption across the customer's spendable point lots. */
public final class CreditLotAllocator {

    private static final Comparator<LotBalance> LOT_ORDER = Comparator
            .comparing(LotBalance::expiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(LotBalance::issuedAt)
            .thenComparing(LotBalance::lotId);

    public List<Allocation> allocate(List<LotBalance> lots, long points, Instant now) {
        Objects.requireNonNull(lots, "lots must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (points <= 0) {
            throw new IllegalArgumentException("Redemption points must be positive");
        }

        List<LotBalance> orderedLots = lots.stream()
                .peek(lot -> {
                    Objects.requireNonNull(lot, "lot must not be null");
                    if (lot.lotId() == null || lot.lotId().isBlank() || lot.remainingPoints() < 0) {
                        throw new IllegalArgumentException("Lot id must be present and remaining points cannot be negative");
                    }
                    Objects.requireNonNull(lot.issuedAt(), "lot issue time must not be null");
                })
                .filter(lot -> lot.remainingPoints() > 0)
                .filter(lot -> lot.expiresAt() == null || lot.expiresAt().isAfter(now))
                .sorted(LOT_ORDER)
                .toList();

        long remaining = points;
        List<Allocation> allocations = new ArrayList<>();
        for (LotBalance lot : orderedLots) {
            long allocated = Math.min(remaining, lot.remainingPoints());
            if (allocated > 0) {
                allocations.add(new Allocation(lot.lotId(), allocated));
                remaining -= allocated;
            }
            if (remaining == 0) {
                return List.copyOf(allocations);
            }
        }

        throw new IllegalArgumentException("Insufficient unexpired point lots");
    }

    public record LotBalance(String lotId, long remainingPoints, Instant expiresAt, Instant issuedAt) {
    }

    public record Allocation(String lotId, long points) {
    }
}
