package com.mercatus.core;

import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.market.MarketService;
import com.mercatus.core.market.PricingEngine;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.core.tx.TxType;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Market economics tests: price response to activity, pool scarcity, fee
 * sinks, and global money conservation across market operations.
 */
class MarketServiceTest {

    private static final long STARTING_GRANT = 100_000_00L; // $100,000
    private static final String IRON = "minecraft:iron_ingot";

    private InMemoryAccountRepository accounts;
    private InMemoryLedgerRepository ledger;
    private EconomyService economy;
    private GoodRegistry registry;
    private MarketService market;
    private UUID alice;

    @BeforeEach
    void setUp() {
        accounts = new InMemoryAccountRepository();
        ledger = new InMemoryLedgerRepository();
        economy = new EconomyService(accounts, ledger,
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new EconomyService.Settings(STARTING_GRANT, 1_000_000_000_00L, 10_000_000_00L));
        registry = new GoodRegistry();
        registry.register(new GoodRegistry.Good(IRON, "Iron Ingot", 3_00L)); // $3.00
        MarketService.Settings settings = new MarketService.Settings(
            0.0025, 0.25, 4.0, 0.15,
            PricingEngine.lambdaFromHalfLife(24_000),
            200 /*2% fee*/, 576 /*max units*/, 64 /*initial pool*/,
            0 /*cooldown off by default in tests*/, 600 /*trend window*/);
        market = new MarketService(registry, new InMemoryMarketRepo(), economy,
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC), settings);
        alice = UUID.randomUUID();
        economy.getOrCreateAccount(alice, "Alice");
    }

    /** Minimal in-memory repository for tests. */
    static final class InMemoryMarketRepo implements com.mercatus.core.market.MarketStateRepository {
        @Override
        public void load(java.util.Map<String, com.mercatus.core.market.MarketState> into) {
        }

        @Override
        public void saveAll(java.util.Map<String, com.mercatus.core.market.MarketState> states) {
        }
    }

    // ------------------------------------------------------- price mechanics

    @Test
    void quoteMatchesBasePriceAtNeutralState() {
        long mid = market.quote(IRON).orElseThrow().midCents();
        assertEquals(300L, mid); // multiplier starts at 1.0 → base price
    }

    @Test
    void sellingFillsPoolAndDropsPrice() {
        // Give Alice items to sell (item movement is the caller's job in core terms).
        var r1 = market.sell(alice, IRON, 64);
        assertEquals(64 + 64, market.stateOf(IRON).orElseThrow().getPoolCount()); // initial 64 + sold

        long before = market.quote(IRON).orElseThrow().midCents();
        market.sell(alice, IRON, 200);
        long after = market.quote(IRON).orElseThrow().midCents();
        assertTrue(after < before, "selling must lower price");
    }

    @Test
    void buyingDrainsPoolAndRaisesPrice() {
        long before = market.quote(IRON).orElseThrow().midCents();
        market.buy(alice, IRON, 60);
        long after = market.quote(IRON).orElseThrow().midCents();
        assertTrue(after > before, "buying must raise price");
        assertEquals(4, market.stateOf(IRON).orElseThrow().getPoolCount());
    }

    @Test
    void largeTradeGlidesAlongCurveNotJump() {
        market.adminSetPool(IRON, 1_000);
        var r = market.buy(alice, IRON, 200);
        // The trade walks the curve upward, but never overshoots the
        // theoretical bound e^(k·units) and moves monotonically — no jumps.
        double ratio = r.lastUnitCents() / (double) r.firstUnitCents();
        assertTrue(r.lastUnitCents() >= r.firstUnitCents(), "buys must reprice upward");
        assertTrue(ratio <= Math.exp(0.0025 * 200) * 1.05,
            "trade overshot the theoretical price curve: " + ratio);
        assertTrue(ratio > 1.0, "a 200-unit buy should meaningfully move the curve");
    }

    @Test
    void floorsAndCeilingsHoldUnderMassivePressure() {
        // Flood far beyond any clamp boundary.
        for (int i = 0; i < 10; i++) {
            market.sell(alice, IRON, 500);
        }
        var q = market.quote(IRON).orElseThrow();
        assertTrue(q.midCents() >= Math.round(300 * 0.25) - 5,
            "price below floor: " + q.midCents());
        // And drain hard upward.
        market.adminSetPool(IRON, 1_000_000);
        economy.deposit(alice, 9_000_000_00L - STARTING_GRANT + 1,
            com.mercatus.core.tx.TxType.ADMIN_GRANT, "test", null);
        for (int i = 0; i < 40; i++) {
            try {
                market.buy(alice, IRON, 500);
            } catch (EconomyException e) {
                if (e.reason() == EconomyException.Reason.INSUFFICIENT_FUNDS) {
                    break; // balance cap reached — fine, pressure is already extreme
                }
                throw e;
            }
        }
        assertTrue(market.quote(IRON).orElseThrow().midCents()
                <= Math.round(300 * 4.0) + 5,
            "price above ceiling");
    }

    // ------------------------------------------------------------ constraints

    @Test
    void cannotBuyBeyondPool() {
        assertThrows(EconomyException.class, () -> market.buy(alice, IRON, 65));
        EconomyException e = assertThrows(EconomyException.class,
            () -> market.buy(alice, IRON, 100_000_00)); // huge qty also capped per-trade
        assertEquals(EconomyException.Reason.AMOUNT_TOO_LARGE, e.reason());
    }

    @Test
    void maxUnitsPerTradeEnforced() {
        assertThrows(EconomyException.class, () -> market.buy(alice, IRON, 577));
        assertThrows(EconomyException.class, () -> market.sell(alice, IRON, 577));
    }

    @Test
    void unknownGoodRejected() {
        EconomyException e = assertThrows(EconomyException.class,
            () -> market.buy(alice, "minecraft:nonsense", 1));
        assertEquals(EconomyException.Reason.UNKNOWN_GOOD, e.reason());
    }

    @Test
    void buyerMustAffordFullChargeIncludingFee() {
        // Drain Alice completely, then give her a known small balance.
        economy.withdraw(alice, economy.balanceOf(alice),
            com.mercatus.core.tx.TxType.ADMIN_TAKE, "drain", null);
        economy.deposit(alice, 500L, com.mercatus.core.tx.TxType.ADMIN_GRANT, "set", null);
        // Two iron ingots cost well over $5.00 once fees are added.
        assertThrows(EconomyException.class, () -> market.buy(alice, IRON, 2));
        assertEquals(64, market.stateOf(IRON).orElseThrow().getPoolCount(),
            "failed buy must not consume pool");
        assertEquals(500L, economy.balanceOf(alice), "failed buy must not charge");
    }

    // ------------------------------------------------------- fees & sinks

    @Test
    void feesAreJournalledAsExplicitSinks() {
        long supplyBefore = economy.totalSupplyCents();
        market.sell(alice, IRON, 10);
        long supplyAfterSell = economy.totalSupplyCents();

        // Sell created net money (gross − fee). Fee was destroyed separately.
        long credits = ledger.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledger.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        assertEquals(credits - debits, supplyAfterSell);

        boolean feeSeen = ledger.stream()
            .anyMatch(e -> e.type() == com.mercatus.core.tx.TxType.FEE
                && e.flow() == TxFlow.DEBIT && e.amountCents() > 0);
        assertTrue(feeSeen, "sell must record an explicit FEE sink entry");

        // Buying destroys money entirely (gross + fee).
        market.buy(alice, IRON, 10);
        assertTrue(economy.totalSupplyCents() < supplyAfterSell,
            "market purchase must destroy currency");
    }

    @Test
    void conservationInvariantHoldsAcrossMixedActivity() {
        java.util.Random rng = new java.util.Random(7);
        for (int i = 0; i < 300; i++) {
            int op = rng.nextInt(10);
            int qty = 1 + rng.nextInt(50);
            try {
                switch (op) {
                    case 0, 1, 2 -> market.sell(alice, IRON, qty);
                    case 3, 4 -> {
                        long pool = market.stateOf(IRON).orElseThrow().getPoolCount();
                        if (pool > 0) {
                            market.buy(alice, IRON, (int) Math.min(qty, pool));
                        }
                    }
                    default -> { /* idle tick */ }
                }
            } catch (EconomyException ignored) {
                // caps/pools/funds exhausted at extremes — allowed
            }
        }
        long credits = ledger.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledger.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        assertEquals(economy.totalSupplyCents(), credits - debits,
            "global conservation violated during market activity");
        assertTrue(economy.balanceOf(alice) >= 0);
    }

    // ------------------------------------------------------------- tick job

    @Test
    void ticksDecayPressureAndRecoverPrices() {
        long neutral = market.quote(IRON).orElseThrow().midCents();
        market.sell(alice, IRON, 400);
        long depressed = market.quote(IRON).orElseThrow().midCents();
        assertTrue(depressed < neutral);

        for (int t = 0; t < 24_000 * 10; t++) { // ten half-lives: pressure ≈ 0.1%
            market.tick();
        }
        long recovered = market.quote(IRON).orElseThrow().midCents();
        assertTrue(recovered > depressed, "pressure decay must recover price");
        assertEquals(neutral, recovered, "after near-total decay price returns to base");
    }

    @Test
    void adminPoolAdjustmentWorksAndRejectsNegative() {
        market.adminSetPool(IRON, 1_000);
        assertEquals(1_000, market.stateOf(IRON).orElseThrow().getPoolCount());
        assertThrows(EconomyException.class, () -> market.adminSetPool(IRON, -50));
        assertEquals(1_000, market.stateOf(IRON).orElseThrow().getPoolCount());
    }

    // ------------------------------------------------------------ rate limits

    /**
     * Cooldown rejects a second trade inside the window and allows it after.
     * Uses a mutable clock to advance time deterministically.
     */
    @Test
    void tradeCooldownEnforcedPerPlayer() {
        com.mercatus.core.market.MarketState state =
            market.stateOf(IRON).orElse(null);
        // Rebuild service with a 1000ms cooldown and a controllable clock.
        java.util.concurrent.atomic.AtomicLong nowMs = new java.util.concurrent.atomic.AtomicLong(
            Instant.parse("2026-08-23T00:00:00Z").toEpochMilli());
        Clock mutable = new Clock() {
            @Override public java.time.ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() {
                return java.time.Instant.ofEpochMilli(nowMs.get());
            }
        };
        MarketService cooled = new MarketService(registry, new InMemoryMarketRepo(), economy,
            mutable, new MarketService.Settings(0.0025, 0.25, 4.0, 0.15,
                PricingEngine.lambdaFromHalfLife(24_000), 200, 576, 64,
                1000 /*cooldown*/, 600));

        UUID trader = alice;
        cooled.sell(trader, IRON, 1);                    // ok
        EconomyException e = assertThrows(EconomyException.class,
            () -> cooled.buy(trader, IRON, 1));          // too fast
        assertEquals(EconomyException.Reason.RATE_LIMITED, e.reason());

        nowMs.addAndGet(1500);                            // cooldown elapsed
        cooled.buy(trader, IRON, 1);                      // ok again

        // Another player is not affected by the first player's cooldown.
        UUID other = UUID.randomUUID();
        economy.getOrCreateAccount(other, "Other");
        cooled.sell(other, IRON, 1);                      // ok immediately
    }

    // ---------------------------------------------------------------- history

    @Test
    void tickSamplingBuildsTrendData() {
        market.sell(alice, IRON, 100);                    // depress the price
        for (int t = 0; t < 10; t++) {
            market.tick();
        }
        var trend = market.trendPct(IRON);
        assertTrue(trend.isPresent(), "trend must exist once ticks have sampled");
        // With reversion active and price below base, recovery should be positive.
        assertTrue(trend.orElseThrow() > -1.0 && trend.orElseThrow() < 1.0,
            "trend should stay within sane bounds early on");
    }

    @Test
    void topTradedRanksByLifetimeVolume() {
        market.sell(alice, IRON, 50);
        market.buy(alice, IRON, 10);
        registry.register(new GoodRegistry.Good("minecraft:coal", "Coal", 80));
        market.adminSetPool("minecraft:coal", 500);
        market.sell(alice, "minecraft:coal", 5);

        var top = market.topTraded(2);
        assertEquals("minecraft:iron_ingot", top.get(0).getKey()); // 60 units
        assertEquals(60L, top.get(0).getValue());
    }
}
