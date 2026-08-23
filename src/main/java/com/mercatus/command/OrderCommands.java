package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.core.orders.Order;
import com.mercatus.core.orders.OrderBookService;
import com.mercatus.core.service.EconomyException;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * Player order-book commands. Placement of sell orders uses the held item;
 * fills resolve stock/space server-side through the StockView bridge.
 */
public final class OrderCommands {

    private static final int LIST_LIMIT = 10;

    private OrderCommands() {
    }

    public static void register(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> d) {
        d.register(net.minecraft.commands.Commands.literal("order")
            .requires(src -> EconomyRuntime.isRunning())
            .executes(OrderCommands::help)
            .then(net.minecraft.commands.Commands.literal("place")
                .then(net.minecraft.commands.Commands.argument("type", StringArgumentType.word())
                    .then(net.minecraft.commands.Commands.argument("price", IntegerArgumentType.integer(1))
                        .then(net.minecraft.commands.Commands.argument("qty", IntegerArgumentType.integer(1))
                            .executes(OrderCommands::place)))))
            .then(net.minecraft.commands.Commands.literal("list")
                .executes(ctx -> list(ctx, null))
                .then(net.minecraft.commands.Commands.argument("item", StringArgumentType.word())
                    .suggests(MarketCommands.GOOD_SUGGESTIONS)
                    .executes(ctx -> list(ctx, StringArgumentType.getString(ctx, "item")))))
            .then(net.minecraft.commands.Commands.literal("mine").executes(OrderCommands::mine))
            .then(net.minecraft.commands.Commands.literal("fill")
                .then(net.minecraft.commands.Commands.argument("id", IntegerArgumentType.integer(1))
                    .executes(ctx -> fill(ctx, 0))
                    .then(net.minecraft.commands.Commands.argument("qty", IntegerArgumentType.integer(1))
                        .executes(ctx -> fill(ctx, IntegerArgumentType.getInteger(ctx, "qty"))))))
            .then(net.minecraft.commands.Commands.literal("cancel")
                .then(net.minecraft.commands.Commands.argument("id", IntegerArgumentType.integer(1))
                    .executes(OrderCommands::cancel))));
    }

    private static int help(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(() -> Component.literal(
            "=== Order book ===\n"
                + "Hold an item, then:\n"
                + "/order place <buy|sell> <price per unit> <qty>\n"
                + "  SELL: items are escrowed from your inventory.\n"
                + "  BUY:  money is escrowed until filled/cancelled.\n"
                + "/order list [item] | /order fill <id> [qty] | /order cancel <id>"),
            false);
        return 1;
    }

    // ----------------------------------------------------------------- place

    /** Places an order using the held item; price is per unit in major units. */
    private static int place(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return failPlayersOnly(ctx.getSource());
        }
        String typeStr = StringArgumentType.getString(ctx, "type").toUpperCase();
        long majorPrice = IntegerArgumentType.getInteger(ctx, "price");
        int qty = IntegerArgumentType.getInteger(ctx, "qty");

