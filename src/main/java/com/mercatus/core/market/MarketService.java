package com.mercatus.core.market;

import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.TxType;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Authoritative market operations. Like {@link EconomyService}, all methods
 * are synchronized: on a live server everything runs on the main thread, and
 * the monitor guarantees consistency even if a future caller is async.
 *
 * <p>Execution model (see ECONOMY_MODEL.md): every traded unit moves the
 * pressure S by one and takes one EMA step toward the new clamped target
 * multiplier before its unit price is read. Quotes therefore equal execution
 * prices at trade time — there is no lag between display and settlement for
 * the first unit, and large trades glide along the curve instead of jumping,
 * which inherently dampens order-book-style manipulation.</p>
 *
 * <p>Money flows (all journalled):
 * <ul>
 *   <li>Sell: player receives gross−fee (created as MARKET_SALE);
 *       fee destroyed as FEE.</li>
 *   <li>Buy: player pays gross+fee; gross destroyed as MARKET_PURCHASE,
 *       fee destroyed as FEE.</li>
 * </ul>
 */
public final class MarketService {

    /** Tunables injected from config; swapped atomically on reload. */
    public record Settings(
        double elasticity,
        double floorMult,
        double ceilMult,
        double smoothingAlpha,
        double reversionLambda,
        int feeBasisPoints,
        int maxUnitsPerTrade,
        long initialPoolUnits,
        long cooldownMillis,
        long trendWindowTicks
    ) {
        public Settings {
            if (floorMult <= 0 || ceilMult <= floorMult) {
                throw new IllegalArgumentException("require 0 < floor < ceil");
            }
            if (smoothingAlpha <= 0 || smoothingAlpha > 1) {
                throw new IllegalArgumentException("alpha in (0,1]");
            }
            if (cooldownMillis < 0) {
                cooldownMillis = 0;
            }
        }
    }

    /** Indicative quote for one unit at the current state (no mutation). */
    public record Quote(String goodId, long midCents, long buyUnitCents,
                        long sellUnitCents, long poolCount) {
    }

    /** Result of an executed trade. */
    public record TradeReceipt(String goodId, int units, long grossCents, long feeCents,
                               long playerTotalCents, long firstUnitCents, long lastUnitCents) {
    }

    private final GoodRegistry registry;
    private final MarketStateRepository repository;
    private final EconomyService economy;
    private final Clock clock;
    private volatile Settings settings;
    private final Map<String, MarketState> states = new LinkedHashMap<>();
    /** Per-player anti-spam cooldowns (last trade epoch ms). */
    private final Map<java.util.UUID, Long> lastTradeAt = new java.util.HashMap<>();
    /** Monotonic market tick counter; keys the price history ring buffers. */
    private long tickSeq = 0;
    /** Rolling per-minute traded-units buckets (last hour). */
    private final long[] volumeBuckets = new long[60];
    private long currentMinuteStart = Long.MIN_VALUE;

    private void ageVolumeBuckets() {
        long minute = clock.millis() / 60_000L;
        if (currentMinuteStart == Long.MIN_VALUE) {
            currentMinuteStart = minute;
            return;
        }
        // Rotate forward only; backwards clock steps must not extend the
        // window. (Fixed clocks, as in the sims, simply never age — the
        // hourly metric then degenerates to lifetime volume by design.)
        if (minute > currentMinuteStart) {
            long shift = Math.min(minute - currentMinuteStart, volumeBuckets.length);
            for (long s = 0; s < shift; s++) {
                System.arraycopy(volumeBuckets, 1, volumeBuckets, 0, volumeBuckets.length - 1);
                volumeBuckets[volumeBuckets.length - 1] = 0;
            }
            currentMinuteStart = minute;
        }
    }

    private void noteVolume(long units) {
        ageVolumeBuckets();
        volumeBuckets[volumeBuckets.length - 1] += units;
    }

    /** Market activity: units traded in roughly the last hour. Read-only. */
    public synchronized long unitsTradedLastHour() {
        ageVolumeBuckets();
        long sum = 0;
        for (long v : volumeBuckets) {
            sum += v;
        }
        return sum;
    }

