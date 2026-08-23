package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

import java.util.Collection;
import java.util.UUID;

/**
 * Player-facing wallet commands. Every amount arrives as an integer number of
 * major units typed by the user; all authoritative math happens in the core
 * service on the server thread. Clients never send balances.
 */
public final class MoneyCommands {

    private MoneyCommands() {
    }

    public static void register(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("money")
            .requires(src -> com.mercatus.EconomyRuntime.isRunning())
            .executes(MoneyCommands::showBalance));
        dispatcher.register(Commands.literal("balance")
            .requires(src -> com.mercatus.EconomyRuntime.isRunning())
            .executes(MoneyCommands::showBalance));
        dispatcher.register(Commands.literal("pay")
            .requires(src -> com.mercatus.EconomyRuntime.isRunning())
            .then(Commands.argument("player", GameProfileArgument.gameProfile())
                .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                    .executes(MoneyCommands::pay))));
    }

    private static int showBalance(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer self = ctx.getSource().getPlayerOrException();
        try {
            EconomyService svc = EconomyRuntime.svc();
            long cents = svc.balanceOf(self.getUUID());
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Balance: " + EconomyRuntime.format(cents)), false);
            return 1;
        } catch (EconomyException e) {
            return fail(ctx.getSource(), e);
        }
    }

    private static int pay(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer self = ctx.getSource().getPlayerOrException();
        Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(ctx, "player");
        if (targets.size() != 1) {
            ctx.getSource().sendFailure(Component.literal("Pay exactly one player."));
            return 0;
        }
        NameAndId target = targets.iterator().next();
        UUID targetId = target.id();
        long cents = IntegerArgumentType.getInteger(ctx, "amount") * 100L;
        try {
            EconomyService svc = EconomyRuntime.svc();
            String targetName = resolveName(svc, targetId, target.name());
            svc.transfer(self.getUUID(), targetId, cents, com.mercatus.core.tx.TxType.PAYMENT,
                "player payment", null);
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Paid " + EconomyRuntime.format(cents) + " to " + targetName), false);
            ServerPlayer onlineTarget = ctx.getSource().getServer().getPlayerList()
                .getPlayer(targetId);
            if (onlineTarget != null) {
                onlineTarget.sendSystemMessage(Component.literal(
                    "Received " + EconomyRuntime.format(cents) + " from "
                        + self.nameAndId().name()));
            }
            return 1;
        } catch (EconomyException e) {
            return fail(ctx.getSource(), e);
        }
    }

    private static String resolveName(EconomyService svc, UUID id, String fallbackName) {
        return svc.findAccount(id).map(a -> a.name() == null ? fallbackName : a.name())
            .orElse(fallbackName);
    }

    static int fail(CommandSourceStack source, EconomyException e) {
        String msg = switch (e.reason()) {
            case INSUFFICIENT_FUNDS -> "Insufficient funds.";
            case SELF_TRANSFER -> "You cannot pay yourself.";
            case NON_POSITIVE_AMOUNT, INVALID_AMOUNT -> "Invalid amount.";
            case AMOUNT_TOO_LARGE, CAP_EXCEEDED, OVERFLOW -> "Amount exceeds server limits.";
            case UNKNOWN_ACCOUNT -> "Unknown account.";
            case UNKNOWN_GOOD -> "Unknown good.";
            case INSUFFICIENT_POOL -> "Not enough stock in the market pool.";
            case RATE_LIMITED -> "You're trading too fast — slow down a moment.";
            case SHOP_NOT_FOUND -> "That shop no longer exists.";
            case SHOP_WRONG_MODE -> "This shop doesn't trade in that direction.";
            case SHOP_NOT_OWNER -> "You don't own this shop.";
            case SHOP_STORAGE_FULL -> "The shop's storage is full.";
            case INSUFFICIENT_ITEMS -> "You don't have enough of those items.";
            case INSUFFICIENT_SPACE -> "Not enough inventory space.";
            case ORDER_NOT_FOUND -> "That order no longer exists.";
            case ORDER_WRONG_SIDE -> "That order is on the other side of the book.";
            case DUPLICATE_IDEMPOTENCY_KEY -> "Duplicate transaction.";
        };
        source.sendFailure(Component.literal(msg));
        return 0;
    }
}

