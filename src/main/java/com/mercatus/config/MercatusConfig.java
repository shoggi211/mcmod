package com.mercatus.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * SERVER config (TOML, per-world-instance). All monetary inputs are in whole
 * major units; the core operates in minor units (×100) exclusively.
 */
public final class MercatusConfig {

    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.ConfigValue<String> CURRENCY_NAME =
        BUILDER.comment("Display name of the currency.")
            .define("currency.name", "Credit");
    public static final ModConfigSpec.ConfigValue<String> CURRENCY_SYMBOL =
        BUILDER.comment("Symbol prefixed to formatted amounts.")
            .define("currency.symbol", "$");

    public static final ModConfigSpec.IntValue STARTING_BALANCE =
        BUILDER.comment("Balance granted the first time a player is seen (major units).")
            .defineInRange("accounts.startingBalance", 100, 0, 1_000_000_000);
    public static final ModConfigSpec.LongValue MAX_BALANCE =
        BUILDER.comment("Hard cap for any single wallet (major units).")
            .defineInRange("limits.maxBalance", 1_000_000_000L, 1L, 90_000_000_000_000L);
    public static final ModConfigSpec.LongValue MAX_SINGLE_TRANSACTION =
        BUILDER.comment("Hard cap for any single transaction (major units).")
            .defineInRange("limits.maxSingleTransaction", 10_000_000L, 1L, 10_000_000_000_000L);

    public static final ModConfigSpec.IntValue AUTOSAVE_INTERVAL_SECONDS =
        BUILDER.comment("How often economy state is flushed to disk.")
            .defineInRange("persistence.autosaveIntervalSeconds", 60, 5, 3600);

    public static final ModConfigSpec.BooleanValue WRITE_THROUGH_ACCOUNTS =
        BUILDER.comment("Rewrite wallets after EVERY transaction (max crash safety,",
                " more disk IO) or batch them until autosave (recommended).")
            .define("persistence.writeThroughAccounts", false);

    public static final ModConfigSpec.LongValue MAX_LEDGER_MEGABYTES =
        BUILDER.comment("Rotate ledger.jsonl to an archive once it exceeds this size. 0 = unlimited.")
            .defineInRange("persistence.maxLedgerMegabytes", 64L, 0L, 10_000L);

    // ---------------------------------------------------------------- market

    public static final ModConfigSpec.IntValue MARKET_UPDATE_INTERVAL_TICKS =
        BUILDER.comment("How often the market tick runs (pressure decay + smoothing).")
            .defineInRange("market.updateIntervalTicks", 100, 20, 24_000);

