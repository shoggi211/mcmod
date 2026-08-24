package com.mercatus.core;

import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.market.MarketService;
import com.mercatus.core.orders.Order;
import com.mercatus.core.orders.OrderBookService;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.shop.Shop;
import com.mercatus.core.shop.ShopService;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 10 hardening: batched account saves, ledger rotation, and a
 * mixed-service concurrency hammer proving conservation across ALL economy
 * surfaces at once (market + shops + order book share one EconomyService).
 */
class HardeningTest {

    // ---------------------------------------------------------- batched saves

    /** Account repo that counts how many times it hit the "disk". */
    static final class CountingAccounts extends InMemoryAccountRepository {
        final AtomicInteger saves = new AtomicInteger();
        @Override public void saveAll() {
            saves.incrementAndGet();
            super.saveAll();
        }
    }

    @Test
    void writeThroughSavesEveryTransaction() {
        var counting = new CountingAccounts();
        var svc = new EconomyService(counting, new InMemoryLedgerRepository(),
            fixedClock(), settings(), true);

        UUID p = UUID.randomUUID();
        svc.getOrCreateAccount(p, "P");
        int afterProvision = counting.saves.get();
        svc.deposit(p, 100L, com.mercatus.core.tx.TxType.ADMIN_GRANT, "x", null);
        assertEquals(afterProvision + 1, counting.saves.get(),
            "write-through must save per transaction");
    }

    @Test
    void batchedModeDefersAccountWritesUntilFlush() {
        var counting = new CountingAccounts();
        var svc = new EconomyService(counting, new InMemoryLedgerRepository(),
            fixedClock(), settings(), false);

        UUID p = UUID.randomUUID();
        svc.getOrCreateAccount(p, "P");
        int baseline = counting.saves.get();
        for (int i = 0; i < 25; i++) {
            svc.deposit(p, 10L, com.mercatus.core.tx.TxType.ADMIN_GRANT, "batch", null);
        }
        assertEquals(baseline, counting.saves.get(),
            "batched mode must not touch disk per transaction");

        svc.flush();
        assertEquals(baseline + 1, counting.saves.get(),
            "flush must persist exactly once");
        assertEquals(1_000_000L + 250L, svc.balanceOf(p));
    }

    // -------------------------------------------------------- ledger rotation

