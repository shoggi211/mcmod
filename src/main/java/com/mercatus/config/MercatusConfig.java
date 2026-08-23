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

    public static final ModConfigSpec SPEC = BUILDER.build();

    private MercatusConfig() {
    }

    /** Snapshot of currently loaded config as core-layer settings (in cents). */
    public static com.mercatus.core.service.EconomyService.Settings toSettings() {
        return new com.mercatus.core.service.EconomyService.Settings(
            STARTING_BALANCE.get() * 100L,
            MAX_BALANCE.get() * 100L,
            MAX_SINGLE_TRANSACTION.get() * 100L);
    }

    public static String currencyName() {
        return CURRENCY_NAME.get();
    }

    public static String currencySymbol() {
        return CURRENCY_SYMBOL.get();
    }
}
