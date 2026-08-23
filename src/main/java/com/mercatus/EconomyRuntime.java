package com.mercatus;

import com.mercatus.config.MercatusConfig;
import com.mercatus.core.account.AccountRepository;
import com.mercatus.core.market.DefaultGoods;
import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.market.MarketService;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.money.MoneyMath;
import com.mercatus.core.shop.ShopService;
import com.mercatus.core.stats.StatsService;
import com.mercatus.persist.json.JsonAccountRepository;
import com.mercatus.persist.json.JsonLedgerRepository;
import com.mercatus.core.orders.OrderBookService;
import com.mercatus.core.region.RegionDef;
import com.mercatus.core.region.RegionRepository;
import com.mercatus.persist.json.JsonRegionRepository;
import com.mercatus.persist.json.JsonMarketStateRepository;
import com.mercatus.persist.json.JsonOrderRepository;
import com.mercatus.persist.json.JsonStatsHistoryRepository;
import com.mercatus.persist.json.JsonShopRepository;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.time.Clock;

/**
 * Owns the economy, market, and shop service lifecycle for one running server
 * instance. Created on server start, flushed and released on server stop.
 * All state is stored under {@code <world>/data/mercatus/} so it survives
 * restarts with the world.
 */
public final class EconomyRuntime {

    private static volatile EconomyService service;
    private static volatile GoodRegistry goods;
    private static volatile MarketService market;
    private static volatile ShopService shops;
    private static volatile OrderBookService orders;
    private static volatile StatsService stats;
    private static volatile com.mercatus.core.stats.StatsHistoryRepository statsHistory;
    /** Mutable region registry (world data); guard all access on itself. */
    private static final Object regionLock = new Object();
    private static volatile java.util.List<RegionDef> regions = java.util.List.of();
    private static volatile Path dataDir;
    /** Shared monotonic market-tick sequence; advanced by the tick handler. */
    private static volatile long marketTickSeq = 0;

    /** Directory for admin CSV exports. */
    public static Path exportDir() {
        Path d = dataDir;
        if (d == null) {
            throw new IllegalStateException("economy not started");
        }
        return d.resolve("export");
    }

    public static long tickSeq() {
        return marketTickSeq;
    }

    public static void advanceTickSeq() {
        marketTickSeq++;
    }

    private EconomyRuntime() {
    }

    public static void start(MinecraftServer server) {
        Path dir = server.getWorldPath(LevelResource.ROOT)
            .resolve("data").resolve("mercatus");
        dataDir = dir;
        AccountRepository accounts = new JsonAccountRepository(dir.resolve("accounts.json"));
        JsonLedgerRepository ledger = new JsonLedgerRepository(dir.resolve("ledger.jsonl"),
            MercatusConfig.MAX_LEDGER_MEGABYTES.get() * 1024L * 1024L);
        accounts.load();
        ledger.load();
        service = new EconomyService(accounts, ledger, Clock.systemUTC(),
            MercatusConfig.toSettings(), MercatusConfig.WRITE_THROUGH_ACCOUNTS.get());

        GoodRegistry registry = new GoodRegistry();
        DefaultGoods.registerInto(registry);
        for (com.mercatus.core.market.GoodRegistry.Good g : MercatusConfig.customGoods()) {
            registry.upsert(g); // config overrides defaults by id
        }
        goods = registry;

        market = new MarketService(registry,
            new JsonMarketStateRepository(dir.resolve("markets.json")),
            service, Clock.systemUTC(), MercatusConfig.toMarketSettings());

        shops = new ShopService(
            new JsonShopRepository(dir.resolve("shops.json")),
            service, Clock.systemUTC(), MercatusConfig.toShopSettings());

        orders = new OrderBookService(
            new JsonOrderRepository(dir.resolve("orders.json")),
            service, Clock.systemUTC(), MercatusConfig.toOrderSettings());

        stats = new StatsService(720,
            new JsonStatsHistoryRepository(dir.resolve("stats_history.json")).load());
        statsHistory = new JsonStatsHistoryRepository(dir.resolve("stats_history.json"));

        RegionRepository regionRepo = new JsonRegionRepository(dir.resolve("regions.json"));
        regions = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(regionRepo.load()));
    }

    public static void stop() {
        flush();
        service = null;
        market = null;
        orders = null;
        stats = null;
        shops = null;
        goods = null;
    }

    /** Flushes wallets, journal, market state, shop registry, and stats. */
    public static void flush() {
        EconomyService s = service;
        if (s != null) {
            s.flush();
        }
        MarketService m = market;
        if (m != null) {
            m.flush();
        }
        StatsService st = stats;
        com.mercatus.core.stats.StatsHistoryRepository repo = statsHistory;
        if (st != null && repo != null) {
            repo.saveAll(st.snapshots());
        }
    }

    public static EconomyService svc() {
        EconomyService s = service;
        if (s == null) {
            throw new IllegalStateException("economy not started");
        }
        return s;
    }

    public static MarketService market() {
        MarketService m = market;
        if (m == null) {
            throw new IllegalStateException("economy not started");
        }
        return m;
    }

    public static ShopService shopService() {
        ShopService s = shops;
        if (s == null) {
            throw new IllegalStateException("economy not started");
        }
        return s;
    }

    /** Alias used by command targeting code. */
    public static ShopService shops() {
        return shopService();
    }

    public static OrderBookService orders() {
        OrderBookService o = orders;
        if (o == null) {
            throw new IllegalStateException("economy not started");
        }
        return o;
    }

    public static StatsService stats() {
        StatsService s = stats;
        if (s == null) {
            throw new IllegalStateException("economy not started");
        }
        return s;
    }

    // ------------------------------------------------------------ regions

    public static java.util.List<RegionDef> regions() {
        return regions;
    }

    public static RegionDef findRegion(String regionKey) {
        synchronized (regionLock) {
            return regions.stream()
                .filter(r -> r.regionKey().equalsIgnoreCase(regionKey))
                .findFirst().orElse(null);
        }
    }

    public static void addRegion(RegionDef def) {
        synchronized (regionLock) {
            java.util.List<RegionDef> next = new java.util.ArrayList<>(regions);
            next.removeIf(r -> r.regionKey().equalsIgnoreCase(def.regionKey()));
            next.add(def);
            regions = java.util.Collections.unmodifiableList(next);
            new JsonRegionRepository(dataDir.resolve("regions.json")).saveAll(next);
        }
    }

    /** @return true when a region was removed. */
    public static boolean removeRegion(String regionKey) {
        synchronized (regionLock) {
            java.util.List<RegionDef> next = new java.util.ArrayList<>(regions);
            boolean removed = next.removeIf(r -> r.regionKey().equalsIgnoreCase(regionKey));
            if (removed) {
                regions = java.util.Collections.unmodifiableList(next);
                new JsonRegionRepository(dataDir.resolve("regions.json")).saveAll(next);
            }
            return removed;
        }
    }

    public static boolean isRunning() {
        return service != null && market != null && shops != null && orders != null;
    }

    /** Formats cents using configured symbol, e.g. "$12.34". */
    public static String format(long cents) {
        return MercatusConfig.currencySymbol() + MoneyMath.toDecimalString(cents);
    }
}