        var held = player.getMainHandItem();
        if (held.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal(
                "Hold the item you want to trade on the book."));
            return 0;
        }
        String itemId = net.minecraft.core.registries.BuiltInRegistries.ITEM
            .getKey(held.getItem()).toString();
        Order.Type type;
        try {
            type = Order.Type.valueOf(typeStr);
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(Component.literal("Type must be BUY or SELL."));
            return 0;
        }
        try {
            var svc = EconomyRuntime.orders();
            Order order = switch (type) {
                case SELL -> svc.placeSellOrder(player.getUUID(), itemId,
                    majorPrice * 100L, qty,
                    com.mercatus.market.ShopInteractor.playerView(player, itemId));
                case BUY -> svc.placeBuyOrder(player.getUUID(), itemId,
                    majorPrice * 100L, qty);
            };
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Placed " + type + " order #" + order.id() + ": " + order.remaining()
                    + " x " + itemId + " @ " + EconomyRuntime.format(order.unitPriceCents())
                    + (type == Order.Type.SELL ? " (items escrowed)" : " (money escrowed)")),
                false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    // ------------------------------------------------------------------ list

    private static int list(CommandContext<CommandSourceStack> ctx, String filterItem) {
        var svc = EconomyRuntime.orders();
        StringBuilder sb = new StringBuilder("=== Order book ===\n");
        int shown = appendSide(sb, svc.bookFor(filterItem == null ? "" : lower(filterItem),
            Order.Type.SELL, LIST_LIMIT), "SELL (cheapest first)");
        shown += appendSide(sb, svc.bookFor(filterItem == null ? "" : lower(filterItem),
            Order.Type.BUY, LIST_LIMIT), "BUY (highest first)");
        if (shown == 0) {
            sb.append("(no open orders)\n");
        }
        sb.append("/order fill <id> [qty] — /order place <buy|sell> <price> <qty> with held item");
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static String lower(String s) {
        return s.toLowerCase().contains(":") ? s.toLowerCase() : "minecraft:" + s.toLowerCase();
    }

    private static int appendSide(StringBuilder sb, List<Order> orders, String title) {
        if (orders.isEmpty()) {
            return 0;
        }
        sb.append(title).append(":\n");
        for (Order o : orders) {
            sb.append(" #").append(o.id()).append(' ').append(o.remaining()).append('x')
                .append(' ').append(o.itemId()).append(" @ ")
                .append(EconomyRuntime.format(o.unitPriceCents())).append('\n');
        }
        return orders.size();
    }

    private static int mine(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return failPlayersOnly(ctx.getSource());
        }
        List<Order> mine = EconomyRuntime.orders().byOwner(player.getUUID());
        if (mine.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("You have no open orders."), false);
            return 1;
        }
        StringBuilder sb = new StringBuilder("Your orders:\n");
        for (Order o : mine) {
            sb.append(" #").append(o.id()).append(' ').append(o.type())
                .append(' ').append(o.remaining()).append('/').append(o.qtyTotal())
                .append(' ').append(o.itemId()).append(" @ ")
                .append(EconomyRuntime.format(o.unitPriceCents()))
                .append(o.type() == Order.Type.BUY
                    ? " escrow: " + EconomyRuntime.format(o.escrowedCents()) : "")
                .append('\n');
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    // ------------------------------------------------------------------ fill

    private static int fill(CommandContext<CommandSourceStack> ctx, int fixedQty) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return failPlayersOnly(ctx.getSource());
        }
        long id = IntegerArgumentType.getInteger(ctx, "id");
        Order order = EconomyRuntime.orders().find(id);
        if (order == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown order."));
            return 0;
        }
        int qty = fixedQty > 0 ? fixedQty : order.remaining();
        try {
            var svc = EconomyRuntime.orders();
            OrderBookService.FillReceipt r;
            if (order.type() == Order.Type.SELL) {
                r = svc.fillSellOrder(player.getUUID(), id, qty,
                    com.mercatus.market.ShopInteractor.playerView(player, order.itemId()));
            } else {
                r = svc.fillBuyOrder(player.getUUID(), id, qty,
                    com.mercatus.market.ShopInteractor.playerView(player, order.itemId()));
            }
            String verb = r.type() == Order.Type.SELL ? "Bought" : "Sold";
            ctx.getSource().sendSuccess(() -> Component.literal(
                verb + " " + r.units() + " x " + r.itemId()
                    + " via order #" + r.orderId() + " for "
                    + EconomyRuntime.format(r.fillerTotal())
                    + " (fee " + EconomyRuntime.format(r.feeCents()) + ")"), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    // ---------------------------------------------------------------- cancel

    private static int cancel(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return failPlayersOnly(ctx.getSource());
        }
        long id = IntegerArgumentType.getInteger(ctx, "id");
        Order order = EconomyRuntime.orders().find(id);
        if (order == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown order."));
            return 0;
        }
        try {
            EconomyRuntime.orders().cancelOrder(player.getUUID(), id, false,
                com.mercatus.market.ShopInteractor.playerView(player, order.itemId()));
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Cancelled order #" + id
                    + (order.type() == Order.Type.BUY
                    ? " — escrow refunded."
                    : " — items returned.")), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    // ------------------------------------------------------------------ util

    private static ServerPlayer playerOrNull(CommandContext<CommandSourceStack> ctx) {
        try {
            return ctx.getSource().getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            return null;
        }
    }

    private static int failPlayersOnly(CommandSourceStack source) {
        source.sendFailure(Component.literal(ChatFormatting.RED + "Players only."));
        return 0;
    }
}