    public MarketService(GoodRegistry registry, MarketStateRepository repository,
                         EconomyService economy, Clock clock, Settings settings) {
        this.registry = registry;
        this.repository = repository;
        this.economy = economy;
        this.clock = clock;
        this.settings = settings;
        repository.load(states);
    }

    // ---------------------------------------------------------------- config

    public Settings settings() {
        return settings;
    }

    public void updateSettings(Settings s) {
        this.settings = s;
    }

    public GoodRegistry registry() {
        return registry;
    }

    // ------------------------------------------------------------- accessors

    /** Reserved region key for the default worldwide market. */
    public static final String GLOBAL = "global";

    static String key(String region, String goodId) {
        return region + "|" + goodId;
    }

    public synchronized Optional<MarketState> stateOf(String goodId) {
        return stateOf(GLOBAL, goodId);
    }

    public synchronized Optional<MarketState> stateOf(String region, String goodId) {
        return Optional.ofNullable(states.get(key(region, goodId)));
    }

    public synchronized Map<String, MarketState> statesView() {
        return new LinkedHashMap<>(states);
    }

    /** Current one-unit quote without mutating anything (global market). */
    public synchronized Optional<Quote> quote(String goodId) {
        return quote(GLOBAL, goodId);
    }

    /** Current one-unit quote in a specific region. */
    public synchronized Optional<Quote> quote(String region, String goodId) {
        GoodRegistry.Good good = registry.find(goodId).orElse(null);
        if (good == null) {
            return Optional.empty();
        }
        MarketState st = stateFor(region, good);
        long mid = unitPrice(st, 0);
        long fee = feeOn(mid);
        return Optional.of(new Quote(goodId, mid, mid + fee, Math.max(1, mid - fee),
            st.getPoolCount()));
    }

    /**
     * Player sells {@code units} of a good to the market.
     * Items must already be removed from the player's inventory by the
     * caller AFTER this call succeeds (single-threaded contract).
     */
    public synchronized TradeReceipt sell(java.util.UUID playerId, String goodId, int units) {
        return sell(playerId, GLOBAL, goodId, units);
    }

    /** Region-aware variant: trades against {@code region}'s book and pool. */
    public synchronized TradeReceipt sell(java.util.UUID playerId, String region,
                                          String goodId, int units) {
        requireCreationRegion(region);
        checkCooldown(playerId);
        GoodRegistry.Good good = requireGood(goodId);
        validateUnits(units);
        MarketState st = stateFor(region, good);

        long gross = 0, fees = 0, first = 0, last = 0;
        for (int i = 0; i < units; i++) {
            long unit = stepPrice(st, +1);
            if (i == 0) {
                first = unit;
            }
            last = unit;
            gross += unit;
            fees += feeOn(unit);
        }
        long net = gross - fees;

        economy.deposit(playerId, net, TxType.MARKET_SALE,
            "market sale " + goodId + " x" + units, null);
        economy.withdraw(playerId, fees, TxType.FEE, "market fee sell " + goodId, null);

        st.finalizeTrade(true, units, st.getSmoothedMultiplier(), now());
        markTraded(playerId);
        noteVolume(units);
        persist();
        return new TradeReceipt(goodId, units, gross, fees, net, first, last);
    }

    /**
     * Player buys {@code units} of a good from the market pool.
     * Funds are validated and charged here; the caller gives items after
     * success (and removes them again if that could somehow fail — it cannot
     * on the server thread after a space pre-check).
     */
    public synchronized TradeReceipt buy(java.util.UUID playerId, String goodId, int units) {
        return buy(playerId, GLOBAL, goodId, units);
    }

