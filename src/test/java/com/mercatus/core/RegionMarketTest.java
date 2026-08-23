package com.mercatus.core;

import com.mercatus.core.market.MarketService;
import com.mercatus.core.region.RegionDef;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.persist.json.JsonMarketStateRepository;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regional economies: independent books per region, geometric resolution,
 * and legacy persistence migration.
 */
class RegionMarketTest {

    private static final String IRON = "minecraft:iron_ingot";
    private static final String WHEAT = "minecraft:wheat";

    private EconomyService economy;
    private MarketService market;
    private UUID miner;   // sells iron
    private UUID farmer;  // sells wheat

    @BeforeEach
    void setUp() {
        economy = new EconomyService(new InMemoryAccountRepository(),
            new InMemoryLedgerRepository(),
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new EconomyService.Settings(100_000_00L, 1_000_000_000_00L, 10_000_000_00L));
        var registry = new com.mercatus.core.market.GoodRegistry();
        registry.register(new com.mercatus.core.market.GoodRegistry.Good(IRON, "Iron", 300L));
        registry.register(new com.mercatus.core.market.GoodRegistry.Good(WHEAT, "Wheat", 60L));
        market = newMarket(registry);
        miner = UUID.randomUUID();
        farmer = UUID.randomUUID();
        economy.getOrCreateAccount(miner, "Miner");
        economy.getOrCreateAccount(farmer, "Farmer");
    }

    private MarketService newMarket(com.mercatus.core.market.GoodRegistry registry) {
        return new MarketService(registry, noopRepo(),
            economy, Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new MarketService.Settings(0.0025, 0.25, 4.0, 0.15, 0.0, 200, 576, 64, 0, 600));
    }

    private static com.mercatus.core.market.MarketStateRepository noopRepo() {
        return new com.mercatus.core.market.MarketStateRepository() {
            @Override public void load(java.util.Map<String, com.mercatus.core.market.MarketState> into) { }
            @Override public void saveAll(java.util.Map<String, com.mercatus.core.market.MarketState> states) { }
        };
    }

    // ---------------------------------------------------------- resolver math

    @Test
    void resolverPicksNearestContainingRegion() {
        var regions = List.of(
            new RegionDef(UUID.randomUUID(), "mining", "minecraft:overworld", 0, 0, 500),
            new RegionDef(UUID.randomUUID(), "outpost", "minecraft:overworld", 400, 0, 300));
        assertEquals("mining", RegionDef.resolve(regions, "minecraft:overworld", -100, 0));
        assertEquals("outpost", RegionDef.resolve(regions, "minecraft:overworld", 450, 10));
        assertEquals("global", RegionDef.resolve(regions, "minecraft:overworld", 900, 900),
            "outside all zones → global market");
        assertEquals("global", RegionDef.resolve(regions, "minecraft:the_nether", 0, 0),
            "other dimensions → global market");
    }

    // ------------------------------------------------------ regional divergence

    @Test
    void sameGoodTradesIndependentlyPerRegion() {
        // Flood iron in the mining region only.
        market.sell(miner, "mining", IRON, 300);
        long miningPrice = market.quote("mining", IRON).orElseThrow().midCents();
        long farmPrice = market.quote("farm", IRON).orElseThrow().midCents();
        long globalPrice = market.quote(IRON).orElseThrow().midCents();

        assertTrue(miningPrice < 300, "selling must depress the local price");
        assertEquals(farmPrice, globalPrice,
            "untouched regions must stay at base until traded");

        // Buying in another region does not touch mining's pool.
        long farmPoolBefore = market.stateOf("farm", IRON).orElseThrow().getPoolCount();
        market.buy(farmer, "farm", IRON, 5);
        assertEquals(farmPoolBefore - 5, market.stateOf("farm", IRON).orElseThrow().getPoolCount());
        assertEquals(64 + 300, market.stateOf("mining", IRON).orElseThrow().getPoolCount());
    }

    @Test
    void regionalTrendsAreIndependent() {
        market.sell(miner, "mining", IRON, 200);
        for (int t = 0; t < 3; t++) {
            market.tick();
        }
        var miningTrend = market.trendPct("mining", IRON);
        assertTrue(miningTrend.isPresent(),
            "a traded region must accumulate sampled history");
        assertTrue(market.trendPct("farm", IRON).isEmpty(),
            "an untouched region must have no price history");
        // With reversion disabled in this fixture the flooded price stays put:
        assertEquals(0.0, miningTrend.orElseThrow(), 0.02);
    }

    @Test
    void topTradedSupportsRegionalScope() {
        market.sell(miner, "mining", IRON, 30);
        market.sell(farmer, "farm", WHEAT, 40);
        market.sell(farmer, "farm", IRON, 10);
        assertEquals(IRON, market.topTraded("mining", 1).get(0).getKey());
        assertEquals(WHEAT, market.topTraded("farm", 1).get(0).getKey());
        // Global aggregate sums the same good across regions: 30 + 10 iron.
        assertEquals(40L, market.topTraded(2).stream()
            .filter(e -> e.getKey().equals(IRON)).findFirst().orElseThrow().getValue());
    }

    // ------------------------------------------------------------- persistence

    @Test
    void legacyKeysMigrateToGlobalRegion(@TempDir Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("markets_legacy.json");
        java.nio.file.Files.writeString(file,
            "{\"minecraft:iron_ingot\":{\"goodId\":\"minecraft:iron_ingot\"," +
            "\"netStock\":250.0,\"smoothedMultiplier\":0.9,\"poolCount\":77," +
            "\"volumeSoldUnits\":300,\"volumeBoughtUnits\":50,\"lastUpdatedEpochMs\":1}}");

        var repo = new JsonMarketStateRepository(file);
        var states = new java.util.LinkedHashMap<String, com.mercatus.core.market.MarketState>();
        repo.load(states);

        var st = states.get("global|minecraft:iron_ingot");
        org.junit.jupiter.api.Assertions.assertNotNull(st,
            "legacy bare-itemId keys must land in the global region");
        assertEquals(77, st.getPoolCount());
        assertEquals(250.0, st.getNetStock(), 1e-9);

        // Composite keys round-trip untouched.
        states.put("mining|minecraft:iron_ingot",
            new com.mercatus.core.market.MarketState("minecraft:iron_ingot", 1L));
        repo.saveAll(states);
        String json = java.nio.file.Files.readString(file);
        assertTrue(json.contains("global|minecraft:iron_ingot"));
        assertTrue(json.contains("mining|minecraft:iron_ingot"));
    }
}
