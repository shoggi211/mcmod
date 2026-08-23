package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.core.market.GoodRegistry;
import com.mercatus.core.market.MarketService;
import com.mercatus.core.market.MarketState;
import com.mercatus.core.service.EconomyException;
import com.mercatus.market.MarketController;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Player-facing market commands. All authoritative decisions happen in the
 * core MarketService on the server thread; this layer moves items and renders
 * the rich chat UI (see RESEARCH_UX.md).
 */
public final class MarketCommands {

    private static final int LIST_PAGE_SIZE = 8;

    /** Good id + trend % over the window (used by /market top). */
    private record Mover(String id, double pct) { }

    private MarketCommands() {
    }

    public static void register(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(net.minecraft.commands.Commands.literal("market")
            .requires(src -> EconomyRuntime.isRunning())
            .executes(MarketCommands::list)
            .then(net.minecraft.commands.Commands.literal("list")
                .executes(ctx -> list(ctx))
                .then(net.minecraft.commands.Commands.argument("page", IntegerArgumentType.integer(1))
                    .executes(MarketCommands::list)))
            .then(net.minecraft.commands.Commands.literal("info")
                .then(net.minecraft.commands.Commands.argument("good", StringArgumentType.word())
                    .suggests(GOOD_SUGGESTIONS)
                    .executes(MarketCommands::info)))
            .then(net.minecraft.commands.Commands.literal("top")
                .executes(MarketCommands::top))
            .then(net.minecraft.commands.Commands.literal("buy")
                .then(net.minecraft.commands.Commands.argument("good", StringArgumentType.word())
                    .suggests(GOOD_SUGGESTIONS)
                    .then(net.minecraft.commands.Commands.argument("qty", IntegerArgumentType.integer(1))
                        .executes(MarketCommands::buy))))
            .then(net.minecraft.commands.Commands.literal("sell")
                .then(net.minecraft.commands.Commands.argument("good", StringArgumentType.word())
                    .suggests(GOOD_SUGGESTIONS)
                    .then(net.minecraft.commands.Commands.argument("qty", IntegerArgumentType.integer(1))
                        .executes(MarketCommands::sell)))));
    }

    public static final SuggestionProvider<CommandSourceStack> GOOD_SUGGESTIONS =
        (ctx, builder) -> {
            try {
                List<String> ids = new ArrayList<>();
                EconomyRuntime.market().registry().all().forEach(g -> ids.add(g.id()));
                return SharedSuggestionProvider.suggest(ids, builder);
            } catch (Exception notRunningYet) {
                // Economy still starting/stopping — offer nothing rather than crash.
                return com.mojang.brigadier.suggestion.Suggestions.empty();
            }
        };

    // ----------------------------------------------------------------- list

