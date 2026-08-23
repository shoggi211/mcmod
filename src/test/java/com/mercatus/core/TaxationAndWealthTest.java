package com.mercatus.core;

import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.shop.Shop;
import com.mercatus.core.shop.ShopService;
import com.mercatus.core.tx.TxType;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 5 economics: payment taxes, wealth taxes, shop licenses, wealth
 * snapshots, activity counters, and supply trend sampling.
 */
class TaxationAndWealthTest {

    private InMemoryAccountRepository accounts;
    private InMemoryLedgerRepository ledger;
    private EconomyService economy;
    private UUID alice;
    private UUID bob;

    /** Mutable clock for testing interval logic deterministically. */
    static final class MutableClock extends Clock {
        private final AtomicLong millis;
        MutableClock(long start) { this.millis = new AtomicLong(start); }
        void advance(long ms) { millis.addAndGet(ms); }
        void advanceMinutes(long m) { advance(m * 60_000L); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis.get()); }
    }

    private EconomyService service(int payTaxBps, long freeThresholdMajor) {
        return new EconomyService(accounts, ledger, new MutableClock(0),
            new EconomyService.Settings(10_000_00L, 1_000_000_000_00L, 10_000_000_00L,
                payTaxBps, freeThresholdMajor * 100L));
    }

    @BeforeEach
    void setUp() {
        accounts = new InMemoryAccountRepository();
        ledger = new InMemoryLedgerRepository();
        economy = service(0, 0);
        alice = UUID.randomUUID();
        bob = UUID.randomUUID();
        economy.getOrCreateAccount(alice, "Alice");
        economy.getOrCreateAccount(bob, "Bob");
    }

    // ------------------------------------------------------------ payment tax

    @Test
    void paymentTaxDeductedFromRecipient() {
        EconomyService taxed = service(100 /*1%*/, 0);
        taxed.transfer(alice, bob, 1_000L, TxType.PAYMENT, "taxed", null);
        assertEquals(10_000_00L - 1_000L, taxed.balanceOf(alice), "payer pays gross");
        assertEquals(10_000_00L + 990L, taxed.balanceOf(bob), "recipient bears the tax");
        assertEquals(10L, taxed.destroyedByType().get(TxType.TAX), "1% of $10.00");
    }

    @Test
    void smallPaymentsBelowThresholdAreTaxFree() {
        EconomyService taxed = service(100, 20 /*free up to $20*/);
        taxed.transfer(alice, bob, 2_000L, TxType.PAYMENT, "small", null);
        assertEquals(10_000_00L + 2_000L, taxed.balanceOf(bob), "no tax below threshold");
        assertTrue(taxed.destroyedByType().getOrDefault(TxType.TAX, 0L) == 0);
    }

    @Test
    void paymentTaxRoundsDownAndConservationHolds() {
        EconomyService taxed = service(333, 0); // awkward rate
        long before = taxed.totalSupplyCents();
        taxed.transfer(alice, bob, 999L, TxType.PAYMENT, "odd", null);
        long tax = 999L * 333 / 10_000; // floor division, deterministic
        assertEquals(taxed.totalSupplyCents(), before - tax);
    }

    // -------------------------------------------------------------- wealth tax

    @Test
    void wealthTaxLeviesExcessOnlyAboveThreshold() {
        // Alice 50k major, Bob 150k major. Threshold 100k, 5% of excess.
        economy.deposit(bob, 140_000_00L, TxType.ADMIN_GRANT, "rich", null);

        var result = economy.applyWealthTax(
            100_000_00L, 500, 100L /*min levy $1*/);

        assertEquals(1, result.accountsLevied());
        // Bob's excess = 150k−100k = 50k → levy = 2.5k major.
        assertEquals(2_500_00L, result.totalLeviedCents());
        assertEquals(147_500_00L, economy.balanceOf(bob));
        assertEquals(10_000_00L, economy.balanceOf(alice), "below threshold → untouched");
        assertEquals(2_500_00L, economy.destroyedByType().get(TxType.TAX));
    }

    @Test
    void wealthTaxSkipsTinyLevies() {
        // Threshold set just below Bob's current balance so the levy on the
        // small excess is under the $1 minimum and gets skipped.
        long bobBalance = economy.balanceOf(bob);
        long threshold = bobBalance - 999L; // excess = 999c → 5% = 49c < 100c
        var result = economy.applyWealthTax(threshold, 500, 100L);
        assertEquals(0, result.accountsLevied());
        assertEquals(bobBalance, economy.balanceOf(bob));
    }

    @Test
    void disabledWealthTaxIsNoop() {
        var result = economy.applyWealthTax(0, 0, 100L);
        assertEquals(0, result.accountsLevied());
        assertEquals(0, result.totalLeviedCents());
    }

    // ----------------------------------------------------------- shop license

    @Test
    void shopCreationChargesLicenseFee() {
        ShopService shops = new ShopService(new ShopServiceTest.InMemoryShopRepo(),
            economy, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
            new ShopService.Settings(200, 576, 10_000_00L, 0, 8.0,
                25_00L /*$25 license*/));

        Shop s = shops.createShop(alice, "minecraft:overworld", 0, 64, 0,
            Shop.TradeMode.SELL, "minecraft:diamond", 60_00L, "Alice");

        assertEquals(10_000_00L - 25_00L, economy.balanceOf(alice));
        assertEquals(25_00L, economy.destroyedByType().get(TxType.LICENSE));

        // Owner who cannot afford the license cannot found a shop.
        economy.withdraw(bob, economy.balanceOf(bob) - 10_00L,
            TxType.ADMIN_TAKE, "drain", null);
        EconomyException e = assertThrows(EconomyException.class,
            () -> shops.createShop(bob, "minecraft:overworld", 1, 64, 0,
                Shop.TradeMode.SELL, "minecraft:diamond", 60_00L, "Bob"));
        assertEquals(EconomyException.Reason.INSUFFICIENT_FUNDS, e.reason());
    }

    // -------------------------------------------------------- wealth snapshot

    @Test
    void wealthSnapshotMedianMeanAndQuintiles() {
        // Fresh world with a known population.
        UUID[] pop = new UUID[10];
        long[] balances = {100_00L, 200_00L, 300_00L, 400_00L, 500_00L,
            600_00L, 700_00L, 800_00L, 900_00L, 1000_00L};
        for (int i = 0; i < 10; i++) {
            pop[i] = UUID.randomUUID();
            economy.getOrCreateAccount(pop[i], "p" + i);
            long grant = 10_000_00L;
            if (balances[i] > grant) {
                economy.deposit(pop[i], balances[i] - grant,
                    TxType.ADMIN_GRANT, "seed", null);
            } else if (balances[i] < grant) {
                economy.withdraw(pop[i], grant - balances[i],
                    TxType.ADMIN_TAKE, "trim", null);
            }
        }

        var ws = economy.wealthSnapshot(3);
        assertEquals(12, ws.accountCount()); // 10 + alice + bob

        long expectedSum = 0;
        for (long b : balances) expectedSum += b;
        expectedSum += 2 * 10_000_00L; // alice + bob grants
        assertEquals(expectedSum, ws.totalSupplyCents());
        assertEquals(expectedSum / 12, ws.meanCents());

        // The richest quintile legitimately dominates this skewed population
        // (two $10k wallets vs ten ≤$1k ones); assert ordering + partition.
        int topShare = ws.quintileSharePercent()[0];
        assertTrue(topShare >= 40, "top-quintile share implausibly low: " + topShare);

        int sum = 0;
        for (int q : ws.quintileSharePercent()) sum += q;
        assertTrue(sum >= 98 && sum <= 102, "quintile shares should ≈100%, got " + sum);

        var richest = ws.richest();
        assertEquals(3, richest.size());
        assertEquals(1_000_000L, richest.get(0).balanceCents()); // alice or bob
        assertTrue(richest.get(0).balanceCents() >= richest.get(1).balanceCents());
        assertTrue(richest.get(1).balanceCents() >= richest.get(2).balanceCents());
    }

    // ------------------------------------------------------- activity counters

    @Test
    void transactionCounterCountsOpsAndRollsWithTime() {
        MutableClock clock = new MutableClock(0);
        EconomyService timed = new EconomyService(accounts, ledger, clock,
            new EconomyService.Settings(0, 1_000_000_000_00L, 10_000_000_00L));
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        timed.getOrCreateAccount(a, "A");   // zero grant → no journalled op
        timed.getOrCreateAccount(b, "B");
        timed.deposit(a, 1_000L, TxType.ADMIN_GRANT, "fund", null); // op 1
        timed.transfer(a, b, 100L, TxType.PAYMENT, "c", null);      // op 2
        timed.transfer(a, b, 100L, TxType.PAYMENT, "c", null);      // op 3

        assertEquals(3, timed.transactionsLastHour());

        clock.advanceMinutes(90); // more than an hour passes
        timed.deposit(a, 1L, TxType.ADMIN_GRANT, "tick", null);
        assertEquals(1, timed.transactionsLastHour(),
            "old minutes must roll out of the window");
    }

    // ------------------------------------------------------------ supply trend

    @Test
    void supplyHistoryTracksInflation() {
        MutableClock clock = new MutableClock(0);
        EconomyService timed = new EconomyService(accounts, ledger, clock,
            new EconomyService.Settings(10_000_00L, 1_000_000_000_00L, 10_000_000_00L));
        UUID a = UUID.randomUUID();
        timed.getOrCreateAccount(a, "A");

        long seq = 0;
        timed.sampleSupply(++seq); // baseline with grant included
        timed.deposit(a, 100_000_00L, TxType.ADMIN_GRANT, "inject", null);
        for (int i = 0; i < 5; i++) {
            timed.sampleSupply(++seq);
        }
        var pct = timed.supplyTrendPct(600, seq);
        assertTrue(pct.isPresent());
        assertTrue(pct.get() > 0.1, "big injection must register as inflation");
    }
}