    @Test
    void ledgerRotatesWhenSizeCapExceeded(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("ledger.jsonl");
        var repo = new com.mercatus.persist.json.JsonLedgerRepository(file, 1L);
        repo.load();

        repo.append(entry());
        repo.flush();
        assertTrue(Files.exists(file));

        repo.append(entry());
        repo.flush(); // exceeds the 1-byte cap → rotate, then append to a fresh file

        try (var list = Files.list(dir)) {
            long archives = list.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith("ledger_") && n.endsWith(".jsonl");
            }).count();
            assertEquals(1, archives, "old journal must be archived exactly once");
        }

        // The fresh journal holds only post-rotation entries; earlier ones
        // remain readable from the archive.
        var fresh = new com.mercatus.persist.json.JsonLedgerRepository(file);
        fresh.load();
        assertEquals(1, fresh.size());
    }

    private static com.mercatus.core.tx.LedgerEntry entry() {
        return new com.mercatus.core.tx.LedgerEntry(
            com.mercatus.core.tx.LedgerEntry.UNASSIGNED_ID,
            System.currentTimeMillis(),
            com.mercatus.core.tx.TxType.DEPOSIT, com.mercatus.core.tx.TxFlow.CREDIT,
            UUID.randomUUID(), null, 100L, 100L,
            com.mercatus.core.tx.LedgerEntry.UNASSIGNED_ID, "rot", null);
    }

    // ------------------------------------------------------------ mixed hammer

    /**
     * Market + shop + order activity running concurrently through the three
     * synchronized services (which all funnel money through the single
     * EconomyService monitor) must conserve global supply exactly.
     */
    @Test
    void mixedServicesConcurrentConservation() throws Exception {
        var accounts = new InMemoryAccountRepository();
        var ledgerRepo = new InMemoryLedgerRepository();
        var economy = new EconomyService(accounts, ledgerRepo, fixedClock(), settings());

        var registry = new GoodRegistry();
        registry.register(new GoodRegistry.Good("minecraft:iron_ingot", "Iron", 300L));
        var market = new MarketService(registry, noopOrders(), economy, fixedClock(),
            new MarketService.Settings(0.0025, 0.25, 4.0, 0.15, 0.0,
                200, 576, 64, 0, 600));
        var shops = new ShopService(noopShopRepo(), economy, fixedClock(),
            new ShopService.Settings(200, 576, 10_000_00L, 0, 8.0));
        var book = new OrderBookService(noopOrderRepo(), economy, fixedClock(),
            new OrderBookService.Settings(200, 2304, 10_000_00L, 0));

        UUID maker = UUID.randomUUID();  // shop + order owner
        UUID taker = UUID.randomUUID();  // counterparty
        economy.getOrCreateAccount(maker, "Maker");
        economy.getOrCreateAccount(taker, "Taker");

        var makerStock = stock(Map.of("minecraft:iron_ingot", 50L));
        var shop = shops.createShop(maker, "minecraft:overworld", 0, 64, 0,
            Shop.TradeMode.SELL, "minecraft:iron_ingot", 3_00L, "Maker");
        var shopView = stock(new java.util.HashMap<>(Map.of("minecraft:iron_ingot", 40L)));
        var takerStock = stock(Map.of("minecraft:iron_ingot", 20L));

        long supplyBefore = economy.totalSupplyCents();
        var errors = new AtomicInteger();
        var takerInventory = new java.util.concurrent.ConcurrentHashMap<String, Long>(
            Map.of("minecraft:iron_ingot", 500L));

        Thread marketThread = new Thread(() -> {
            var rng = new java.util.Random(1);
            for (int i = 0; i < 150; i++) {
                try {
                    if (rng.nextBoolean()) {
                        market.sell(taker, "minecraft:iron_ingot", 1 + rng.nextInt(5));
                    } else {
                        market.buy(maker, "minecraft:iron_ingot", 1 + rng.nextInt(5));
                    }
                } catch (EconomyException ignored) { } catch (Throwable t) { errors.incrementAndGet(); }
            }
        });

        Thread shopThread = new Thread(() -> {
            var rng = new java.util.Random(2);
            for (int i = 0; i < 150; i++) {
                try {
                    shops.buyFromShop(taker, shop.id(), 1 + rng.nextInt(4),
                        stock(takerInventory), shopView);
                } catch (EconomyException ignored) { } catch (Throwable t) { errors.incrementAndGet(); }
            }
        });

        Thread orderThread = new Thread(() -> {
            var rng = new java.util.Random(3);
            for (int i = 0; i < 100; i++) {
                try {
                    Order o = book.placeBuyOrder(maker, "minecraft:iron_ingot",
                        2_50L, 1 + rng.nextInt(3));
                    book.fillBuyOrder(taker, o.id(), o.remaining(),
                        stock(takerInventory));
                } catch (EconomyException ignored) { } catch (Throwable t) { errors.incrementAndGet(); }
            }
        });

        marketThread.start();
        shopThread.start();
        orderThread.start();
        marketThread.join(60_000);
        shopThread.join(60_000);
        orderThread.join(60_000);
        assertTrue(!marketThread.isAlive() && !shopThread.isAlive() && !orderThread.isAlive(),
            "hammer threads must terminate");

        assertEquals(0, errors.get());
        long credits = ledgerRepo.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledgerRepo.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        assertEquals(economy.totalSupplyCents(), credits - debits,
            "mixed-surface activity violated global conservation");
        assertTrue(economy.balanceOf(maker) >= 0);
        assertTrue(economy.balanceOf(taker) >= 0);
        assertTrue(supplyBefore > 0);
    }

    // helpers kept intentionally tiny

    private static com.mercatus.core.market.MarketStateRepository noopOrders() {
        return new com.mercatus.core.market.MarketStateRepository() {
            @Override public void load(java.util.Map<String, com.mercatus.core.market.MarketState> into) { }
            @Override public void saveAll(java.util.Map<String, com.mercatus.core.market.MarketState> states) { }
        };
    }

    private static com.mercatus.core.shop.ShopRepository noopShopRepo() {
        return new com.mercatus.core.shop.ShopRepository() {
            @Override public void load(java.util.Map<Long, Shop> into) { }
            @Override public void saveAll(java.util.Map<Long, Shop> shops) { }
        };
    }

    private static com.mercatus.core.orders.OrderRepository noopOrderRepo() {
        return new com.mercatus.core.orders.OrderRepository() {
            @Override public void load(java.util.Map<Long, Order> into) { }
            @Override public void saveAll(java.util.Map<Long, Order> orders) { }
        };
    }

    private static com.mercatus.core.shop.ShopService.StockView stock(Map<String, Long> map) {
        return new com.mercatus.core.shop.ShopService.StockView() {
            @Override public int countPlain(String itemId) {
                return (int) (long) map.getOrDefault(itemId, 0L);
            }
            @Override public int extract(String itemId, int qty) {
                int take = (int) Math.min(map.getOrDefault(itemId, 0L), qty);
                map.merge(itemId, -(long) take, Long::sum);
                return take;
            }
            @Override public int insert(String itemId, int qty) {
                map.merge(itemId, (long) qty, Long::sum);
                return qty;
            }
            @Override public int freeCapacity(String itemId) { return Integer.MAX_VALUE; }
        };
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC);
    }

    private static EconomyService.Settings settings() {
        return new EconomyService.Settings(10_000_00L, 1_000_000_000_00L, 10_000_000_00L);
    }
}


