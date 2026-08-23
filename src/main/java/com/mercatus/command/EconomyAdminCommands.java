package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.config.MercatusConfig;
import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.TxType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.players.NameAndId;

import java.util.Collection;
import java.util.UUID;

/**
 * Operator commands under /economy (gamemaster permission level, vanilla op 2).
 * give/take create or destroy currency and are journalled with explicit
 * source/sink types so inflation stays auditable.
 */
public final class EconomyAdminCommands {

    private EconomyAdminCommands() {
    }

    public static void register(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("economy")
            .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)
                && com.mercatus.EconomyRuntime.isRunning())
            .then(Commands.literal("give")
                .then(Commands.argument("player", GameProfileArgument.gameProfile())
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                        .executes(EconomyAdminCommands::give))))
            .then(Commands.literal("take")
                .then(Commands.argument("player", GameProfileArgument.gameProfile())
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                        .executes(EconomyAdminCommands::take))))
            .then(Commands.literal("set")
                .then(Commands.argument("player", GameProfileArgument.gameProfile())
                    .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                        .executes(EconomyAdminCommands::set))))
            .then(Commands.literal("stats").executes(EconomyAdminCommands::stats))
            .then(Commands.literal("reload").executes(EconomyAdminCommands::reload))
            .then(Commands.literal("wealth").executes(EconomyAdminCommands::wealth))
            .then(Commands.literal("tax").executes(EconomyAdminCommands::taxInfo))
            .then(Commands.literal("history")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 60))
                    .executes(EconomyAdminCommands::history)))
            .then(Commands.literal("export").executes(EconomyAdminCommands::exportCsv))
            .then(Commands.literal("audit")
                .then(Commands.argument("player", GameProfileArgument.gameProfile())
                    .executes(EconomyAdminCommands::audit)))
            .then(Commands.literal("region")
                .then(Commands.literal("list").executes(EconomyAdminCommands::regionList))
                .then(Commands.literal("create")
                    .then(Commands.argument("key", StringArgumentType.word())
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                            .then(Commands.argument("z", IntegerArgumentType.integer())
                                .then(Commands.argument("radius", IntegerArgumentType.integer(2))
                                    .executes(EconomyAdminCommands::regionCreate))))))
                .then(Commands.literal("remove")
                    .then(Commands.argument("key", StringArgumentType.word())
                        .executes(EconomyAdminCommands::regionRemove))))
            .then(Commands.literal("setbaseprice")
                .then(Commands.argument("good", StringArgumentType.word())
                    .suggests(MarketCommands.GOOD_SUGGESTIONS)
                    .then(Commands.argument("majorPrice", IntegerArgumentType.integer(1))
                        .executes(EconomyAdminCommands::setBasePrice))))
            .then(Commands.literal("marketpool")
                .then(Commands.argument("good", StringArgumentType.word())
                    .suggests(MarketCommands.GOOD_SUGGESTIONS)
                    .then(Commands.argument("count", IntegerArgumentType.integer(0))
                        .executes(EconomyAdminCommands::marketPool)))));
    }

    /**
     * Runtime base-price override. Config remains the source of truth across
     * restarts; this is a live tuning lever.
     */
    private static int setBasePrice(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String goodId = StringArgumentType.getString(ctx, "good").toLowerCase();
        long major = IntegerArgumentType.getInteger(ctx, "majorPrice");
        try {
            if (com.mercatus.market.MarketController.resolveItem(goodId).isEmpty()
                    && !EconomyRuntime.market().registry().contains(goodId)) {
                ctx.getSource().sendFailure(Component.literal(
                    "Unknown item: " + goodId));
                return 0;
            }
            GoodRegistry registry = EconomyRuntime.market().registry();
            String display = registry.find(goodId)
                .map(GoodRegistry.Good::displayName)
                .orElseGet(() -> {
                    String tail = goodId.contains(":") ? goodId.substring(goodId.indexOf(':') + 1) : goodId;
                    StringBuilder sb = new StringBuilder();
                    for (String p : tail.split("_")) {
                        if (!p.isEmpty()) {
                            if (!sb.isEmpty()) {
                                sb.append(' ');
                            }
                            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
                        }
                    }
                    return sb.toString();
                });
            registry.upsert(new GoodRegistry.Good(goodId, display, major * 100L));
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Base price of " + goodId + " set to " + EconomyRuntime.format(major * 100L)
                    + " (runtime only; persist in config for permanence)."), true);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException e) {
            ctx.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    /** Admin liquidity lever: set a market pool to an exact size. */
    private static int marketPool(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String goodId = StringArgumentType.getString(ctx, "good");
        long count = IntegerArgumentType.getInteger(ctx, "count");
        try {
            if (EconomyRuntime.market().registry().find(goodId).isEmpty()) {
                ctx.getSource().sendFailure(Component.literal("Unknown good: " + goodId));
                return 0;
            }
            EconomyRuntime.market().adminSetPool(goodId, count);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Pool for " + goodId + " set to " + count + " units."), true);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    private static int give(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return withSingleTarget(ctx, (svc, id, name, cents) -> {
            svc.deposit(id, cents, TxType.ADMIN_GRANT, "admin grant", null);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Gave " + EconomyRuntime.format(cents) + " to " + name), true);
            return 1;
        });
    }

    private static int take(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return withSingleTarget(ctx, (svc, id, name, cents) -> {
            svc.withdraw(id, cents, TxType.ADMIN_TAKE, "admin take", null);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Took " + EconomyRuntime.format(cents) + " from " + name), true);
            return 1;
        });
    }

    /** set = adjust by the delta using explicit creation/destruction types. */
    private static int set(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return withSingleTarget(ctx, (svc, id, name, cents) -> {
            long current = svc.balanceOf(id);
            if (cents > current) {
                svc.deposit(id, cents - current, TxType.ADMIN_GRANT, "admin set balance", null);
            } else if (cents < current) {
                svc.withdraw(id, current - cents, TxType.ADMIN_TAKE, "admin set balance", null);
            }
            ctx.getSource().sendSuccess(() -> Component.literal(
                name + " now has " + EconomyRuntime.format(cents)), true);
            return 1;
        });
    }

    private static int stats(CommandContext<CommandSourceStack> ctx) {
        try {
            EconomyService svc = EconomyRuntime.svc();
            StringBuilder sb = new StringBuilder("=== Mercatus economy ===\n"
                + "Currency: " + MercatusConfig.currencyName() + "\n"
                + "Total supply: " + EconomyRuntime.format(svc.totalSupplyCents()) + "\n"
                + "Accounts: " + svc.accountCount() + "\n"
                + "Ledger entries: " + svc.ledgerSize() + "\n");

            long created = svc.createdByType().values().stream()
                .mapToLong(Long::longValue).sum();
            long destroyed = svc.destroyedByType().values().stream()
                .mapToLong(Long::longValue).sum();
            sb.append("Created since start:  ").append(EconomyRuntime.format(created)).append('\n')
              .append("Destroyed since start: ").append(EconomyRuntime.format(destroyed)).append('\n')
              .append("Transactions (last hour): ").append(svc.transactionsLastHour()).append('\n');

            var supplyTrend = svc.supplyTrendPct(
                MercatusConfig.MARKET_TREND_WINDOW_TICKS.get(), EconomyRuntime.tickSeq());
            if (supplyTrend.isPresent()) {
                sb.append("Supply trend: ")
                    .append(Math.round(supplyTrend.get() * 100.0)).append("% over window\n");
            }

            svc.createdByType().entrySet().stream()
                .sorted(java.util.Map.Entry.<com.mercatus.core.tx.TxType, Long>comparingByValue().reversed())
                .limit(3)
                .forEach(e -> sb.append("  + ").append(e.getKey()).append(": ")
                    .append(EconomyRuntime.format(e.getValue())).append('\n'));
            svc.destroyedByType().entrySet().stream()
                .sorted(java.util.Map.Entry.<com.mercatus.core.tx.TxType, Long>comparingByValue().reversed())
                .limit(3)
                .forEach(e -> sb.append("  - ").append(e.getKey()).append(": ")
                    .append(EconomyRuntime.format(e.getValue())).append('\n'));

            var market = EconomyRuntime.market();
            var top = market.topTraded(3);
            if (!top.isEmpty()) {
                sb.append("Most traded: ");
                for (var e : top) {
                    sb.append(e.getKey()).append(" (").append(e.getValue()).append("u) ");
                }
                sb.append('\n');
            }
            final MutableComponent[] holder = new MutableComponent[1];
            holder[0] = Component.literal(sb.toString());
            // Append clickable movers summary.
            java.util.List<com.mercatus.core.market.GoodRegistry.Good> goods =
                new java.util.ArrayList<>(market.registry().all());
            record Mv(String id, double pct) { }
            java.util.List<Mv> mv = new java.util.ArrayList<>();
            for (var g : goods) {
                market.trendPct(g.id()).ifPresent(p -> mv.add(new Mv(g.id(), p)));
            }
            if (!mv.isEmpty()) {
                mv.sort((a, b) -> Double.compare(b.pct(), a.pct()));
                Mv topRiser = mv.get(0);
                Mv topFaller = mv.get(mv.size() - 1);
                MutableComponent movers = Component.literal("Top riser: ")
                    .withStyle(net.minecraft.ChatFormatting.DARK_GRAY)
                    .append(Component.literal(topRiser.id() + " "
                        + (Math.round(topRiser.pct() * 100.0)) + "%")
                        .withStyle(net.minecraft.ChatFormatting.GREEN))
                    .append(Component.literal("  |  Top faller: ")
                        .withStyle(net.minecraft.ChatFormatting.DARK_GRAY))
                    .append(Component.literal(topFaller.id() + " "
                        + Math.round(topFaller.pct() * 100.0) + "%")
                        .withStyle(net.minecraft.ChatFormatting.RED));
                holder[0].getSiblings().add(movers);
            }
            ctx.getSource().sendSuccess(() -> holder[0], false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    /** Recent snapshot history table. */
    private static int history(CommandContext<CommandSourceStack> ctx) {
        int count = IntegerArgumentType.getInteger(ctx, "count");
        var snaps = EconomyRuntime.stats().snapshots();
        if (snaps.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                "No snapshots yet (they record every "
                    + MercatusConfig.STATS_SAMPLE_INTERVAL_TICKS.get() + " ticks)."), false);
            return 1;
        }
        StringBuilder sb = new StringBuilder("=== Economy history (last ")
            .append(Math.min(count, snaps.size())).append(") ===\n");
        var tail = snaps.subList(Math.max(0, snaps.size() - count), snaps.size());
        for (var s : tail) {
            sb.append(" supply ").append(EconomyRuntime.format(s.supplyCents()))
                .append(" | +").append(EconomyRuntime.format(s.createdTotalCents()))
                .append(" | -").append(EconomyRuntime.format(s.destroyedTotalCents()))
                .append(" | tx/h ").append(s.transactionsLastHour())
                .append(" | vol/h ").append(s.marketUnitsLastHour())
                .append('\n');
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    /** Exports accounts + recent ledger to CSV under the world's data dir. */
    private static int exportCsv(CommandContext<CommandSourceStack> ctx) {
        try {
            var svc = EconomyRuntime.svc();
            java.nio.file.Path dir = com.mercatus.EconomyRuntime.exportDir();
            java.nio.file.Files.createDirectories(dir);
            long stamp = System.currentTimeMillis();

            java.nio.file.Path accountsFile = dir.resolve("accounts_" + stamp + ".csv");
            java.nio.file.Files.writeString(accountsFile,
                com.mercatus.core.stats.CsvExport.accounts(svc.allAccounts()));

            java.nio.file.Path ledgerFile = dir.resolve("ledger_tail_" + stamp + ".csv");
            java.nio.file.Files.writeString(ledgerFile,
                com.mercatus.core.stats.CsvExport.ledger(
                    EconomyRuntime.svc().recentLedger(5_000)));

            java.nio.file.Path statsFile = dir.resolve("stats_history_" + stamp + ".csv");
            StringBuilder sb = new StringBuilder("seq,epoch_ms,supply_minor,created_minor,destroyed_minor,tx_last_hour,market_units_last_hour\n");
            for (var s : EconomyRuntime.stats().snapshots()) {
                sb.append(s.seq()).append(',').append(s.epochMs()).append(',')
                    .append(s.supplyCents()).append(',').append(s.createdTotalCents())
                    .append(',').append(s.destroyedTotalCents()).append(',')
                    .append(s.transactionsLastHour()).append(',')
                    .append(s.marketUnitsLastHour()).append('\n');
            }
            java.nio.file.Files.writeString(statsFile, sb.toString());

            final String msg = "Exported:\n" + accountsFile + "\n" + ledgerFile + "\n" + statsFile;
            ctx.getSource().sendSuccess(() -> Component.literal(msg), true);
            return 1;
        } catch (java.io.IOException e) {
            ctx.getSource().sendFailure(Component.literal("Export failed: " + e.getMessage()));
            return 0;
        }
    }

    /** Recent ledger entries touching a player — exploit investigation tool. */
    private static int audit(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var targets = GameProfileArgument.getGameProfiles(ctx, "player");
        if (targets.size() != 1) {
            ctx.getSource().sendFailure(Component.literal("Specify exactly one player."));
            return 0;
        }
        java.util.UUID id = targets.iterator().next().id();
        var entries = EconomyRuntime.svc().recentLedgerFor(id, 25);
        if (entries.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                "No recent ledger activity found."), false);
            return 1;
        }
        StringBuilder sb = new StringBuilder("=== Audit: ").append(targets.iterator().next().name())
            .append(" (latest ").append(entries.size()).append(") ===\n");
        for (var e : entries) {
            sb.append('#').append(e.id()).append(' ')
                .append(e.type()).append(' ').append(e.flow()).append(' ')
                .append(EconomyRuntime.format(e.amountCents()))
                .append(" → balance ").append(EconomyRuntime.format(e.resultingBalanceCents()))
                .append("  \"").append(e.memo()).append("\"\n");
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    // ---------------------------------------------------------------- regions

    /** Creates a region around the executing player when coords are relative. */
    private static int regionCreate(CommandContext<CommandSourceStack> ctx)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        String key = StringArgumentType.getString(ctx, "key").toLowerCase();
        long x = IntegerArgumentType.getInteger(ctx, "x");
        long z = IntegerArgumentType.getInteger(ctx, "z");
        double radius = IntegerArgumentType.getInteger(ctx, "radius");
        ServerPlayer self = ctx.getSource().getEntity() instanceof ServerPlayer p ? p : null;
        String dim = self != null
            ? com.mercatus.market.ShopInteractor.dimensionKey(self)
            : "minecraft:overworld";
        if (self != null && x == 0 && z == 0) { /* coords are explicit; no sentinel */ }
        try {
            var def = new com.mercatus.core.region.RegionDef(UUID.randomUUID(), key,
                dim, x, z, radius);
            EconomyRuntime.addRegion(def);
            final long fx = x, fz = z;
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Region '" + key + "' created in " + dim
                    + " at " + fx + ", " + fz + " r=" + radius
                    + ". Market trades inside it now use their own book."), true);
            return 1;
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int regionRemove(CommandContext<CommandSourceStack> ctx) {
        String key = StringArgumentType.getString(ctx, "key");
        if (EconomyRuntime.removeRegion(key)) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Region '" + key + "' removed. Its market data remains but is dormant."),
                true);
            return 1;
        }
        ctx.getSource().sendFailure(Component.literal("Unknown region: " + key));
        return 0;
    }

    private static int regionList(CommandContext<CommandSourceStack> ctx) {
        var regions = EconomyRuntime.regions();
        if (regions.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                "No regions defined — the whole world uses the global market."), false);
            return 1;
        }
        StringBuilder sb = new StringBuilder("Regions:\n");
        for (var r : regions) {
            sb.append(" ").append(r.regionKey()).append(" @ ").append(r.dimensionKey())
                .append(" (").append(r.x()).append(", ").append(r.z())
                .append(") r=").append(r.radius()).append('\n');
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        try {
            EconomyRuntime.svc().updateSettings(MercatusConfig.toSettings());
            EconomyRuntime.market().updateSettings(MercatusConfig.toMarketSettings());
            EconomyRuntime.shopService().updateSettings(MercatusConfig.toShopSettings());
            EconomyRuntime.orders().updateSettings(MercatusConfig.toOrderSettings());
            EconomyRuntime.flush();
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Mercatus configuration reloaded."), true);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    /** Wealth distribution snapshot: mean, median, top N, quintile shares. */
    private static int wealth(CommandContext<CommandSourceStack> ctx) {
        var ws = EconomyRuntime.svc().wealthSnapshot(5);
        StringBuilder sb = new StringBuilder("=== Wealth snapshot ===\n"
            + "Accounts: " + ws.accountCount() + "\n"
            + "Total supply: " + EconomyRuntime.format(ws.totalSupplyCents()) + "\n"
            + "Mean balance: " + EconomyRuntime.format(ws.meanCents()) + "\n"
            + "Median balance: " + EconomyRuntime.format(ws.medianCents()) + "\n");
        int rank = 1;
        for (var e : ws.richest()) {
            sb.append(' ').append(rank++).append(". ")
                .append(e.name() == null ? "?" : e.name())
                .append(" — ").append(EconomyRuntime.format(e.balanceCents())).append('\n');
        }
        sb.append("Supply share by quintile (richest→poorest): ");
        for (int q : ws.quintileSharePercent()) {
            sb.append(q).append("% ");
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    /** Current taxation configuration summary. */
    private static int taxInfo(CommandContext<CommandSourceStack> ctx) {
        long destroyedTax = EconomyRuntime.svc().destroyedByType()
            .getOrDefault(com.mercatus.core.tx.TxType.TAX, 0L);
        ctx.getSource().sendSuccess(() -> Component.literal(
            "=== Taxation ===\n"
                + "Payment tax: " + MercatusConfig.TAX_PAYMENT_BASIS_POINTS.get()
                + " bp above "
                + EconomyRuntime.format(MercatusConfig.TAX_PAYMENT_FREE_THRESHOLD.get() * 100L)
                + " (recipient bears it)\n"
                + "Wealth tax: " + MercatusConfig.TAX_WEALTH_BASIS_POINTS.get()
                + " bp of excess above "
                + EconomyRuntime.format(MercatusConfig.TAX_WEALTH_THRESHOLD.get() * 100L)
                + " every " + MercatusConfig.TAX_WEALTH_INTERVAL_TICKS.get() + " ticks\n"
                + "Shop license: "
                + EconomyRuntime.format(MercatusConfig.SHOP_LICENSE_FEE.get() * 100L) + "\n"
                + "Total tax collected since start: " + EconomyRuntime.format(destroyedTax)), false);
        return 1;
    }

    // ------------------------------------------------------------------ util

    private interface Op {
        int run(EconomyService svc, java.util.UUID targetId, String targetName, long cents);
    }

    private static int withSingleTarget(CommandContext<CommandSourceStack> ctx, Op op)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(ctx, "player");
        if (targets.size() != 1) {
            ctx.getSource().sendFailure(Component.literal("Specify exactly one player."));
            return 0;
        }
        NameAndId target = targets.iterator().next();
        long cents = IntegerArgumentType.getInteger(ctx, "amount") * 100L;
        try {
            EconomyService svc = EconomyRuntime.svc();
            // Ensure the account exists before adjusting it.
            svc.getOrCreateAccount(target.id(), target.name());
            String name = svc.findAccount(target.id()).map(a ->
                a.name() == null ? target.name() : a.name()).orElse(target.name());
            return op.run(svc, target.id(), name, cents);
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }
}

