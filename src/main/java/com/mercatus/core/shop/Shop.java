package com.mercatus.core.shop;

import java.util.UUID;

/**
 * A player business: an anchor to a real container in the world that stocks
 * the traded item. Core knows positions and ids only — no Minecraft types.
 *
 * Mode semantics:
 * <ul>
 *   <li>{@code BUY} — the shop buys from players (owner receives goods,
 *       players receive payment from the owner's balance).</li>
 *   <li>{@code SELL} — the shop sells its stock to players (owner receives
 *       revenue).</li>
 * </ul>
 */
public record Shop(
    long id,
    UUID ownerId,
    String dimensionKey,
    long x, long y, long z,
    TradeMode mode,
    String itemId,
    long unitPriceCents,
    long createdAtEpochMs
) {
    public enum TradeMode { BUY, SELL }

    public Shop {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("shop itemId required");
        }
        if (unitPriceCents <= 0) {
            throw new IllegalArgumentException("unit price must be positive");
        }
    }

    public double distanceSquared(long px, long py, long pz) {
        double dx = x - px, dy = y - py, dz = z - pz;
        return dx * dx + dy * dy + dz * dz;
    }

    /** Persistence DTO decoupled from the record's evolution. */
    public static final class Stored {
        public long id;
        public String owner;
        public String dimension;
        public long x, y, z;
        public String mode;
        public String item;
        public long unitPriceCents;
        public long createdAtEpochMs;
    }
}