    private static String regionOf(CommandContext<CommandSourceStack> ctx) {
        var src = ctx.getSource().getEntity();
        if (src instanceof ServerPlayer p) {
            return com.mercatus.core.region.RegionDef.resolve(EconomyRuntime.regions(),
                com.mercatus.market.ShopInteractor.dimensionKey(p),
                p.getBlockX(), p.getBlockZ());
        }
        return com.mercatus.core.market.MarketService.GLOBAL;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        MarketService market = EconomyRuntime.market();
        List<GoodRegistry.Good> all = new ArrayList<>(market.registry().all());
        all.sort(Comparator.comparing(GoodRegistry.Good::id));
        int page = IntegerArgumentType.getInteger(ctx, "page");
        int pages = Math.max(1, (all.size() + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE);
        page = Math.min(page, pages);

        MutableComponent out = MarketChatUi.header("Market");
        out.append(Component.literal(" " + all.size() + " goods — region: "
            + regionOf(ctx) + "\n").withStyle(ChatFormatting.DARK_GRAY));
        int start = (page - 1) * LIST_PAGE_SIZE;
        String region = regionOf(ctx);
        for (int i = start; i < Math.min(all.size(), start + LIST_PAGE_SIZE); i++) {
            GoodRegistry.Good g = all.get(i);
            appendRow(market, region, g, out);
            if (i < Math.min(all.size(), start + LIST_PAGE_SIZE) - 1) {
                out.append(Component.literal("\n"));
            }
        }
        out.append(Component.literal("\n"));
        out.append(MarketChatUi.pagination(page, pages));
        out.append(Component.literal("  ")
            .append(MarketChatUi.price("B", 0, ChatFormatting.YELLOW, false, null))
            .append(Component.literal("/").withStyle(ChatFormatting.DARK_GRAY))
            .append(MarketChatUi.price("S", 0, ChatFormatting.GREEN, false, null))
            .withStyle(s -> s.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                MarketChatUi.GLOSSARY))));
        ctx.getSource().sendSuccess(() -> out, false);
        return 1;
    }

    private static void appendRow(MarketService market, String region,
                                  GoodRegistry.Good g, MutableComponent out) {
        MarketService.Quote q = market.quote(region, g.id()).orElse(null);
        if (q == null) {
            return;
        }
        var itemOpt = MarketController.resolveItem(g.id());
        out.append("\n").append(MarketChatUi.goodName(g,
            itemOpt.map(i -> new net.minecraft.world.item.ItemStack(i)).orElse(null)))
            .append(Component.literal("  ").withStyle(ChatFormatting.DARK_GRAY))
            .append(MarketChatUi.price("B", q.buyUnitCents(), ChatFormatting.YELLOW, true,
                "/market buy " + g.id() + " "))
            .append(Component.literal(" ").withStyle(ChatFormatting.DARK_GRAY))
            .append(MarketChatUi.price("S", q.sellUnitCents(), ChatFormatting.GREEN, true,
                "/market sell " + g.id() + " "))
            .append(Component.literal("  pool " + q.poolCount())
                .withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal("  "))
            .append(MarketChatUi.trend(market.trendPct(region, g.id())));
    }

    // ----------------------------------------------------------------- info

    private static int info(CommandContext<CommandSourceStack> ctx) {
        String goodId = StringArgumentType.getString(ctx, "good");
        MarketService market = EconomyRuntime.market();
        GoodRegistry.Good good = market.registry().find(goodId).orElse(null);
        if (good == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown good: " + goodId));
            return 0;
        }
        MarketService.Quote q = market.quote(regionOf(ctx), goodId).orElseThrow();
        String region = regionOf(ctx);
        MarketState st = market.stateOf(region, goodId).orElse(null);
        var itemOpt = MarketController.resolveItem(goodId);

        MutableComponent out = Component.empty()
            .append(MarketChatUi.header(good.displayName()))
            .append(Component.literal(" " + good.id()).withStyle(ChatFormatting.DARK_GRAY)
                .withStyle(s -> s.withClickEvent(
                        new net.minecraft.network.chat.ClickEvent.CopyToClipboard(good.id()))
                    .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                        Component.literal("Click to copy id")))))
            .append(Component.literal("\n"));

        out.append(MarketChatUi.goodName(good,
                itemOpt.map(i -> new net.minecraft.world.item.ItemStack(i)).orElse(null)))
            .append(Component.literal("\n\n"))
            .append(Component.literal("Base price:   ")
                .withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(EconomyRuntime.format(good.basePriceCents()))
                .withStyle(ChatFormatting.WHITE)).append("\n")
            .append(Component.literal("Buy at:       ").withStyle(ChatFormatting.DARK_GRAY))
            .append(MarketChatUi.price("", q.buyUnitCents(), ChatFormatting.YELLOW, true,
                "/market buy " + good.id() + " ")).append("\n")
            .append(Component.literal("Sell at:      ").withStyle(ChatFormatting.DARK_GRAY))
            .append(MarketChatUi.price("", q.sellUnitCents(), ChatFormatting.GREEN, true,
                "/market sell " + good.id() + " ")).append("\n");

        if (st != null) {
            out.append(Component.literal(
                    "Pool:         " + q.poolCount() + "\n"
                    + "Pressure:     " + String.format("%.1f", st.getNetStock()) + " units\n"
                    + "Traded:       " + (st.getVolumeSoldUnits() + st.getVolumeBoughtUnits())
                    + " units lifetime\n"))
                .withStyle(ChatFormatting.GRAY);
        }
        out.append(Component.literal("Trend:        ").withStyle(ChatFormatting.DARK_GRAY))
            .append(MarketChatUi.trend(market.trendPct(region, goodId)));

        ctx.getSource().sendSuccess(() -> out.withStyle(s -> s
            .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                MarketChatUi.GLOSSARY))), false);
        return 1;
    }

    // ----------------------------------------------------------------- top

    private static int top(CommandContext<CommandSourceStack> ctx) {
        MarketService market = EconomyRuntime.market();

        List<Mover> movers = new ArrayList<>();
        for (GoodRegistry.Good g : market.registry().all()) {
            market.trendPct(regionOf(ctx), g.id()).ifPresent(p -> movers.add(new Mover(g.id(), p)));
        }
        movers.sort((a, b) -> Double.compare(b.pct(), a.pct()));

        MutableComponent out = MarketChatUi.header("Market movers");
        out.append(Component.literal(" (trend window)\n").withStyle(ChatFormatting.DARK_GRAY));

        out.append(Component.literal("Rising:\n").withStyle(ChatFormatting.GREEN));
        appendMovers(movers.stream().limit(3).toList(), out);
        out.append(Component.literal("Falling:\n").withStyle(ChatFormatting.RED));
        List<Mover> fallers = new ArrayList<>(movers);
        fallers.sort((a, b) -> Double.compare(a.pct(), b.pct()));
        appendMovers(fallers.stream().limit(3).toList(), out);

        out.append(Component.literal("Most traded:\n").withStyle(ChatFormatting.GOLD));
        int rank = 1;
        for (var e : market.topTraded(3)) {
            var gOpt = market.registry().find(e.getKey());
            String name = gOpt.map(GoodRegistry.Good::displayName).orElse(e.getKey());
            long vol = e.getValue();
            out.append(Component.literal(" " + (rank++) + ". ").withStyle(ChatFormatting.DARK_GRAY))
                .append(Component.literal(name).withStyle(ChatFormatting.WHITE)
                    .withStyle(s -> s.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(
                            "/market info " + e.getKey()))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                            Component.literal(e.getKey())))))
                .append(Component.literal(" — " + vol + " units\n")
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        ctx.getSource().sendSuccess(() -> out, false);
        return 1;
    }

    private static void appendMovers(List<Mover> list, MutableComponent out) {
        if (list.isEmpty()) {
            out.append(Component.literal(" (no data yet)\n").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        for (Mover m : list) {
            long pctRounded = Math.round(m.pct() * 100.0);
            String sign = pctRounded > 0 ? "+" : "";
            ChatFormatting color = pctRounded > 0 ? ChatFormatting.GREEN
                : (pctRounded < 0 ? ChatFormatting.RED : ChatFormatting.GRAY);
            out.append(Component.literal(" • ").withStyle(ChatFormatting.DARK_GRAY))
                .append(Component.literal(m.id()).withStyle(ChatFormatting.WHITE)
                    .withStyle(s -> s.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(
                            "/market info " + m.id()))
                        .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                            Component.literal(m.id())))))
                .append(Component.literal(" " + sign + pctRounded + "%\n").withStyle(color));
        }
    }

    // ------------------------------------------------------------------ buy

    private static int buy(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player;
        try {
            player = ctx.getSource().getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            ctx.getSource().sendFailure(Component.literal("Players only."));
            return 0;
        }
        String goodId = StringArgumentType.getString(ctx, "good");
        int qty = IntegerArgumentType.getInteger(ctx, "qty");

        var itemOpt = MarketController.resolveItem(goodId);
        if (itemOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("Unknown item: " + goodId));
            return 0;
        }
        var item = itemOpt.get();

        // Order: give items first (compensatable), then charge authoritatively.
        int capacity = MarketController.freeCapacity(player, item);
        if (capacity < qty) {
            ctx.getSource().sendFailure(Component.literal(
                "Not enough inventory space (" + capacity + " free)."));
            return 0;
        }
        int given = MarketController.giveItems(player, item, qty);
        if (given < qty) {
            MarketController.undoGive(player, item, given);
            ctx.getSource().sendFailure(Component.literal("Inventory insert failed."));
            return 0;
        }
        try {
            MarketService.TradeReceipt r = EconomyRuntime.market().buy(player.getUUID(), regionOf(ctx), goodId, qty);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Bought " + qty + " x " + goodId + " for "
                    + EconomyRuntime.format(r.playerTotalCents())
                    + " (incl. fee " + EconomyRuntime.format(r.feeCents()) + ")"), false);
            return 1;
        } catch (EconomyException e) {
            MarketController.undoGive(player, item, qty);
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    // ----------------------------------------------------------------- sell

    private static int sell(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player;
        try {
            player = ctx.getSource().getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            ctx.getSource().sendFailure(Component.literal("Players only."));
            return 0;
        }
        String goodId = StringArgumentType.getString(ctx, "good");
        int qty = IntegerArgumentType.getInteger(ctx, "qty");

        var itemOpt = MarketController.resolveItem(goodId);
        if (itemOpt.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("Unknown item: " + goodId));
            return 0;
        }
        var item = itemOpt.get();

        int held = MarketController.countSellable(player, item);
        if (held < qty) {
            ctx.getSource().sendFailure(Component.literal(
                "You only have " + held + " plain x " + goodId
                    + " (enchanted/damaged items are not accepted)."));
            return 0;
        }
        try {
            MarketService.TradeReceipt r = EconomyRuntime.market().sell(player.getUUID(), regionOf(ctx), goodId, qty);
            int removed = MarketController.removeSellable(player, item, qty);
            if (removed < qty) {
                // Impossible on the server thread after the count check; fail loudly.
                throw new IllegalStateException(
                    "market sell inventory mismatch: charged " + qty + ", removed " + removed);
            }
            long avg = r.units() == 0 ? 0 : r.playerTotalCents() / r.units();
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Sold " + qty + " x " + goodId + " for "
                    + EconomyRuntime.format(r.playerTotalCents())
                    + " (~" + EconomyRuntime.format(avg) + " each, fee "
                    + EconomyRuntime.format(r.feeCents()) + ")"), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }
}


