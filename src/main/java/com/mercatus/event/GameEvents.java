package com.mercatus.event;

import com.mercatus.EconomyRuntime;
import com.mercatus.MercatusMod;
import com.mercatus.command.EconomyAdminCommands;
import com.mercatus.command.MarketCommands;
import com.mercatus.command.MoneyCommands;
import com.mercatus.command.OrderCommands;
import com.mercatus.command.ShopCommands;
import com.mercatus.config.MercatusConfig;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Game-bus wiring: service lifecycle, account provisioning on join, command
 * registration, and the autosave tick. All handlers run on the server thread,
 * matching the core's single-writer contract.
 */
@EventBusSubscriber(modid = MercatusMod.MOD_ID)
public final class GameEvents {

    private static final org.slf4j.Logger LOGGER =
        com.mojang.logging.LogUtils.getLogger();

    private static long tickCounter = 0;
    private static long marketTickCounter = 0;
    private static long wealthTaxCounter = 0;
    private static long statsSampleCounter = 0;

    private GameEvents() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        EconomyRuntime.start(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        EconomyRuntime.stop();
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        MoneyCommands.register(event.getDispatcher());
        EconomyAdminCommands.register(event.getDispatcher());
        MarketCommands.register(event.getDispatcher());
        ShopCommands.register(event.getDispatcher());
        OrderCommands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && EconomyRuntime.isRunning()) {
            EconomyRuntime.svc().getOrCreateAccount(
                player.getUUID(), player.nameAndId().name());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (!EconomyRuntime.isRunning()) {
            return;
        }
        try {
            runPeriodics();
        } catch (Exception e) {
            // A failed save or IO hiccup must never kill the server tick loop.
            LOGGER.error("[Mercatus] periodic task failed", e);
        }
    }

    private static void runPeriodics() {
        long autosaveInterval = MercatusConfig.AUTOSAVE_INTERVAL_SECONDS.get() * 20L;
        if (++tickCounter >= autosaveInterval) {
            tickCounter = 0;
            EconomyRuntime.flush();
        }
        long marketInterval = MercatusConfig.marketTickIntervalTicks();
        if (++marketTickCounter >= marketInterval) {
            marketTickCounter = 0;
            EconomyRuntime.advanceTickSeq();
            EconomyRuntime.svc().sampleSupply(EconomyRuntime.tickSeq());
            EconomyRuntime.market().tick();
        }
        long wealthTaxInterval = MercatusConfig.TAX_WEALTH_INTERVAL_TICKS.get();
        if (++wealthTaxCounter >= wealthTaxInterval) {
            wealthTaxCounter = 0;
            var result = EconomyRuntime.svc().applyWealthTax(
                MercatusConfig.TAX_WEALTH_THRESHOLD.get() * 100L,
                MercatusConfig.TAX_WEALTH_BASIS_POINTS.get(),
                100L /*min levy: 1 major unit*/);
            if (result.accountsLevied() > 0) {
                EconomyRuntime.flush();
            }
        }
        long statsInterval = MercatusConfig.STATS_SAMPLE_INTERVAL_TICKS.get();
        if (++statsSampleCounter >= statsInterval) {
            statsSampleCounter = 0;
            var svc = EconomyRuntime.svc();
            EconomyRuntime.stats().sample(new com.mercatus.core.stats.StatsSnapshot(
                EconomyRuntime.tickSeq(),
                System.currentTimeMillis(),
                svc.totalSupplyCents(),
                svc.createdByType().values().stream().mapToLong(Long::longValue).sum(),
                svc.destroyedByType().values().stream().mapToLong(Long::longValue).sum(),
                svc.transactionsLastHour(),
                EconomyRuntime.market().unitsTradedLastHour()));
            // Snapshot history persists with every flush (bounded ring file).
        }
    }
}
