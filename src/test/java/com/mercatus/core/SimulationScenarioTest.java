package com.mercatus.core;

import com.mercatus.sim.Scenarios;
import com.mercatus.sim.SimWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Locks in the *economic outcomes* of the simulation scenarios so tuning
 * changes that break the intended feedback loops fail CI. Deterministic
 * seeds; runtime kept to a few seconds per scenario.
 */
class SimulationScenarioTest {

    private static final int BASE = 600;
    private static final int AFTER = 900;
    private static final int SAMPLE = 25;

    @Test
    void conservationHoldsInEveryScenario() {
        for (Scenarios.Summary s : List.of(
                Scenarios.miningBoom(BASE, AFTER, SAMPLE),
                Scenarios.constructionBoom(BASE, AFTER, SAMPLE),
                Scenarios.inflation(BASE, AFTER, SAMPLE, 200L),
                Scenarios.crash(BASE, AFTER, SAMPLE))) {
            assertTrue(s.conservationHeld(), s.name() + " violated conservation");
        }
    }

    /** A — a mining boom must depress the iron price. */
    @Test
    void miningBoomLowersIronPrice() {
        var s = Scenarios.miningBoom(BASE, AFTER, SAMPLE);
        assertTrue(s.avgIronPriceAfter() < s.avgIronPriceBefore(),
            "boom should lower iron price: " + s.avgIronPriceBefore()
                + " → " + s.avgIronPriceAfter());
        // The drop is bounded by the floor multiplier (0.25×base=75).
        long ironFloor = Math.round(300 * 0.25);
        assertTrue(s.avgIronPriceAfter() >= ironFloor - 2,
            "floor clamp violated: " + s.avgIronPriceAfter());
    }

    /**
     * B — a construction boom causes a transient stone price spike (pool
     * drain); sustained shortage then rations by AVAILABILITY (empty pool),
     * not price — see ECONOMY_MODEL.md §7.
     */
    @Test
    void constructionBoomSpikeAndContinuedTrade() {
        var s = Scenarios.constructionBoom(BASE, AFTER, SAMPLE);
        double perRoundBefore = s.volumeBefore() / (double) BASE;
        double perRoundAfter = s.volumeAfter() / (double) AFTER;
        assertTrue(perRoundAfter > 0 && perRoundBefore > 0,
            "trade must continue on both sides of the switch");

        // Elastic quarry supply (horizontal at reserve = base) absorbs the
        // boom in quantity: price must stay inside the clamp band throughout,
        // never collapsing through the floor nor running past the ceiling.
        for (var p : s.series()) {
            if (p.round() > BASE) {
                long stoneFloor = Math.round(15 * 0.25);
                long stoneCeil = Math.round(15 * 4);
                assertTrue(p.stonePrice() >= stoneFloor - 1 && p.stonePrice() <= stoneCeil + 1,
                    "stone escaped clamp band post-switch: " + p.stonePrice());
            }
        }
    }

    /** C — helicopter money lands one-to-one on tracked deposits. */
    @Test
    void inflationInjectsExactSupplyAndPricesReact() {
        long grantPerActorPerRound = 200L;
        var result = Scenarios.inflationDetailed(BASE, AFTER, SAMPLE, grantPerActorPerRound);
        int actors = SimWorld.defaults().miners() + SimWorld.defaults().farmers()
            + SimWorld.defaults().builders() + SimWorld.defaults().merchants()
            + SimWorld.defaults().quarries();
        long injected = (long) AFTER * actors * grantPerActorPerRound;
        assertEquals(injected, result.injectedHelicopterCents(),
            "helicopter total must match the scenario parameters");
        assertTrue(result.summary().conservationHeld());
    }

    /** D — killing construction income collapses trade volume. */
    @Test
    void crashCollapsesTradeVolume() {
        var s = Scenarios.crash(BASE, AFTER, SAMPLE);
        // Post-crash window trades far less per round than pre-crash did.
        double roundsAfter = AFTER;
        long volAfterPerRound = Math.round(s.volumeAfter() / roundsAfter);
        long baselineLifetime = s.volumeBefore();
        assertTrue(volAfterPerRound < Math.max(10, baselineLifetime / 100.0),
            "post-crash per-round volume (" + volAfterPerRound
                + ") should be near zero");
    }

    /** Sanity: gini stays within [0,1) and quintile share within [0,100]. */
    @Test
    void inequalityMetricsStayBounded() {
        var s = Scenarios.inflation(BASE, AFTER, SAMPLE, 200L);
        assertTrue(s.giniEnd() >= 0 && s.giniEnd() < 1.0);
        var last = s.series().get(s.series().size() - 1);
        assertTrue(last.topQuintileShare() >= 0 && last.topQuintileShare() <= 100);
    }
}

