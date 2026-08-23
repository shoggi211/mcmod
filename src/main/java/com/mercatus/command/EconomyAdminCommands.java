package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.config.MercatusConfig;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.TxType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.players.NameAndId;

import java.util.Collection;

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
            .requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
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
            .then(Commands.literal("reload").executes(EconomyAdminCommands::reload)));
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
            ctx.getSource().sendSuccess(() -> Component.literal(
                "=== Mercatus economy ===\n"
                    + "Currency: " + MercatusConfig.currencyName() + "\n"
                    + "Total supply: " + EconomyRuntime.format(svc.totalSupplyCents()) + "\n"
                    + "Accounts: " + svc.accountCount() + "\n"
                    + "Ledger entries: " + svc.ledgerSize()), false);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        try {
            EconomyRuntime.svc().updateSettings(MercatusConfig.toSettings());
            EconomyRuntime.flush();
            ctx.getSource().sendSuccess(() -> Component.literal(
                "Mercatus configuration reloaded."), true);
            return 1;
        } catch (EconomyException e) {
            return MoneyCommands.fail(ctx.getSource(), e);
        }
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
