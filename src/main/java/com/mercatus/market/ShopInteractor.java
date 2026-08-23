package com.mercatus.market;

import com.mercatus.core.shop.Shop;
import com.mercatus.core.shop.ShopService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Bridges Minecraft world/inventory to the pure-core {@link ShopService.StockView}
 * abstraction and resolves shop targeting (look-at first, then nearest).
 */
public final class ShopInteractor {

    private ShopInteractor() {
    }

    /** Resolves the shop a player interacts with: raycast hit first, else nearest. */
    public static Shop resolveTarget(ServerPlayer player, ShopService shops,
                                     double maxDistanceBlocks) {
        HitResult hit = player.pick(4.5, 1.0f, false);
        if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult bhr) {
            BlockPos pos = bhr.getBlockPos();
            Shop at = shops.nearest(dimensionKey(player),
                pos.getX(), pos.getY(), pos.getZ(), 2.0);
            if (at != null) {
                return at;
            }
        }
        return shops.nearest(dimensionKey(player),
            player.getBlockX(), player.getBlockY(), player.getBlockZ(), maxDistanceBlocks);
    }

    public static String dimensionKey(ServerPlayer player) {
        return player.level().dimension().identifier().toString();
    }

    /** Opens the container backing {@code shop}, or null if unloaded/gone/other-dim. */
    public static Container containerFor(ServerPlayer player, Shop shop) {
        Level level = player.level();
        if (!dimensionKey(player).equals(shop.dimensionKey())) {
            return null;
        }
        return HopperBlockEntity.getContainerAt(level,
            new BlockPos((int) shop.x(), (int) shop.y(), (int) shop.z()));
    }

    /** View over the trading player's own inventory for one item id. */
    public static ShopService.StockView playerView(ServerPlayer player, String itemId) {
        Item item = MarketController.resolveItem(itemId).orElse(null);
        return new ShopService.StockView() {
            @Override public int countPlain(String id) {
                return item == null ? 0 : MarketController.countSellable(player, item);
            }
            @Override public int extract(String id, int qty) {
                return item == null ? 0 : MarketController.removeSellable(player, item, qty);
            }
            @Override public int insert(String id, int qty) {
                return item == null ? 0 : MarketController.giveItems(player, item, qty);
            }
            @Override public int freeCapacity(String id) {
                return item == null ? 0 : MarketController.freeCapacity(player, item);
            }
        };
    }

    /**
     * View over a shop's backing container. Only plain stacks of the shop's
     * item count as stock; insertion merges into matching plain stacks first.
     */
    public static ShopService.StockView containerView(Container container, Item item) {
        return new ShopService.StockView() {
            private boolean matches(ItemStack st) {
                return !st.isEmpty() && st.is(item)
                    && st.getComponentsPatch().isEmpty();
            }

            @Override public int countPlain(String id) {
                int n = 0;
                for (int i = 0; i < container.getContainerSize(); i++) {
                    ItemStack st = container.getItem(i);
                    if (matches(st)) {
                        n += st.getCount();
                    }
                }
                return n;
            }

            @Override public int extract(String id, int qty) {
                int remaining = qty;
                for (int i = 0; i < container.getContainerSize() && remaining > 0; i++) {
                    ItemStack st = container.getItem(i);
                    if (matches(st)) {
                        int take = Math.min(st.getCount(), remaining);
                        container.removeItem(i, take);
                        remaining -= take;
                    }
                }
                return qty - remaining;
            }

            @Override public int insert(String id, int qty) {
                if (item == null || qty <= 0) {
                    return 0;
                }
                int stackMax = item.getDefaultMaxStackSize();
                int remaining = qty;
                for (int i = 0; i < container.getContainerSize() && remaining > 0; i++) {
                    ItemStack st = container.getItem(i);
                    if (!st.isEmpty() && st.is(item) && st.getComponentsPatch().isEmpty()
                            && st.getCount() < stackMax) {
                        int put = Math.min(stackMax - st.getCount(), remaining);
                        st.grow(put);
                        container.setItem(i, st);
                        remaining -= put;
                    }
                }
                for (int i = 0; i < container.getContainerSize() && remaining > 0; i++) {
                    if (container.getItem(i).isEmpty()) {
                        int put = Math.min(stackMax, remaining);
                        container.setItem(i, new ItemStack(item, put));
                        remaining -= put;
                    }
                }
                return qty - remaining;
            }

            @Override public int freeCapacity(String id) {
                if (item == null) {
                    return 0;
                }
                int stackMax = item.getDefaultMaxStackSize();
                int cap = 0;
                for (int i = 0; i < container.getContainerSize(); i++) {
                    ItemStack st = container.getItem(i);
                    if (st.isEmpty()) {
                        cap += stackMax;
                    } else if (matches(st)) {
                        cap += stackMax - st.getCount();
                    }
                }
                return cap;
            }
        };
    }
}