    /** Region-aware variant: trades against {@code region}'s book and pool. */
    public synchronized TradeReceipt buy(java.util.UUID playerId, String region,
                                         String goodId, int units) {
        requireCreationRegion(region);
        checkCooldown(playerId);
        GoodRegistry.Good good = requireGood(goodId);
        validateUnits(units);
        MarketState st = stateFor(region, good);

        if (st.getPoolCount() < units) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_POOL,
                goodId + ": pool has " + st.getPoolCount() + ", requested " + units);
        }
        // Pre-validate affordability across BOTH legs before any mutation,
        // using an exact sequential simulation (no state touched).
        double simS = st.getNetStock();
        double simM = st.getSmoothedMultiplier();
        Settings cfg = settings;
        GoodRegistry.Good g = good;
        long projectedGross = 0, projectedFees = 0;
        for (int i = 0; i < units; i++) {
            simS -= 1;
            double target = PricingEngine.clampedMultiplier(
                PricingEngine.rawMultiplier(simS, cfg.elasticity()),
                cfg.floorMult(), cfg.ceilMult());
            simM = PricingEngine.nextSmoothed(simM, target, cfg.smoothingAlpha());
            long unit = PricingEngine.priceCents(g.basePriceCents(), simM);
            projectedGross += unit;
            projectedFees += feeOn(unit);
        }
        long available = economy.balanceOf(playerId);
        long required = projectedGross + projectedFees;
        if (available < required) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "need " + required + ", have " + available);
        }

        long gross = 0, fees = 0, first = 0, last = 0;
        for (int i = 0; i < units; i++) {
            long unit = stepPrice(st, -1);
            if (i == 0) {
                first = unit;
            }
            last = unit;
            gross += unit;
            fees += feeOn(unit);
        }

        economy.withdraw(playerId, gross, TxType.MARKET_PURCHASE,
            "market purchase " + goodId + " x" + units, null);
        economy.withdraw(playerId, fees, TxType.FEE, "market fee buy " + goodId, null);

        st.finalizeTrade(false, units, st.getSmoothedMultiplier(), now());
        markTraded(playerId);
        noteVolume(units);
        persist();
        return new TradeReceipt(goodId, units, gross, fees, gross + fees, first, last);
    }

    /** One market tick: pressure decay + one smoothing step + price sampling. */
    public synchronized void tick() {
        Settings s = settings;
        tickSeq++;
        for (MarketState st : states.values()) {
            st.applyTick(s.reversionLambda(), s.smoothingAlpha(), s.elasticity(),
                s.floorMult(), s.ceilMult());
            GoodRegistry.Good good = registry.find(st.getGoodId()).orElse(null);
            if (good != null) {
                st.recordTickSample(tickSeq,
                    PricingEngine.priceCents(good.basePriceCents(), st.getSmoothedMultiplier()));
            }
        }
    }

    /**
     * Trend (% change) over the configured tick window, or empty until
     * enough history exists.
     */
    public synchronized Optional<Double> trendPct(String goodId) {
        return trendPct(GLOBAL, goodId);
    }

    /** Trend (% change) in a specific region. */
    public synchronized Optional<Double> trendPct(String region, String goodId) {
        MarketState st = states.get(key(region, goodId));
        if (st == null) {
            return Optional.empty();
        }
        return st.history().changePct(settings.trendWindowTicks(), tickSeq);
    }

    /** Lifetime traded units per good, highest first (global aggregate). */
    public synchronized java.util.List<Map.Entry<String, Long>> topTraded(int limit) {
        Map<String, Long> summed = new LinkedHashMap<>();
        for (Map.Entry<String, MarketState> en : states.entrySet()) {
            String goodId = en.getValue().getGoodId();
            long vol = en.getValue().getVolumeSoldUnits() + en.getValue().getVolumeBoughtUnits();
            summed.merge(goodId, vol, Long::sum);
        }
        java.util.List<Map.Entry<String, Long>> list = new java.util.ArrayList<>(summed.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        return list.subList(0, Math.min(limit, list.size()));
    }

    /** Regional variant: volumes within one region only. */
    public synchronized java.util.List<Map.Entry<String, Long>> topTraded(String region,
                                                                          int limit) {
        String prefix = key(region, "");
        return states.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .sorted((a, b) -> Long.compare(
                b.getValue().getVolumeSoldUnits() + b.getValue().getVolumeBoughtUnits(),
                a.getValue().getVolumeSoldUnits() + a.getValue().getVolumeBoughtUnits()))
            .limit(limit)
            .map(e -> Map.entry(e.getValue().getGoodId(),
                e.getValue().getVolumeSoldUnits() + e.getValue().getVolumeBoughtUnits()))
            .toList();
    }

    /** Admin tool: directly set pool liquidity (item-side only, global). */
    public synchronized void adminSetPool(String goodId, long newCount) {
        adminSetPool(GLOBAL, goodId, newCount);
    }

    public synchronized void adminSetPool(String region, String goodId, long newCount) {
        GoodRegistry.Good good = requireGood(goodId);
        if (newCount < 0) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, "negative pool");
        }
        MarketState st = stateFor(region, good);
        st.adminAdjustPool(newCount - st.getPoolCount(), now());
        persist();
    }

    public synchronized void flush() {
        repository.saveAll(states);
    }

    // -------------------------------------------------------------- internals

    /**
     * Advances S by dir (+1 sold / −1 bought), applies one per-unit EMA step,
     * returns the resulting unit price in cents. Mutates pressure and the
     * multiplier but NOT counters/pool — those settle once per trade via
     * {@code finalizeTrade}.
     */
    private long stepPrice(MarketState st, int dir) {
        Settings s = settings;
        st.advancePressure(dir);
        double target = PricingEngine.clampedMultiplier(
            PricingEngine.rawMultiplier(st.getNetStock(), s.elasticity()),
            s.floorMult(), s.ceilMult());
        double mEff = PricingEngine.nextSmoothed(st.getSmoothedMultiplier(), target,
            s.smoothingAlpha());
        st.setSmoothedInternal(mEff);
        GoodRegistry.Good good = registry.find(st.getGoodId()).orElseThrow();
        return PricingEngine.priceCents(good.basePriceCents(), mEff);
    }

    private long unitPrice(MarketState st, int directionHintUnused) {
        GoodRegistry.Good good = registry.find(st.getGoodId()).orElseThrow();
        return PricingEngine.priceCents(good.basePriceCents(), st.getSmoothedMultiplier());
    }

    private long feeOn(long cents) {
        return cents * settings.feeBasisPoints() / 10_000L;
    }

    private void validateUnits(int units) {
        if (units <= 0) {
            throw new EconomyException(EconomyException.Reason.NON_POSITIVE_AMOUNT, "units");
        }
        if (units > settings.maxUnitsPerTrade()) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE,
                "max " + settings.maxUnitsPerTrade() + " units per trade");
        }
    }

    private GoodRegistry.Good requireGood(String goodId) {
        return registry.find(goodId)
            .orElseThrow(() -> new EconomyException(EconomyException.Reason.UNKNOWN_GOOD, goodId));
    }

    /** Rejects trades inside the per-player cooldown; records successful ones. */
    private void checkCooldown(java.util.UUID playerId) {
        long cooldown = settings.cooldownMillis();
        if (cooldown <= 0) {
            return;
        }
        Long last = lastTradeAt.get(playerId);
        if (last != null && now() - last < cooldown) {
            throw new EconomyException(EconomyException.Reason.RATE_LIMITED,
                "wait " + (cooldown - (now() - last)) + "ms between market trades");
        }
    }

    private void markTraded(java.util.UUID playerId) {
        if (lastTradeAt.size() > 4096) {
            // Lazy cleanup: drop entries older than the current cooldown.
            long cutoff = now() - settings.cooldownMillis();
            lastTradeAt.values().removeIf(t -> t < cutoff);
            if (lastTradeAt.size() > 4096) {
                lastTradeAt.clear(); // pathological case; cooldowns rebuild naturally
            }
        }
        lastTradeAt.put(playerId, now());
    }

    private MarketState stateFor(String region, GoodRegistry.Good good) {
        return states.computeIfAbsent(key(region, good.id()),
            id -> {
                MarketState created = new MarketState(good.id(), now());
                created.adminAdjustPool(settings.initialPoolUnits(), now());
                return created;
            });
    }

    /** Regions must be non-blank; 'global' is the default book. */
    private void requireCreationRegion(String region) {
        if (region == null || region.isBlank()) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, "blank region");
        }
    }

    // MarketState mutators used by the trade loop are package-private on the state itself.

    private void persist() {
        repository.saveAll(states);
    }

    private long now() {
        return clock.millis();
    }
}