    public static final ModConfigSpec.DoubleValue MARKET_ELASTICITY =
        BUILDER.comment("Price sensitivity: price multiplier = e^(elasticity * netStock).")
            .defineInRange("market.elasticity", 0.0025, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue MARKET_FLOOR_MULT =
        BUILDER.comment("Minimum price multiplier relative to base price.")
            .defineInRange("market.floorMultiplier", 0.25, 0.01, 1.0);

    public static final ModConfigSpec.DoubleValue MARKET_CEIL_MULT =
        BUILDER.comment("Maximum price multiplier relative to base price.")
            .defineInRange("market.ceilingMultiplier", 4.0, 1.01, 1000.0);

    public static final ModConfigSpec.DoubleValue MARKET_SMOOTHING_ALPHA =
        BUILDER.comment("Per-unit/tick EMA factor toward the target multiplier (0-1].")
            .defineInRange("market.smoothingAlpha", 0.15, 0.001, 1.0);

    public static final ModConfigSpec.IntValue MARKET_REVERSION_HALF_LIFE_TICKS =
        BUILDER.comment("Ticks for market pressure to halve (demand regeneration). 0 disables.")
            .defineInRange("market.reversionHalfLifeTicks", 24_000, 0, 100_000_000);

    public static final ModConfigSpec.IntValue MARKET_FEE_BASIS_POINTS =
        BUILDER.comment("Market transaction fee in basis points (200 = 2%). Destroyed as a sink.")
            .defineInRange("market.feeBasisPoints", 200, 0, 5_000);

    public static final ModConfigSpec.IntValue MARKET_MAX_UNITS_PER_TRADE =
        BUILDER.comment("Maximum units in a single /market buy or sell.")
            .defineInRange("market.maxUnitsPerTrade", 576, 1, 100_000);

    public static final ModConfigSpec.LongValue MARKET_INITIAL_POOL_UNITS =
        BUILDER.comment("Starting pool size for a good the first time its market opens.")
            .defineInRange("market.initialPoolUnits", 64, 0, 1_000_000_000L);

    public static final ModConfigSpec.LongValue MARKET_TRADE_COOLDOWN_MILLIS =
        BUILDER.comment("Minimum delay between market trades per player (anti-spam). 0 disables.")
            .defineInRange("market.tradeCooldownMillis", 1000L, 0, 60_000);

    public static final ModConfigSpec.LongValue MARKET_TREND_WINDOW_TICKS =
        BUILDER.comment("Window (in ticks) used by trend arrows and /market top.")
            .defineInRange("market.trendWindowTicks", 600L, 100, 2_000_000);

    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> CUSTOM_GOODS =
        BUILDER.comment("Custom/override goods, format \"minecraft:item_id=majorPrice\".",
                "Example: \"minecraft:amethyst_shard=4\"")
            .defineList("market.customGoods", java.util.List.of(),
                o -> o instanceof String);

    // ----------------------------------------------------------------- shops

    public static final ModConfigSpec.IntValue SHOP_FEE_BASIS_POINTS =
        BUILDER.comment("Fee on player-shop trades in basis points (200 = 2%). Destroyed as a sink.")
            .defineInRange("shop.feeBasisPoints", 200, 0, 5_000);

    public static final ModConfigSpec.IntValue SHOP_MAX_UNITS_PER_TRADE =
        BUILDER.comment("Maximum units per single shop trade.")
            .defineInRange("shop.maxUnitsPerTrade", 576, 1, 100_000);

    public static final ModConfigSpec.LongValue SHOP_MAX_UNIT_PRICE =
        BUILDER.comment("Cap for per-unit shop prices (major units).")
            .defineInRange("shop.maxUnitPrice", 10_000L, 1L, 90_000_000_000L);

    public static final ModConfigSpec.LongValue SHOP_TRADE_COOLDOWN_MILLIS =
        BUILDER.comment("Minimum delay between shop trades per player. 0 disables.")
            .defineInRange("shop.tradeCooldownMillis", 500L, 0, 60_000);

    public static final ModConfigSpec.DoubleValue SHOP_MAX_DISTANCE_BLOCKS =
        BUILDER.comment("How far away (blocks) a targeted/nearest shop may be.")
            .defineInRange("shop.maxDistanceBlocks", 8.0, 2.0, 64.0);

    public static final ModConfigSpec.LongValue SHOP_LICENSE_FEE =
        BUILDER.comment("One-time business license charged when founding a shop (major units).")
            .defineInRange("shop.licenseFee", 25L, 0L, 1_000_000_000L);

    // ------------------------------------------------------------------- tax

    public static final ModConfigSpec.IntValue TAX_PAYMENT_BASIS_POINTS =
        BUILDER.comment("Tax on /pay transfers in basis points (100 = 1%). Recipient bears it.")
            .defineInRange("tax.paymentBasisPoints", 100, 0, 5_000);

    public static final ModConfigSpec.LongValue TAX_PAYMENT_FREE_THRESHOLD =
        BUILDER.comment("Payments at or below this amount (major units) are tax-free.")
            .defineInRange("tax.paymentFreeThreshold", 10L, 0L, 1_000_000_000L);

    public static final ModConfigSpec.IntValue TAX_WEALTH_BASIS_POINTS =
        BUILDER.comment("Wealth tax per interval on EXCESS above the threshold (0 disables).")
            .defineInRange("tax.wealthBasisPoints", 0, 0, 1_000);

    public static final ModConfigSpec.LongValue TAX_WEALTH_THRESHOLD =
        BUILDER.comment("Balances above this (major units) are subject to wealth tax.")
            .defineInRange("tax.wealthThreshold", 100_000L, 0L, 90_000_000_000L);

    public static final ModConfigSpec.IntValue TAX_WEALTH_INTERVAL_TICKS =
        BUILDER.comment("How often the wealth-tax pass runs.")
            .defineInRange("tax.wealthIntervalTicks", 24_000, 20, 10_000_000);

    // ---------------------------------------------------------------- orders

    public static final ModConfigSpec.IntValue ORDER_FEE_BASIS_POINTS =
        BUILDER.comment("Fee on order fills in basis points (200 = 2%). Destroyed as a sink.")
            .defineInRange("order.feeBasisPoints", 200, 0, 5_000);

    public static final ModConfigSpec.IntValue ORDER_MAX_UNITS =
        BUILDER.comment("Maximum units per placed order.")
            .defineInRange("order.maxUnitsPerOrder", 2304, 1, 100_000);

    public static final ModConfigSpec.LongValue ORDER_MAX_UNIT_PRICE =
        BUILDER.comment("Cap for per-unit order prices (major units).")
            .defineInRange("order.maxUnitPrice", 10_000L, 1L, 90_000_000_000L);

    public static final ModConfigSpec.LongValue ORDER_COOLDOWN_MILLIS =
        BUILDER.comment("Minimum delay between order actions per player. 0 disables.")
            .defineInRange("order.cooldownMillis", 500L, 0, 60_000);

    // ----------------------------------------------------------------- stats

    public static final ModConfigSpec.IntValue STATS_SAMPLE_INTERVAL_TICKS =
        BUILDER.comment("How often an economy snapshot is recorded (600 = 30s).")
            .defineInRange("stats.sampleIntervalTicks", 600, 100, 240_000);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private MercatusConfig() {
    }

    /** Snapshot of currently loaded config as core-layer settings (in cents). */
    public static com.mercatus.core.service.EconomyService.Settings toSettings() {
        return new com.mercatus.core.service.EconomyService.Settings(
            STARTING_BALANCE.get() * 100L,
            MAX_BALANCE.get() * 100L,
            MAX_SINGLE_TRANSACTION.get() * 100L,
            TAX_PAYMENT_BASIS_POINTS.get(),
            TAX_PAYMENT_FREE_THRESHOLD.get() * 100L);
    }

    /** Market engine settings derived from config. */
    public static com.mercatus.core.market.MarketService.Settings toMarketSettings() {
        double halfLife = MARKET_REVERSION_HALF_LIFE_TICKS.get();
        return new com.mercatus.core.market.MarketService.Settings(
            MARKET_ELASTICITY.get(),
            MARKET_FLOOR_MULT.get(),
            MARKET_CEIL_MULT.get(),
            MARKET_SMOOTHING_ALPHA.get(),
            com.mercatus.core.market.PricingEngine.lambdaFromHalfLife(halfLife),
            MARKET_FEE_BASIS_POINTS.get(),
            MARKET_MAX_UNITS_PER_TRADE.get(),
            MARKET_INITIAL_POOL_UNITS.get(),
            MARKET_TRADE_COOLDOWN_MILLIS.get(),
            MARKET_TREND_WINDOW_TICKS.get());
    }

    public static int marketTickIntervalTicks() {
        return MARKET_UPDATE_INTERVAL_TICKS.get();
    }

    /** Shop engine settings derived from config. */
    public static com.mercatus.core.shop.ShopService.Settings toShopSettings() {
        return new com.mercatus.core.shop.ShopService.Settings(
            SHOP_FEE_BASIS_POINTS.get(),
            SHOP_MAX_UNITS_PER_TRADE.get(),
            SHOP_MAX_UNIT_PRICE.get() * 100L,
            SHOP_TRADE_COOLDOWN_MILLIS.get(),
            SHOP_MAX_DISTANCE_BLOCKS.get(),
            SHOP_LICENSE_FEE.get() * 100L);
    }

    /** Order book settings derived from config. */
    public static com.mercatus.core.orders.OrderBookService.Settings toOrderSettings() {
        return new com.mercatus.core.orders.OrderBookService.Settings(
            ORDER_FEE_BASIS_POINTS.get(),
            ORDER_MAX_UNITS.get(),
            ORDER_MAX_UNIT_PRICE.get() * 100L,
            ORDER_COOLDOWN_MILLIS.get());
    }

    /**
     * Parses configured custom goods ("minecraft:item=majorPrice").
     * Malformed lines are skipped (reported to log by caller).
     */
    public static java.util.List<com.mercatus.core.market.GoodRegistry.Good> customGoods() {
        java.util.List<com.mercatus.core.market.GoodRegistry.Good> out = new java.util.ArrayList<>();
        for (String line : CUSTOM_GOODS.get()) {
            int eq = line.lastIndexOf('=');
            if (eq <= 0 || eq == line.length() - 1) {
                continue;
            }
            String id = line.substring(0, eq).trim().toLowerCase();
            String pricePart = line.substring(eq + 1).trim();
            try {
                long major = Long.parseLong(pricePart);
                if (!id.contains(":")) {
                    id = "minecraft:" + id;
                }
                out.add(new com.mercatus.core.market.GoodRegistry.Good(
                    id, defaultDisplayName(id), Math.max(1L, major) * 100L));
            } catch (NumberFormatException ignored) {
                // skip malformed line
            }
        }
        return out;
    }

    private static String defaultDisplayName(String id) {
        String tail = id.substring(id.indexOf(':') + 1);
        String[] parts = tail.split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    public static String currencyName() {
        return CURRENCY_NAME.get();
    }

    public static String currencySymbol() {
        return CURRENCY_SYMBOL.get();
    }
}
