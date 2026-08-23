package com.mercatus;

import com.mercatus.config.MercatusConfig;
import com.mercatus.core.account.AccountRepository;
import com.mercatus.core.market.DefaultGoods;
import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.market.MarketService;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.money.MoneyMath;
import com.mercatus.persist.json.JsonAccountRepository;
import com.mercatus.persist.json.JsonLedgerRepository;
import com.mercatus.persist.json.JsonMarketStateRepository;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.time.Clock;

/**
 * Owns the economy + market service lifecycle for one running server
 * instance. Created on server start, flushed and released on server stop.
 * All state is stored under {@code <world>/data/mercatus/} so it survives
 * restarts with the world.
 */
public final class EconomyRuntime {

    private static volatile EconomyService service;
    private static volatile GoodRegistry goods;
    private static volatile MarketService market;

    private EconomyRuntime() {
    }

    public static void start(MinecraftServer server) {
        Path dir = server.getWorldPath(LevelResource.ROOT)
            .resolve("data").resolve("mercatus");
        AccountRepository accounts = new JsonAccountRepository(dir.resolve("accounts.json"));
        JsonLedgerRepository ledger = new JsonLedgerRepository(dir.resolve("ledger.jsonl"));
        accounts.load();
        ledger.load();
        service = new EconomyService(accounts, ledger, Clock.systemUTC(), MercatusConfig.toSettings());

        GoodRegistry registry = new GoodRegistry();
        DefaultGoods.registerInto(registry);
        for (com.mercatus.core.market.GoodRegistry.Good g : MercatusConfig.customGoods()) {
            registry.upsert(g); // config overrides defaults by id
        }
        goods = registry;

        market = new MarketService(registry,
            new JsonMarketStateRepository(dir.resolve("markets.json")),
            service, Clock.systemUTC(), MercatusConfig.toMarketSettings());
    }

    public static void stop() {
        flush();
        service = null;
        market = null;
        goods = null;
    }

    /** Flushes wallets, journal, and market state. */
    public static void flush() {
        EconomyService s = service;
        if (s != null) {
            s.flush();
        }
        MarketService m = market;
        if (m != null) {
            m.flush();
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

    public static boolean isRunning() {
        return service != null && market != null;
    }

    /** Formats cents using configured symbol, e.g. "$12.34". */
    public static String format(long cents) {
        return MercatusConfig.currencySymbol() + MoneyMath.toDecimalString(cents);
    }
}
