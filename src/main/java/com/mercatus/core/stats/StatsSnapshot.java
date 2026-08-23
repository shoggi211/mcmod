package com.mercatus.core.stats;

/**
 * One periodic economy snapshot. Samples are taken on a fixed cadence and
 * kept in a bounded ring; rates are derived by comparing snapshots across a
 * window. All money figures in minor units.
 */
public record StatsSnapshot(
    long seq,
    long epochMs,
    long supplyCents,
    long createdTotalCents,
    long destroyedTotalCents,
    long transactionsLastHour,
    long marketUnitsLastHour
) {
    /** Persistence DTO. */
    public static final class Stored {
        public long seq;
        public long epochMs;
        public long supply;
        public long created;
        public long destroyed;
        public long txLastHour;
        public long marketUnitsLastHour;
    }

    /** Per-minute deltas between two snapshots (null-safe for single sample). */
    public record Rate(long perMinuteCreated, long perMinuteDestroyed, double minutesElapsed) { }
}
