package com.mercatus.sim;

import com.mercatus.core.account.Account;
import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.market.MarketService;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.core.tx.TxType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Headless economy world for balance simulation. Deterministic: a fixed seed
 * drives every actor decision, so identical parameters reproduce identical
 * runs. One sim round = one market tick + one pass of actor decisions.
 *
 * Roles model the loop from the spec:
 * <ul>
 *   <li>MINER — produces iron, sells it, buys wheat (food consumer).</li>
 *   <li>FARMER — produces wheat, sells it, buys iron (tool consumer).</li>
 *   <li>BUILDER — consumes stone+iron per project; projects pay out money
 *       from an external source (the construction industry).</li>
 *   <li>MERCHANT — mean-reversion scalper: buys below its EMA, sells above,
 *       adding two-sided liquidity.</li>
 * </ul>
 */
public final class SimWorld {

    public static final String IRON = "minecraft:iron_ingot";
    public static final String WHEAT = "minecraft:wheat";
    public static final String STONE = "minecraft:stone";

    /** Tunable world parameters. */
    public record Params(
        int miners, int farmers, int builders, int merchants, int quarries,
        long startingGrantCents,
        double minerProductionRate,     // units/round/actor
        double farmerProductionRate,
        double builderProjectInterval,  // probability of starting a project per round
        int projectStoneUnits,
        int projectIronUnits,
        long projectPayoutCents,
        long foodBudgetCents,           // max a worker pays per wheat unit
        long toolBudgetCents,           // max a builder pays per iron unit
        double merchantMargin,          // trade band around EMA
        double elasticity,
        double reversionLambda
    ) { }

    public static Params defaults() {
        return new Params(
            6, 6, 8, 4, 8,
            50_000_00L,
            2.0, 2.0,
            0.10,
            32, 8, 40_000_00L,
            5_00L, 8_00L,
            0.06,
            0.0025, 0.001);
    }

    private static final class Actor {
        final UUID id;
        final String name;
        final Role role;
        final Random rng;
        double ema;                       // merchants only
        int projectProgressStone, projectProgressIron;
        boolean inProject;

        Actor(UUID id, String name, Role role, long seed) {
            this.id = id;
            this.name = name;
            this.role = role;
            this.rng = new Random(seed);
            this.ema = -1;
        }
    }

    enum Role { MINER, FARMER, BUILDER, MERCHANT, QUARRY }

