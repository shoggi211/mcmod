package com.mercatus.market;

import com.mercatus.core.service.EconomyException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Optional;

/**
 * Server-authoritative item movement for market trades. The client never
 * reports what it holds — we count, remove, and give inventory server-side.
 * "Sellable" items must be plain (no components: no enchantments, custom
 * names, or damage), so enchanted gear cannot be dumped into the market.
 */
public final class MarketController {

    private MarketController() {
    }

    /** Resolves a good id ("minecraft:iron_ingot") to a registered item. */
    public static Optional<Item> resolveItem(String goodId) {
        Identifier id = Identifier.tryParse(goodId);
        if (id == null) {
            return Optional.empty();
        }
        Item item = BuiltInRegistries.ITEM.getValue(id);
        if (item == null || item == Items.AIR) {
            return Optional.empty();
        }
        return Optional.of(item);
    }

    private static boolean isPlain(ItemStack stack, Item item) {
        return !stack.isEmpty() && stack.is(item) && stack.getComponentsPatch().isEmpty();
    }

    /** Total count of plain units of {@code item} in main inventory + offhand. */
    public static int countSellable(ServerPlayer player, Item item) {
        Inventory inv = player.getInventory();
        int n = 0;
        for (ItemStack stack : inv.getNonEquipmentItems()) {
            if (isPlain(stack, item)) {
                n += stack.getCount();
            }
        }
        ItemStack offhand = inv.getItem(inv.getContainerSize() - 1);
        if (isPlain(offhand, item)) {
            n += offhand.getCount();
        }
        return n;
    }

    /** Removes up to {@code qty} plain units; returns the amount removed. */
    public static int removeSellable(ServerPlayer player, Item item, int qty) {
        Inventory inv = player.getInventory();
        int remaining = qty;
        remaining -= removeFromList(inv.getNonEquipmentItems(), item, remaining);
        if (remaining > 0) {
            int offhandSlot = inv.getContainerSize() - 1;
            ItemStack offhand = inv.getItem(offhandSlot);
            if (isPlain(offhand, item)) {
                int take = Math.min(offhand.getCount(), remaining);
                if (take >= offhand.getCount()) {
                    inv.setItem(offhandSlot, ItemStack.EMPTY);
                } else {
                    offhand.shrink(take);
                }
                remaining -= take;
            }
        }
        return qty - remaining;
    }

    private static int removeFromList(net.minecraft.core.NonNullList<ItemStack> list,
                                      Item item, int qty) {
        int remaining = qty;
        for (int i = 0; i < list.size() && remaining > 0; i++) {
            ItemStack stack = list.get(i);
            if (isPlain(stack, item)) {
                int take = Math.min(stack.getCount(), remaining);
                if (take >= stack.getCount()) {
                    list.set(i, ItemStack.EMPTY);
                } else {
                    stack.shrink(take);
                }
                remaining -= take;
            }
        }
        return qty - remaining;
    }

    /** Free capacity (in units) for plain stacks of {@code item}. */
    public static int freeCapacity(ServerPlayer player, Item item) {
        Inventory inv = player.getInventory();
        int max = new ItemStack(item).getMaxStackSize();
        int cap = 0;
        for (ItemStack stack : inv.getNonEquipmentItems()) {
            if (stack.isEmpty()) {
                cap += max;
            } else if (isPlain(stack, item)) {
                cap += max - stack.getCount();
            }
        }
        ItemStack offhand = inv.getItem(inv.getContainerSize() - 1);
        if (offhand.isEmpty()) {
            cap += max;
        } else if (isPlain(offhand, item)) {
            cap += max - offhand.getCount();
        }
        return cap;
    }

    /** Gives units in max-stack chunks; returns units actually inserted. */
    public static int giveItems(ServerPlayer player, Item item, int qty) {
        Inventory inv = player.getInventory();
        int max = new ItemStack(item).getMaxStackSize();
        int remaining = qty;
        while (remaining > 0) {
            int chunk = Math.min(remaining, max);
            if (!inv.add(new ItemStack(item, chunk))) {
                break; // inventory full (should be impossible after pre-check)
            }
            remaining -= chunk;
        }
        return qty - remaining;
    }

    /** Compensating action: remove exactly what a failed buy inserted. */
    public static void undoGive(ServerPlayer player, Item item, int units) {
        removeSellable(player, item, units);
    }

    /** Standard rejection for unknown goods at command level. */
    public static EconomyException unknownGood(String goodId) {
        return new EconomyException(EconomyException.Reason.UNKNOWN_GOOD, goodId);
    }
}
