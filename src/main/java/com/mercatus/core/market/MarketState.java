package com.mercatus.core.market;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-good runtime market state. All fields are plain data so the whole map
 * serializes trivially; the pricing math lives in {@link PricingEngine}.
 *
 * Two layers per good:
 * <ul>
 *   <li><b>Pool</b> — real units available for buyers. Selling fills it,
 *       buying drains it. Hard scarcity constraint.</li>
 *   <li><b>Pressure (netStock)</b> — cumulative sold-minus-bought units that
 *       drives price via exp(k·S) and decays toward equilibrium each tick
 *       (represents consumption/regeneration outside the market).</li>
 * </ul>
 */
public class MarketState {

    /** Ring-buffer capacity for tick-sampled prices (diagnostic only). */
    public static final int HISTORY_CAPACITY = 256;

    private String goodId;
    /** Cumulative sold-to-market minus bought-from-market units (price driver). */
    private double netStock;
    /** Smoothed effective multiplier, starts neutral. */
    private double smoothedMultiplier = 1.0;
    /** Units currently purchasable from the market pool. */
    private long poolCount;
    /** Lifetime counters for statistics (units). */
    private long volumeSoldUnits;
    private long volumeBoughtUnits;
    /** Last time this state changed (epoch ms), for diagnostics. */
    private long lastUpdatedEpochMs;

    /** Tick-sampled price history (in-memory, not persisted). */
    private final transient PriceHistory history = new PriceHistory(HISTORY_CAPACITY);

    public MarketState() {
    }

    public MarketState(String goodId, long nowEpochMs) {
        this.goodId = goodId;
        this.lastUpdatedEpochMs = nowEpochMs;
    }

    /** Moves pressure by one unit (+1 sold / −1 bought); called per traded unit. */
    void advancePressure(int dir) {
        netStock += dir;
    }

    /**
     * Records a completed trade's counters. Pressure was already advanced
     * per-unit by {@link #advancePressure(int)}; this only settles pool,
     * volumes, the final EMA value and timestamp.
     */
    void finalizeTrade(boolean wasSale, long units, double newSmoothedMultiplier, long nowEpochMs) {
        if (wasSale) {
            poolCount += units;
            volumeSoldUnits += units;
        } else {
            poolCount -= units;
            volumeBoughtUnits += units;
        }
        this.smoothedMultiplier = newSmoothedMultiplier;
        lastUpdatedEpochMs = nowEpochMs;
    }

    /** Package-private EMA write used inside the trade loop. */
    void setSmoothedInternal(double v) {
        this.smoothedMultiplier = v;
    }

    /** Admin liquidity adjustment (item-side only, no money involved). */
    void adminAdjustPool(long delta, long nowEpochMs) {
        long next = poolCount + delta;
        if (next < 0) {
            next = 0;
        }
        poolCount = next;
        lastUpdatedEpochMs = nowEpochMs;
    }

    void applyTick(double lambda, double alpha, double elasticity,
                   double floorMult, double ceilMult) {
        netStock = PricingEngine.decayedStock(netStock, lambda);
        double target = PricingEngine.clampedMultiplier(
            PricingEngine.rawMultiplier(netStock, elasticity), floorMult, ceilMult);
        smoothedMultiplier = PricingEngine.nextSmoothed(smoothedMultiplier, target, alpha);
    }

    /** Records one tick-sampled price point (called by MarketService). */
    void recordTickSample(long tickSeq, long midCents) {
        history.add(tickSeq, midCents);
    }

    public PriceHistory history() {
        return history;
    }

    // ------------------------------------------------------------- accessors

    public String getGoodId() {
        return goodId;
    }

    public double getNetStock() {
        return netStock;
    }

    public double getSmoothedMultiplier() {
        return smoothedMultiplier;
    }

    public long getPoolCount() {
        return poolCount;
    }

    public long getVolumeSoldUnits() {
        return volumeSoldUnits;
    }

    public long getVolumeBoughtUnits() {
        return volumeBoughtUnits;
    }

    public long getLastUpdatedEpochMs() {
        return lastUpdatedEpochMs;
    }

    // --------------------------------------------------- persistence support

    public record Snapshot(String goodId, double netStock, double smoothedMultiplier,
                           long poolCount, long volumeSoldUnits, long volumeBoughtUnits,
                           long lastUpdatedEpochMs) {
    }

    public Snapshot snapshot() {
        return new Snapshot(goodId, netStock, smoothedMultiplier, poolCount,
            volumeSoldUnits, volumeBoughtUnits, lastUpdatedEpochMs);
    }

    public void restore(Snapshot s) {
        this.goodId = s.goodId();
        this.netStock = s.netStock();
        this.smoothedMultiplier = s.smoothedMultiplier();
        this.poolCount = Math.max(0, s.poolCount());
        this.volumeSoldUnits = s.volumeSoldUnits();
        this.volumeBoughtUnits = s.volumeBoughtUnits();
        this.lastUpdatedEpochMs = s.lastUpdatedEpochMs();
    }

    /** Convenience: serialize the full market as a map of snapshots. */
    public static Map<String, Snapshot> snapshotAll(Map<String, MarketState> states) {
        Map<String, Snapshot> out = new LinkedHashMap<>();
        states.forEach((k, v) -> out.put(k, v.snapshot()));
        return out;
    }
}
