package com.mercatus.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Scenario drivers A–D from the design spec. Every run is deterministic and
 * returns a time series plus headline before/after metrics so elasticity,
 * reversion, and fee constants can be tuned from data.
 */
public final class Scenarios {

    /** One sampled point in a scenario run. */
    public record Point(long round, long supplyCents,
                        long ironPrice, long wheatPrice, long stonePrice,
                        double gini, double topQuintileShare, long lifetimeVolume) { }

    /** Headline summary of a run. */
    public record Summary(
        String name,
        List<Point> series,
        long avgIronPriceBefore, long avgIronPriceAfter,
        long avgStonePriceBefore, long avgStonePriceAfter,
        long volumeBefore,          // lifetime volume at the switch
        long volumeAfter,           // volume accumulated after the switch
        long supplyStart, long supplyEnd,
        long peakStoneAfterSwitch,
        double giniEnd,
        boolean conservationHeld) { }

    /** Optional hooks a scenario can install. */
    interface Script {
        /** Fired once when the baseline ends. */
        default void onSwitch(SimWorld world) { }
        /** Fired after every post-switch step. */
        default void afterStep(SimWorld world, long round) { }
    }

    private Scenarios() {
    }

    public static Summary run(String name, SimWorld.Params params,
                              int baselineRounds, int afterRounds, int sampleEvery,
                              Script script) {
        SimWorld world = new SimWorld(params);
        List<Point> series = new ArrayList<>();
        long volAtSwitch = 0;
        long ironBefore = 0, ironAfter = 0, stoneBefore = 0, stoneAfter = 0;
        int beforeSamples = 0, afterSamples = 0;
        long supplyStart = 0, supplyEnd = 0;
        boolean conservation = true;
        long peakStone = 0;

        int total = baselineRounds + afterRounds;
        for (int r = 1; r <= total; r++) {
            if (r == baselineRounds + 1 && script != null) {
                script.onSwitch(world);
                volAtSwitch = world.lifetimeMarketVolume();
            }
            world.step();
            if (script != null && r > baselineRounds) {
                script.afterStep(world, r);
            }
            if (r > baselineRounds) {
                long sp = world.midOf(SimWorld.STONE);
                if (sp > peakStone) {
                    peakStone = sp;
                }
            }
            if (r == 1) {
                supplyStart = world.totalSupply();
            }
            if (r % sampleEvery == 0 || r == total || r == baselineRounds) {
                Point pt = new Point(r, world.totalSupply(),
                    world.midOf(SimWorld.IRON), world.midOf(SimWorld.WHEAT),
                    world.midOf(SimWorld.STONE),
                    world.gini(), world.topQuintileSharePercent(),
                    world.lifetimeMarketVolume());
                series.add(pt);
                if (r <= baselineRounds) {
                    ironBefore += pt.ironPrice();
                    stoneBefore += pt.stonePrice();
                    beforeSamples++;
                } else {
                    ironAfter += pt.ironPrice();
                    stoneAfter += pt.stonePrice();
                    afterSamples++;
                }
            }
            if (r % 250 == 0 && !world.conservationHolds()) {
                conservation = false;
            }
        }
        supplyEnd = world.totalSupply();
        conservation &= world.conservationHolds();

        return new Summary(name, series, div(ironBefore, beforeSamples),
            div(ironAfter, afterSamples), div(stoneBefore, beforeSamples),
            div(stoneAfter, afterSamples), volAtSwitch,
            world.lifetimeMarketVolume() - volAtSwitch,
            supplyStart, supplyEnd, peakStone, world.gini(), conservation);
    }

    // ------------------------------------------------------------- scenarios

    /** A — Mining boom: miners triple production at the switch. */
    public static Summary miningBoom(int baseline, int after, int sampleEvery) {
        var base = SimWorld.defaults();
        return run("A_mining_boom", base, baseline, after, sampleEvery,
            new Script() {
                @Override public void onSwitch(SimWorld w) {
                    w.setMinerProductionRate(base.minerProductionRate() * 3);
                }
            });
    }

    /** B — Construction boom: three waves of builders enter at the switch. */
    public static Summary constructionBoom(int baseline, int after, int sampleEvery) {
        return run("B_construction_boom", SimWorld.defaults(),
            baseline, after, sampleEvery,
            new Script() {
                @Override public void onSwitch(SimWorld w) {
                    for (int i = 0; i < SimWorld.defaults().builders() * 3; i++) {
                        w.spawnActor(SimWorld.Role.BUILDER);
                    }
                }
            });
    }

    /** C — Inflation: continuous helicopter grants after the switch. */
    public static Summary inflation(int baseline, int after, int sampleEvery,
                                    long grantPerActorPerRoundCents) {
        return inflationDetailed(baseline, after, sampleEvery,
            grantPerActorPerRoundCents).summary();
    }

    public record InflationResult(Summary summary, long injectedHelicopterCents) { }

    /** Variant that reports exactly how much helicopter money was injected. */
    public static InflationResult inflationDetailed(int baseline, int after,
                                                    int sampleEvery,
                                                    long grantPerActorPerRoundCents) {
        final long[] total = {0};
        Summary s = run("C_inflation", SimWorld.defaults(), baseline, after, sampleEvery,
            new Script() {
                @Override public void afterStep(SimWorld w, long round) {
                    for (UUID id : w.allActorIds()) {
                        w.economy.deposit(id, grantPerActorPerRoundCents,
                            com.mercatus.core.tx.TxType.DEPOSIT, "helicopter", null);
                        total[0] += grantPerActorPerRoundCents;
                    }
                }
            });
        return new InflationResult(s, total[0]);
    }

    /** D — Economic crash: construction payouts stop at the switch. */
    public static Summary crash(int baseline, int after, int sampleEvery) {
        return run("D_crash", SimWorld.defaults(), baseline, after, sampleEvery,
            new Script() {
                @Override public void onSwitch(SimWorld w) {
                    w.setProjectPayout(0);
                }
            });
    }

    private static long div(long a, long b) {
        return b == 0 ? 0 : a / b;
    }
}

