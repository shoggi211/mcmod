package com.mercatus.core;

import com.mercatus.core.account.Account;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.stats.CsvExport;
import com.mercatus.core.stats.StatsService;
import com.mercatus.core.stats.StatsSnapshot;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatsAndExportTest {

    // ------------------------------------------------------------ snapshot ring

    @Test
    void ringKeepsCapacityAndDropsOldest() {
        StatsService stats = new StatsService(5, List.of());
        for (int i = 0; i < 20; i++) {
            stats.sample(new StatsSnapshot(i, i * 1000L, 1000 + i, 0, 0, 0, 0));
        }
        assertEquals(5, stats.size());
        var snaps = stats.snapshots();
        assertEquals(15, snaps.get(0).seq(), "oldest must have been dropped");
        assertEquals(19, snaps.get(4).seq());
    }

    @Test
    void restoresHistoryUpToCapacity() {
        List<StatsSnapshot> old = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            old.add(new StatsSnapshot(i, i * 1000L, i * 10L, 0, 0, 0, 0));
        }
        StatsService stats = new StatsService(8, old);
        assertEquals(8, stats.size());
        assertEquals(2, stats.snapshots().get(0).seq(), "trims from the oldest side");
    }

    @Test
    void rateOverWindowComputesPerMinuteDeltas() {
        // Two snapshots 10 minutes apart: created grows by 5000 → 500/min.
        StatsService stats = new StatsService(10, List.of(
            new StatsSnapshot(1, 0L, 100_000L, 0L, 0L, 0, 0),
            new StatsSnapshot(2, 600_000L, 105_000L, 5_000L, 2_000L, 7, 9)));
        var rate = stats.rateOver(60);
        assertEquals(500L, rate.perMinuteCreated());
        assertEquals(200L, rate.perMinuteDestroyed());
    }

    @Test
    void rateNeedsTwoSpanningSnapshots() {
        StatsService stats = new StatsService(10, List.of());
        assertNull(stats.rateOver(60));
        stats.sample(new StatsSnapshot(1, 0, 0, 0, 0, 0, 0));
        assertNull(stats.rateOver(60));
    }

    // --------------------------------------------------------------- csv export

    @Test
    void accountCsvEscapesNamesAndUsesMajorUnits() {
        Account a = new Account(UUID.randomUUID(), "plain", 12_345L, 1L);
        Account b = new Account(UUID.randomUUID(), "comma, \"quoted\"", 5L, 1L);
        String csv = CsvExport.accounts(List.of(a, b));
        String[] lines = csv.split("\n");
        assertEquals("uuid,name,balance_major,created_at,updated_at", lines[0]);
        assertTrue(lines[1].contains("123"), "balance converted to major units");
        assertTrue(csv.contains("\"comma, \"\"quoted\"\"\""),
            "commas and quotes must be RFC-4180 escaped");
    }

    @Test
    void ledgerCsvIncludesAllCoreColumns() {
        LedgerRow row = new LedgerRow();
        String csv = CsvExport.ledger(List.of(row.entry));
        assertTrue(csv.startsWith("id,timestamp,type,flow,primary,counterparty,amount_minor"));
        String[] cols = csv.split("\n")[1].split(",", -1);
        assertTrue(cols.length >= 10);
        assertEquals("PAYMENT", cols[2]);
        assertEquals("CREDIT", cols[3]);
    }

    /** Small fixture so the test does not depend on ledger constructors. */
    static final class LedgerRow {
        final com.mercatus.core.tx.LedgerEntry entry =
            new com.mercatus.core.tx.LedgerEntry(7L, 42L,
                com.mercatus.core.tx.TxType.PAYMENT, com.mercatus.core.tx.TxFlow.CREDIT,
                UUID.randomUUID(), UUID.randomUUID(), 500L, 1500L, 7L, "memo, with comma", null);
    }

    // ---------------------------------------------- market hourly volume roll

    @Test
    void marketUnitsLastHourCountsAndRolls() throws Exception {
        var economy = new EconomyService(new InMemoryAccountRepository(),
            new InMemoryLedgerRepository(),
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new EconomyService.Settings(10_000_00L, 1_000_000_000_00L, 10_000_000_00L));

        // Mutable clock drives the rolling bucket.
        AtomicLongHolder now = new AtomicLongHolder();
        now.value.set(Instant.parse("2026-08-23T00:00:00Z").toEpochMilli());

        var registry = new com.mercatus.core.market.GoodRegistry();
        registry.register(new com.mercatus.core.market.GoodRegistry.Good(IRON_ID, "Iron", 300L));
        var market = newMarket(economy, registry, now);

        UUID trader = UUID.randomUUID();
        economy.getOrCreateAccount(trader, "T");

        market.sell(trader, IRON_ID, 10);
        market.buy(trader, IRON_ID, 4);
        assertEquals(14, market.unitsTradedLastHour());

        // Advance past one hour: the window must empty out.
        now.value.addAndGet(61L * 60_000L);
        market.tick(); // any synchronized touch ages buckets on next read too
        assertEquals(0, market.unitsTradedLastHour(),
            "old volume must roll out of the hourly window");
    }

    private static final String IRON_ID = "minecraft:iron_ingot";

    private static com.mercatus.core.market.MarketService newMarket(
            EconomyService economy, com.mercatus.core.market.GoodRegistry registry,
            AtomicLongHolder now) {
        Clock mutable = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.value.get()); }
        };
        return new com.mercatus.core.market.MarketService(registry,
            new com.mercatus.core.market.MarketStateRepository() {
                @Override public void load(java.util.Map<String, com.mercatus.core.market.MarketState> into) { }
                @Override public void saveAll(java.util.Map<String, com.mercatus.core.market.MarketState> states) { }
            },
            economy, mutable,
            new com.mercatus.core.market.MarketService.Settings(0.0025, 0.25, 4.0,
                0.15, 0.0, 200, 576, 64, 0, 600));
    }

    static final class AtomicLongHolder {
        final java.util.concurrent.atomic.AtomicLong value =
            new java.util.concurrent.atomic.AtomicLong();
    }
}
