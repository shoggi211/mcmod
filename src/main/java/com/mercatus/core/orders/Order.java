package com.mercatus.core.orders;

import java.util.UUID;

/**
 * An escrowed limit order on the order book.
 *
 * <ul>
 *   <li>{@code SELL}: items were extracted from the owner at placement and
 *       are held by the order itself until filled or cancelled.</li>
 *   <li>{@code BUY}: the owner's money (unit × remaining qty) was escrowed at
 *       placement via an ORDER_ESCROW sink; sellers who fill it receive
 *       ORDER_PAYOUT.</li>
 * </ul>
 */
public record Order(
    long id,
    Type type,
    UUID ownerId,
    String itemId,
    long unitPriceCents,
    int qtyTotal,
    int qtyFilled,
    long createdAtEpochMs
) {
    public enum Type { BUY, SELL }

    public Order {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("itemId required");
        }
        if (unitPriceCents <= 0 || qtyTotal <= 0 || qtyFilled < 0 || qtyFilled > qtyTotal) {
            throw new IllegalArgumentException("invalid order quantities");
        }
    }

    public int remaining() {
        return qtyTotal - qtyFilled;
    }

    /** Currency (or item units) currently locked in this order. */
    public long escrowedCents() {
        return unitPriceCents * (long) remaining();
    }

    /** Persistence DTO. */
    public static final class Stored {
        public long id;
        public String type;
        public String owner;
        public String item;
        public long unitPriceCents;
        public int qtyTotal;
        public int qtyFilled;
        public long createdAtEpochMs;
    }
}
