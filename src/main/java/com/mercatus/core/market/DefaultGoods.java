package com.mercatus.core.market;

import java.util.List;

/**
 * Starter goods catalog. Base prices are in minor units ("cents") and are
 * meant as rough value anchors — the market moves them from there based on
 * actual activity. Servers override via config; this list is only the
 * bootstrap so a fresh world has a functioning market immediately.
 */
public final class DefaultGoods {

    /** id, display name, base price in cents ($X.YZ). */
    private static final List<GoodRegistry.Good> DEFAULTS = List.of(
        // Metals & ores
        new GoodRegistry.Good("minecraft:iron_ingot", "Iron Ingot", 3_00),
        new GoodRegistry.Good("minecraft:raw_iron", "Raw Iron", 2_00),
        new GoodRegistry.Good("minecraft:copper_ingot", "Copper Ingot", 1_20),
        new GoodRegistry.Good("minecraft:gold_ingot", "Gold Ingot", 7_50),
        new GoodRegistry.Good("minecraft:diamond", "Diamond", 600),
        new GoodRegistry.Good("minecraft:coal", "Coal", 80),
        new GoodRegistry.Good("minecraft:redstone", "Redstone Dust", 1_50),
        new GoodRegistry.Good("minecraft:lapis_lazuli", "Lapis Lazuli", 2_00),
        new GoodRegistry.Good("minecraft:emerald", "Emerald", 45_00),
        new GoodRegistry.Good("minecraft:netherite_scrap", "Netherite Scrap", 3500),
        // Agriculture & food
        new GoodRegistry.Good("minecraft:wheat", "Wheat", 60),
        new GoodRegistry.Good("minecraft:carrot", "Carrot", 50),
        new GoodRegistry.Good("minecraft:potato", "Potato", 50),
        new GoodRegistry.Good("minecraft:sugar_cane", "Sugar Cane", 40),
        new GoodRegistry.Good("minecraft:pumpkin", "Pumpkin", 1_50),
        new GoodRegistry.Good("minecraft:melon_slice", "Melon Slice", 20),
        new GoodRegistry.Good("minecraft:bread", "Bread", 1_20),
        new GoodRegistry.Good("minecraft:cooked_beef", "Steak", 2_40),
        new GoodRegistry.Good("minecraft:apple", "Apple", 1_80),
        new GoodRegistry.Good("minecraft:egg", "Egg", 30),
        // Building materials
        new GoodRegistry.Good("minecraft:oak_log", "Oak Log", 1_00),
        new GoodRegistry.Good("minecraft:spruce_log", "Spruce Log", 1_00),
        new GoodRegistry.Good("minecraft:stone", "Stone", 15),
        new GoodRegistry.Good("minecraft:cobblestone", "Cobblestone", 10),
        new GoodRegistry.Good("minecraft:sand", "Sand", 20),
        new GoodRegistry.Good("minecraft:glass", "Glass", 60),
        new GoodRegistry.Good("minecraft:clay_ball", "Clay Ball", 30),
        // Mob drops & misc
        new GoodRegistry.Good("minecraft:leather", "Leather", 2_50),
        new GoodRegistry.Good("minecraft:string", "String", 80),
        new GoodRegistry.Good("minecraft:bone", "Bone", 70),
        new GoodRegistry.Good("minecraft:gunpowder", "Gunpowder", 3_00),
        new GoodRegistry.Good("minecraft:ender_pearl", "Ender Pearl", 12_00),
        new GoodRegistry.Good("minecraft:blaze_rod", "Blaze Rod", 15_00),
        new GoodRegistry.Good("minecraft:slime_ball", "Slime Ball", 4_00)
    );

    private DefaultGoods() {
    }

    public static void registerInto(GoodRegistry registry) {
        for (GoodRegistry.Good g : DEFAULTS) {
            if (!registry.contains(g.id())) {
                registry.register(g);
            }
        }
    }

    public static List<GoodRegistry.Good> defaults() {
        return DEFAULTS;
    }
}
