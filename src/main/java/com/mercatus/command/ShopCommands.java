package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.core.shop.Shop;
import com.mercatus.core.shop.ShopService;
import com.mercatus.core.service.EconomyException;
import com.mercatus.market.ShopInteractor;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;

import java.util.List;

/**
 * Player-shop commands. Shops anchor to real containers (chest/barrel);
 * trades move items server-side and money through the authoritative core.
 */
public final class ShopCommands {

    private ShopCommands() {
    }

    public static void register(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> d) {
        d.register(net.minecraft.commands.Commands.literal("shop")
            .requires(src -> EconomyRuntime.isRunning())
            .executes(ShopCommands::help)
            .then(net.minecraft.commands.Commands.literal("help").executes(ShopCommands::help))
            .then(net.minecraft.commands.Commands.literal("create")
                .then(net.minecraft.commands.Commands.argument("mode", StringArgumentType.word())
                    .then(net.minecraft.commands.Commands.argument("price", IntegerArgumentType.integer(1))
                        .executes(ShopCommands::create))))
            .then(net.minecraft.commands.Commands.literal("remove")
                .executes(ctx -> remove(ctx, false))
                .then(net.minecraft.commands.Commands.argument("id", IntegerArgumentType.integer(1))
                    .executes(ctx -> removeWithId(ctx))))
            .then(net.minecraft.commands.Commands.literal("price")
                .then(net.minecraft.commands.Commands.argument("price", IntegerArgumentType.integer(1))
                    .executes(ShopCommands::setPrice)))
            .then(net.minecraft.commands.Commands.literal("info")
                .executes(ShopCommands::info)
                .then(net.minecraft.commands.Commands.argument("id", IntegerArgumentType.integer(1))
                    .executes(ShopCommands::infoById)))
            .then(net.minecraft.commands.Commands.literal("list")
                .executes(ShopCommands::listMine)
                .then(net.minecraft.commands.Commands.literal("all")
                    .requires(src -> src.permissions().hasPermission(
                        net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                    .executes(ShopCommands::listAll)))
            .then(net.minecraft.commands.Commands.literal("buy")
                .then(net.minecraft.commands.Commands.argument("qty", IntegerArgumentType.integer(1))
                    .executes(ctx -> trade(ctx, true))))
            .then(net.minecraft.commands.Commands.literal("sell")
                .then(net.minecraft.commands.Commands.argument("qty", IntegerArgumentType.integer(1))
                    .executes(ctx -> trade(ctx, false)))));
    }

    private static int help(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(() -> Component.literal(
            "=== Mercatus shops ===\n"
                + "Look at a container, hold the item to trade, then:\n"
                + "/shop create <buy|sell> <price per unit>\n"
                + "/shop buy <qty>   — buy from a sell-shop\n"
                + "/shop sell <qty>  — sell your held items to a buy-shop\n"
                + "/shop info | /shop price <new> | /shop remove | /shop list"), false);
        return 1;
    }

    // ---------------------------------------------------------------- create

    private static int create(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        String modeStr = StringArgumentType.getString(ctx, "mode").toUpperCase();
        int majorPrice = IntegerArgumentType.getInteger(ctx, "price");
        Shop.TradeMode mode;
        try {
            mode = Shop.TradeMode.valueOf(modeStr);
        } catch (IllegalArgumentException e) {
            ctx.getSource().sendFailure(Component.literal("Mode must be BUY or SELL."));
            return 0;
        }
        var held = player.getMainHandItem();
        if (held.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal(
                "Hold the item you want this shop to trade."));
            return 0;
        }
        var target = ShopInteractor.resolveTarget(player,
            EconomyRuntime.shops(),
            com.mercatus.config.MercatusConfig.SHOP_MAX_DISTANCE_BLOCKS.get());
        if (target != null && target.distanceSquared(player.getBlockX(),
                player.getBlockY(), player.getBlockZ()) <= 4.0) {
            ctx.getSource().sendFailure(Component.literal(
                "Too close to shop #" + target.id() + " — move away first."));
            return 0;
        }
        var hit = player.pick(4.5, 1.0f, false);
        if (!(hit instanceof net.minecraft.world.phys.BlockHitResult bhr)) {
            ctx.getSource().sendFailure(Component.literal(
                "Look at the container that will store the stock."));
            return 0;
        }
        var pos = bhr.getBlockPos();
        String itemId = net.minecraft.core.registries.BuiltInRegistries.ITEM
            .getKey(held.getItem()).toString();
        try {
            Shop shop = EconomyRuntime.shopService().createShop(
                player.getUUID(), ShopInteractor.dimensionKey(player),
                pos.getX(), pos.getY(), pos.getZ(), mode, itemId,
                majorPrice * 100L, player.nameAndId().name());
            long cents = shop.unitPriceCents();
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Created " + mode + " shop #" + shop.id() + " at "
                    + pos.toShortString() + " — " + EconomyRuntime.format(cents)
                    + " per unit."), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    // ----------------------------------------------------------------- trade

    /** Buying from a SELL shop ({@code buying=true}) or selling to a BUY shop. */
    private static int trade(CommandContext<CommandSourceStack> ctx, boolean buying) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        int qty = IntegerArgumentType.getInteger(ctx, "qty");
        Shop shop = ShopInteractor.resolveTarget(player, EconomyRuntime.shops(),
            com.mercatus.config.MercatusConfig.SHOP_MAX_DISTANCE_BLOCKS.get());
        if (shop == null) {
            ctx.getSource().sendFailure(Component.literal(
                "No shop nearby. Look at the shop's container."));
            return 0;
        }
        Container container = ShopInteractor.containerFor(player, shop);
        if (container == null) {
            ctx.getSource().sendFailure(Component.literal(
                "This shop's storage is unreachable right now."));
            return 0;
        }
        try {
            var svc = EconomyRuntime.shopService();
            ShopService.TradeReceipt r = buying
                ? svc.buyFromShop(player.getUUID(), shop.id(), qty,
                    ShopInteractor.playerView(player, shop.itemId()),
                    ShopInteractor.containerView(container, itemOf(shop)))
                : svc.sellToShop(player.getUUID(), shop.id(), qty,
                    ShopInteractor.playerView(player, shop.itemId()),
                    ShopInteractor.containerView(container, itemOf(shop)));
            String dir = r.mode() == Shop.TradeMode.SELL ? "bought" : "sold";
            ctx.getSource().sendSuccess(() -> Component.literal(
                dir + " " + r.units() + " x " + r.itemId()
                    + " with shop #" + r.shopId()
                    + " for " + EconomyRuntime.format(r.counterpartyNetCents())
                    + " (fee " + EconomyRuntime.format(r.feeCents()) + ")"), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    /** @throws IllegalStateException only if the shop's item mod was removed. */
    private static net.minecraft.world.item.Item itemOf(Shop shop) {
        return com.mercatus.market.MarketController.resolveItem(shop.itemId())
            .orElseThrow(() -> new IllegalStateException(
                "shop #" + shop.id() + " item " + shop.itemId() + " no longer exists"));
    }

    // ----------------------------------------------------------- info / list

    private static int info(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        Shop shop = ShopInteractor.resolveTarget(player, EconomyRuntime.shops(),
            com.mercatus.config.MercatusConfig.SHOP_MAX_DISTANCE_BLOCKS.get());
        if (shop == null) {
            ctx.getSource().sendFailure(Component.literal("No shop nearby."));
            return 0;
        }
        return sendInfo(ctx.getSource(), player, shop);
    }

    private static int infoById(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        Shop shop = EconomyRuntime.shops().findShop(
            IntegerArgumentType.getInteger(ctx, "id"));
        if (shop == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown shop id."));
            return 0;
        }
        return sendInfo(ctx.getSource(), player, shop);
    }

    private static int sendInfo(CommandSourceStack source, ServerPlayer player, Shop shop) {
        Container container = ShopInteractor.containerFor(player, shop);
        int stock = container == null ? -1
            : ShopInteractor.containerView(container, itemOf(shop)).countPlain(shop.itemId());
        String ownerName = EconomyRuntime.svc().findAccount(shop.ownerId())
            .map(a -> a.name() == null ? "?" : a.name()).orElse("?");
        source.sendSuccess(() -> Component.literal(
            "=== Shop #" + shop.id() + " (" + shop.mode() + ") ===\n"
                + "Item: " + shop.itemId() + "\n"
                + "Price: " + EconomyRuntime.format(shop.unitPriceCents()) + " per unit\n"
                + "Stock: " + (stock < 0 ? "unreachable" : stock + " units") + "\n"
                + "Owner: " + ownerName + "\n"
                + "Location: " + shop.x() + ", " + shop.y() + ", " + shop.z()), false);
        return 1;
    }

    private static int listMine(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        List<Shop> mine = EconomyRuntime.shops().byOwner(player.getUUID());
        StringBuilder sb = new StringBuilder("Your shops: ");
        sb.append(mine.isEmpty() ? "none" : "");
        for (Shop s : mine) {
            sb.append("\n #").append(s.id()).append(' ').append(s.mode())
                .append(' ').append(s.itemId())
                .append(" @ ").append(EconomyRuntime.format(s.unitPriceCents()))
                .append(" (").append(s.x()).append(", ").append(s.y()).append(", ")
                .append(s.z()).append(')');
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int listAll(CommandContext<CommandSourceStack> ctx) {
        List<Shop> all = EconomyRuntime.shops().all();
        ctx.getSource().sendSuccess(() -> Component.literal(
            "Total shops: " + all.size()), false);
        return 1;
    }

    // ------------------------------------------------------- remove / price

    private static int remove(CommandContext<CommandSourceStack> ctx, boolean asAdminFlagUnused) {
        return removeTargeted(ctx, false);
    }

    private static int removeWithId(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        long id = IntegerArgumentType.getInteger(ctx, "id");
        try {
            EconomyRuntime.shopService().removeShop(player.getUUID(), id, false);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Removed shop #" + id + "."), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    private static int removeTargeted(CommandContext<CommandSourceStack> ctx, boolean admin) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        Shop shop = ShopInteractor.resolveTarget(player, EconomyRuntime.shops(),
            com.mercatus.config.MercatusConfig.SHOP_MAX_DISTANCE_BLOCKS.get());
        if (shop == null) {
            ctx.getSource().sendFailure(Component.literal("No shop nearby."));
            return 0;
        }
        try {
            EconomyRuntime.shopService().removeShop(player.getUUID(), shop.id(), admin);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Removed shop #" + shop.id() + "."), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    private static int setPrice(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx);
        if (player == null) {
            return playersOnly(ctx.getSource());
        }
        Shop shop = ShopInteractor.resolveTarget(player, EconomyRuntime.shops(),
            com.mercatus.config.MercatusConfig.SHOP_MAX_DISTANCE_BLOCKS.get());
        if (shop == null) {
            ctx.getSource().sendFailure(Component.literal("No shop nearby."));
            return 0;
        }
        long major = IntegerArgumentType.getInteger(ctx, "price");
        try {
            EconomyRuntime.shopService().setPrice(player.getUUID(), shop.id(),
                major * 100L, false);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Shop #" + shop.id() + " price set to "
                    + EconomyRuntime.format(major * 100L) + "."), false);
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

    private static int playersOnly(CommandSourceStack source) {
        source.sendFailure(Component.literal(ChatFormatting.RED + "Players only."));
        return 0;
    }
}

