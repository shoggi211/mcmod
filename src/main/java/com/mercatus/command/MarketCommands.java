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
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Player-facing market commands. All authoritative decisions happen in the
 * core MarketService on the server thread; this layer only moves items and
 * renders feedback.
 */
public final class MarketCommands {

    private static final int LIST_PAGE_SIZE = 8;

    private MarketCommands() {
    }

    public static void register(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(net.minecraft.commands.Commands.literal("market")
            .then(net.minecraft.commands.Commands.literal("list")
                .executes(MarketCommands::list)
                .then(net.minecraft.commands.Commands.argument("page", IntegerArgumentType.integer(1))
                    .executes(ctx -> list(ctx))))
            .then(net.minecraft.commands.Commands.literal("info")
                .then(net.minecraft.commands.Commands.argument("good", StringArgumentType.word())
                    .suggests(GOOD_SUGGESTIONS)
                    .executes(MarketCommands::info)))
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
            List<String> ids = new ArrayList<>();
            EconomyRuntime.market().registry().all().forEach(g -> ids.add(g.id()));
            return SharedSuggestionProvider.suggest(ids, builder);
        };

    // ----------------------------------------------------------------- list

    private static int list(CommandContext<CommandSourceStack> ctx) {
        MarketService market = EconomyRuntime.market();
        List<GoodRegistry.Good> all = new ArrayList<>(market.registry().all());
        all.sort((a, b) -> a.id().compareTo(b.id()));
        int page = IntegerArgumentType.getInteger(ctx, "page");
        int pages = Math.max(1, (all.size() + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE);
        if (page > pages) {
            page = pages;
        }
        StringBuilder sb = new StringBuilder("=== Market (page " + page + "/" + pages + ") ===");
        int start = (page - 1) * LIST_PAGE_SIZE;
        for (int i = start; i < Math.min(all.size(), start + LIST_PAGE_SIZE); i++) {
            GoodRegistry.Good g = all.get(i);
            MarketService.Quote q = market.quote(g.id()).orElse(null);
            if (q == null) {
                continue;
            }
            sb.append('\n').append(g.id())
                .append("  buy ").append(EconomyRuntime.format(q.buyUnitCents()))
                .append(" / sell ").append(EconomyRuntime.format(q.sellUnitCents()))
                .append("  pool ").append(q.poolCount());
        }
        sb.append("\n/market info <good> for details.");
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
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
        MarketService.Quote q = market.quote(goodId).orElseThrow();
        MarketState st = market.stateOf(goodId).orElse(null);
        ctx.getSource().sendSuccess(() -> Component.literal(
            "=== " + good.displayName() + " (" + good.id() + ") ===\n"
                + "Base price: " + EconomyRuntime.format(good.basePriceCents()) + "\n"
                + "You can BUY at: " + EconomyRuntime.format(q.buyUnitCents()) + "\n"
                + "You can SELL at: " + EconomyRuntime.format(q.sellUnitCents()) + "\n"
                + "Pool available: " + q.poolCount() + "\n"
                + (st != null
                    ? "Market pressure: " + String.format("%.1f", st.getNetStock())
                        + " units\nLifetime sold: " + st.getVolumeSoldUnits()
                        + " | bought: " + st.getVolumeBoughtUnits() + "\n"
                    : "")
                + "Try: /market sell " + good.id() + " <qty>"), false);
        return 1;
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
            MarketService.TradeReceipt r = EconomyRuntime.market().buy(player.getUUID(), goodId, qty);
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
            MarketService.TradeReceipt r = EconomyRuntime.market().sell(player.getUUID(), goodId, qty);
            int removed = MarketController.removeSellable(player, item, qty);
            if (removed < qty) {
                // Impossible on the server thread after the count check; if it
                // ever happens we want it loud, not silently compensated.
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
