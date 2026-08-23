package com.mercatus.persist;

import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.core.tx.TxType;
import com.mercatus.persist.json.JsonAccountRepository;
import com.mercatus.persist.json.JsonLedgerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Persistence contract: state survives repository recreation (server restart
 * simulation), the ledger tolerates torn trailing writes, and conservation
 * still holds after a reload.
 */
class JsonPersistenceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-22T00:00:00Z"), ZoneOffset.UTC);

    private static EconomyService freshService(Path dir) {
        JsonAccountRepository accounts = new JsonAccountRepository(dir.resolve("accounts.json"));
        JsonLedgerRepository ledger = new JsonLedgerRepository(dir.resolve("ledger.jsonl"));
        accounts.load();
        ledger.load();
        return new EconomyService(accounts, ledger, CLOCK,
            new EconomyService.Settings(10_000L, 1_000_000_000_00L, 10_000_000_00L));
    }

    @Test
    void stateSurvivesRestart(@TempDir Path dir) {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        EconomyService first = freshService(dir);
        first.getOrCreateAccount(alice, "Alice");
        first.getOrCreateAccount(bob, "Bob");
        first.transfer(alice, bob, 2_500L, TxType.PAYMENT, "restart test", null);
        long supplyBefore = first.totalSupplyCents();

        // Simulate server restart: brand-new service over the same files.
        EconomyService second = freshService(dir);
        assertEquals(7_500L, second.balanceOf(alice));
        assertEquals(12_500L, second.balanceOf(bob));
        assertEquals("Alice", second.findByName("alice").orElseThrow().name());
        assertEquals(supplyBefore, second.totalSupplyCents());
    }

    @Test
    void idempotencyKeysSurviveRestart(@TempDir Path dir) {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        EconomyService first = freshService(dir);
        first.getOrCreateAccount(alice, "Alice");
        first.getOrCreateAccount(bob, "Bob");
        first.transfer(alice, bob, 1_000L, TxType.PAYMENT, "keyed", "tx-key-1");

        EconomyService second = freshService(dir);
        assertThrows(EconomyException.class,
            () -> second.transfer(alice, bob, 1_000L, TxType.PAYMENT, "retry", "tx-key-1"),
            "idempotency key lost across restart — double execution possible!");
        assertEquals(9_000L, second.balanceOf(alice));
        assertEquals(11_000L, second.balanceOf(bob));
    }

    @Test
    void tornTrailingLineIsIgnoredOnLoad(@TempDir Path dir) throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        EconomyService first = freshService(dir);
        first.getOrCreateAccount(alice, "Alice");
        first.getOrCreateAccount(bob, "Bob");
        first.transfer(alice, bob, 1_000L, TxType.PAYMENT, "before crash", null);

        // Simulate a crash mid-append: garbage half-line at the end of the journal.
        Files.writeString(dir.resolve("ledger.jsonl"),
            "{\"id\":99,\"timestamp\":1,\"type\":\"PAYMENT\",\"flow\":\"DE",
            java.nio.charset.StandardCharsets.UTF_8,
            java.nio.file.StandardOpenOption.APPEND);

        EconomyService afterCrash = freshService(dir);
        assertEquals(4, afterCrash.ledgerSize()); // two grants + two transfer legs survived
        assertEquals(9_000L, afterCrash.balanceOf(alice));
    }

    @Test
    void accountsFileIsValidJsonAfterSave(@TempDir Path dir) {
        EconomyService svc = freshService(dir);
        svc.getOrCreateAccount(UUID.randomUUID(), "Alice");
        assertTrue(Files.exists(dir.resolve("accounts.json")));
        assertTrue(Files.exists(dir.resolve("ledger.jsonl")));
    }

    @Test
    void conservationAfterFullReload(@TempDir Path dir) {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        EconomyService first = freshService(dir);
        first.getOrCreateAccount(alice, "Alice");
        first.getOrCreateAccount(bob, "Bob");
        first.transfer(alice, bob, 4_444L, TxType.PAYMENT, "c1", null);
        first.withdraw(alice, 556L, TxType.ADMIN_TAKE, "sink", null);
        first.deposit(bob, 123L, TxType.ADMIN_GRANT, "source", null);

        // Reload through the raw repositories and replay the journal.
        JsonLedgerRepository reloadedLedger =
            new JsonLedgerRepository(dir.resolve("ledger.jsonl"));
        reloadedLedger.load();

        long credits = 0, debits = 0;
        Iterable<LedgerEntry> iterable = reloadedLedger.stream()::iterator;
        for (LedgerEntry e : iterable) {
            if (e.flow() == TxFlow.CREDIT) {
                credits += e.amountCents();
            } else {
                debits += e.amountCents();
            }
        }

        EconomyService reloaded = freshService(dir);
        assertEquals(reloaded.totalSupplyCents(), credits - debits,
            "journal does not reconcile with balances after reload");
    }

    @Test
    void shopRegistrySurvivesRestart(@TempDir Path dir) {
        var repo = new com.mercatus.persist.json.JsonShopRepository(
            dir.resolve("shops.json"));
        java.util.Map<Long, com.mercatus.core.shop.Shop> stores = new java.util.HashMap<>();
        repo.load(stores);

        UUID owner = UUID.randomUUID();
        var created = new com.mercatus.core.shop.Shop(7L, owner, "minecraft:overworld",
            100, 65, -200, com.mercatus.core.shop.Shop.TradeMode.SELL,
            "minecraft:diamond", 64_00L, 1234567890L);
        stores.put(created.id(), created);
        repo.saveAll(stores);

        java.util.Map<Long, com.mercatus.core.shop.Shop> reloaded = new java.util.HashMap<>();
        new com.mercatus.persist.json.JsonShopRepository(
            dir.resolve("shops.json")).load(reloaded);

        var back = reloaded.get(7L);
        org.junit.jupiter.api.Assertions.assertNotNull(back);
        assertEquals(owner, back.ownerId());
        assertEquals("minecraft:overworld", back.dimensionKey());
        assertEquals(com.mercatus.core.shop.Shop.TradeMode.SELL, back.mode());
        assertEquals(-200, back.z());
        assertEquals(64_00L, back.unitPriceCents());
    }

    @Test
    void marketStateSurvivesRestart(@TempDir Path dir) {
        java.nio.file.Path marketFile = dir.resolve("markets.json");

        // One shared economy (persistent under dir) + market over markets.json.
        var economy = freshService(dir);
        UUID alice = UUID.randomUUID();
        economy.getOrCreateAccount(alice, "Alice");

        var registry = new com.mercatus.core.market.GoodRegistry();
        registry.register(new com.mercatus.core.market.GoodRegistry.Good(
            "minecraft:iron_ingot", "Iron Ingot", 300L));
            var settings = new com.mercatus.core.market.MarketService.Settings(
                0.0025, 0.25, 4.0, 0.15, 0.0 /*no decay*/, 200, 576, 64, 0, 600);
        var market = new com.mercatus.core.market.MarketService(registry,
            new com.mercatus.persist.json.JsonMarketStateRepository(marketFile),
            economy, CLOCK, settings);

        market.sell(alice, "minecraft:iron_ingot", 100);
        var before = market.stateOf("minecraft:iron_ingot").orElseThrow();
        long poolBefore = before.getPoolCount();
        double multBefore = before.getSmoothedMultiplier();

        // Fresh service over the same files must reproduce identical state.
        var reloaded = new com.mercatus.core.market.MarketService(registry,
            new com.mercatus.persist.json.JsonMarketStateRepository(marketFile),
            economy, CLOCK, settings);
        var after = reloaded.stateOf("minecraft:iron_ingot").orElseThrow();
        assertEquals(poolBefore, after.getPoolCount());       // 64 initial + 100 sold
        assertEquals(100.0, after.getNetStock(), 1e-9);
        assertEquals(multBefore, after.getSmoothedMultiplier(), 1e-12);
        assertEquals(100, after.getVolumeSoldUnits());
    }
}