    public final EconomyService economy;
    public final MarketService market;
    private final Map<UUID, Actor> actors = new HashMap<>();
    private final Map<UUID, Map<String, Long>> inventory = new HashMap<>();
    private final List<Actor> order = new ArrayList<>();
    private final Params p;
    private final Clock clock = Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC);
    private long round;
    /** Mutable at runtime so scenarios can shock production/payouts. */
    private double minerProductionRate;
    private long projectPayoutCents;

    public SimWorld(Params params) {
        this.p = params;
        this.minerProductionRate = params.minerProductionRate();
        this.projectPayoutCents = params.projectPayoutCents();
        var accounts = new InMemoryAccountRepository();
        this.ledgerRepo = new InMemoryLedgerRepository();
        this.economy = new EconomyService(accounts, ledgerRepo, clock,
            new EconomyService.Settings(p.startingGrantCents(),
                1_000_000_000_00L, 10_000_000_00L));
        var registry = new GoodRegistry();
        registry.register(new GoodRegistry.Good(IRON, "Iron", 300L));
        registry.register(new GoodRegistry.Good(WHEAT, "Wheat", 60L));
        registry.register(new GoodRegistry.Good(STONE, "Stone", 15L));
        this.market = new MarketService(registry,
            new MarketStateRepo(), economy, clock,
            new MarketService.Settings(p.elasticity(), 0.25, 4.0, 0.15,
                p.reversionLambda(), 200, 5_000, 256, 0, 600));

        for (int i = 0; i < p.miners(); i++) {
            spawn("miner" + i, Role.MINER);
        }
        for (int i = 0; i < p.farmers(); i++) {
            spawn("farmer" + i, Role.FARMER);
        }
        for (int i = 0; i < p.builders(); i++) {
            spawn("builder" + i, Role.BUILDER);
        }
        for (int i = 0; i < p.merchants(); i++) {
            spawn("merchant" + i, Role.MERCHANT);
        }
        for (int i = 0; i < p.quarries(); i++) {
            spawn("quarry" + i, Role.QUARRY);
        }
    }

    private final InMemoryLedgerRepository ledgerRepo;

    // --------------------------------------------------- scenario mutators

    public void setMinerProductionRate(double rate) {
        this.minerProductionRate = rate;
    }

    /**
     * Zeroes payouts to simulate industry death. NOTE: the project-start
     * interval is deliberately left running — builders keep *attempting*
     * projects and burn savings on materials, which is what produces the
     * volume collapse scenario D asserts.
     */
    public void setProjectPayout(long cents) {
        this.projectPayoutCents = cents;
    }

    /** Spawns a new actor mid-run (e.g. workers entering a boom industry). */
    public UUID spawnActor(Role role) {
        String name = role.name().toLowerCase() + "_late" + round + "_" + order.size();
        spawn(name, role);
        return order.get(order.size() - 1).id;
    }

    public UUID[] allActorIds() {
        return order.stream().map(a -> a.id).toArray(UUID[]::new);
    }

    private void spawn(String name, Role role) {
        UUID id = UUID.nameUUIDFromBytes(name.getBytes());
        economy.getOrCreateAccount(id, name);
        actors.put(id, new Actor(id, name, role, name.hashCode() * 31L + 7L));
        inventory.put(id, new HashMap<>());
        order.add(actors.get(id));
    }

    // ------------------------------------------------------------- one round

    public void step() {
        round++;
        for (Actor a : order) {
            try {
                switch (a.role) {
                    case MINER -> actProducer(a, IRON, WHEAT, minerProductionRate,
                        3_00L, p.foodBudgetCents());
                    case FARMER -> actProducer(a, WHEAT, IRON, p.farmerProductionRate(),
                        60L, p.toolBudgetCents());
                    case QUARRY -> actProducer(a, STONE, WHEAT, p.farmerProductionRate(),
                        15L /*reserve = base: producer discipline*/, p.foodBudgetCents());
                    case BUILDER -> actBuilder(a);
                    case MERCHANT -> actMerchant(a, IRON);
                }
            } catch (EconomyException actorPricedOut) {
                // Actors react to prices; rejections are part of the simulation.
            }
        }
        market.tick();
    }

    /** Produces, sells surplus above reserve price, buys subsistence good. */
    private void actProducer(Actor a, String produceId, String consumeId,
                             double rate, long reserveCents, long budgetCents) {
        double effective = (a.role == Role.MINER ? minerProductionRate : rate);
        double carry = effective + a.rng.nextDouble();
        addUnits(a.id, produceId, (long) Math.floor(carry));
        long price = midOf(produceId);
        long held = units(a.id, produceId);
        if (price >= reserveCents && held > 0) {
            market.sell(a.id, produceId, (int) held);
            setUnits(a.id, produceId, 0);
        } else if (held > 5_000) {
            // Storage-cost emergency dump after extreme hoarding only.
            // Clamped to the market's per-trade cap (5000 in sim settings)
            // so the sale can't reject and leave the actor hoarding forever.
            int dump = (int) Math.min(held, 5_000L);
            market.sell(a.id, produceId, dump);
            setUnits(a.id, produceId, held - dump);
        }
        if (a.rng.nextDouble() < 0.5 && economy.balanceOf(a.id) > budgetCents) {
            try {
                market.buy(a.id, consumeId, 1 + a.rng.nextInt(3));
            } catch (EconomyException ignored) {
                // priced out this round
            }
        }
    }

    private void actBuilder(Actor a) {
        if (!a.inProject && a.rng.nextDouble() < p.builderProjectInterval()) {
            a.inProject = true;
            a.projectProgressStone = 0;
            a.projectProgressIron = 0;
        }
        if (!a.inProject) {
            return;
        }
        buyUpTo(a, STONE, p.projectStoneUnits(), projectPayoutCents / 64);
        buyUpTo(a, IRON, p.projectIronUnits(), projectPayoutCents / 8);
        if (units(a.id, STONE) >= p.projectStoneUnits()
                && units(a.id, IRON) >= p.projectIronUnits()) {
            takeUnits(a.id, STONE, p.projectStoneUnits());
            takeUnits(a.id, IRON, p.projectIronUnits());
            if (projectPayoutCents > 0) { // industry dead → work goes unpaid
                economy.deposit(a.id, projectPayoutCents, TxType.ADMIN_GRANT,
                    "project payout", null);
            }
            a.inProject = false;
        }
    }

    private void buyUpTo(Actor a, String itemId, int target, long maxUnitPrice) {
        long held = units(a.id, itemId);
        if (held >= target) {
            return;
        }
        long price = midOf(itemId);
        if (price == 0 || price > maxUnitPrice) {
            return; // priced out — builders wait or abandon (behavior response)
        }
        int affordable = (int) Math.min(target - held,
            economy.balanceOf(a.id) / Math.max(1, price));
        if (affordable <= 0) {
            return;
        }
        try {
            market.buy(a.id, itemId, affordable);
        } catch (EconomyException ignored) {
            // pool empty / caps
        }
    }

    /** Merchant scalps around its own EMA on iron, both sides capped. */
    private void actMerchant(Actor a, String itemId) {
        long price = midOf(itemId);
        a.ema = a.ema < 0 ? price : a.ema + 0.05 * (price - a.ema);
        long held = units(a.id, itemId);
        if (price > a.ema * (1 + p.merchantMargin()) && held > 0) {
            market.sell(a.id, itemId, (int) Math.min(held, 10));
            takeUnits(a.id, itemId, (int) Math.min(held, 10));
        } else if (price < a.ema * (1 - p.merchantMargin())
                && economy.balanceOf(a.id) > price * 10) {
            try {
                market.buy(a.id, itemId, 10);
            } catch (EconomyException ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- metrics

    public long round() {
        return round;
    }

    public long midOf(String itemId) {
        return market.quote(itemId).map(MarketService.Quote::midCents).orElse(0L);
    }

    public long totalSupply() {
        return economy.totalSupplyCents();
    }

    public long lifetimeMarketVolume() {
        long v = 0;
        for (var st : market.statesView().values()) {
            v += st.getVolumeSoldUnits() + st.getVolumeBoughtUnits();
        }
        return v;
    }

    /** Gini coefficient over wallet balances (0 = equal, 1 = maximal). */
    public double gini() {
        List<Long> xs = economy.allAccounts().stream().map(Account::balanceCents)
            .sorted().toList();
        int n = xs.size();
        if (n == 0) {
            return 0;
        }
        long sum = xs.stream().mapToLong(Long::longValue).sum();
        if (sum == 0) {
            return 0;
        }
        double cum = 0;
        int i = 1;
        for (long x : xs) {
            cum += i++ * (double) x;
        }
        return (2 * cum) / (n * (double) sum) - (n + 1.0) / n;
    }

    /** Share of total supply held by the richest quintile, in percent. */
    public double topQuintileSharePercent() {
        List<Long> xs = economy.allAccounts().stream().map(Account::balanceCents)
            .sorted(java.util.Collections.reverseOrder()).toList();
        long sum = xs.stream().mapToLong(Long::longValue).sum();
        if (sum == 0) {
            return 0;
        }
        int k = Math.max(1, xs.size() / 5);
        long top = 0;
        for (int i = 0; i < k; i++) {
            top += xs.get(i);
        }
        return top * 100.0 / sum;
    }

    /** Global conservation check against the full in-memory journal. */
    public boolean conservationHolds() {
        long credits = ledgerRepo.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledgerRepo.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        return credits - debits == totalSupply();
    }

    private java.util.stream.Stream<LedgerEntry> ledgerStream() {
        return ledgerRepo.stream();
    }

    private void addUnits(UUID id, String item, long n) {
        inventory.get(id).merge(item, n, Long::sum);
    }

    private long units(UUID id, String item) {
        return inventory.get(id).getOrDefault(item, 0L);
    }

    private void setUnits(UUID id, String item, long n) {
        inventory.get(id).put(item, n);
    }

    private void takeUnits(UUID id, String item, int qty) {
        inventory.get(id).merge(item, -(long) qty, Long::sum);
    }

    private static final class MarketStateRepo
            implements com.mercatus.core.market.MarketStateRepository {
        @Override public void load(java.util.Map<String, com.mercatus.core.market.MarketState> into) { }
        @Override public void saveAll(java.util.Map<String, com.mercatus.core.market.MarketState> states) { }
    }
}
