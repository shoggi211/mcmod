package com.mercatus.core.shop;

import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.TxType;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Authoritative player-shop operations.
 *
 * <p>Item movement is abstracted behind {@link StockView} so the core stays
 * Minecraft-free and fully unit-testable; the MC layer bridges real
 * inventories/containers to it. All money flows through {@link EconomyService}
 * with explicit journal types:</p>
 *
 * <ul>
 *   <li>Buy from a SELL shop: buyer pays gross+fee; owner receives gross
 *       (SHOP_PURCHASE transfer); fee destroyed (FEE sink).</li>
 *   <li>Sell to a BUY shop: owner pays gross from their balance; seller
 *       receives gross−fee (SHOP_REVENUE transfer + FEE sink).</li>
 * </ul>
 *
 * <p>Every method is synchronized (single server-thread writer, same contract
 * as the other services). Item legs run first and are compensated on money
 * failure — impossible in practice after pre-validation, but the code stays
 * rollback-correct by construction.</p>
 */
public final class ShopService {

    /**
     * Abstract view of one item stock (player inventory or shop container).
     * Implementations must be consistent within a single call.
     */
    public interface StockView {
        /** Units of itemId currently held (plain items only). */
        int countPlain(String itemId);

        /** Removes up to qty units; returns units actually removed. */
        int extract(String itemId, int qty);

        /** Inserts up to qty units; returns units actually inserted. */
        int insert(String itemId, int qty);

        /** Free capacity for additional units of itemId. */
        int freeCapacity(String itemId);
    }

    /** Result of an executed shop trade. */
    public record TradeReceipt(long shopId, Shop.TradeMode mode, String itemId,
                               int units, long unitPriceCents,
                               long grossCents, long feeCents) {
        public long counterpartyNetCents() {
            return mode == Shop.TradeMode.SELL ? grossCents + feeCents : grossCents - feeCents;
        }
    }

    public record Settings(int feeBasisPoints, int maxUnitsPerTrade,
                           long maxUnitPriceCents, long cooldownMillis,
                           double maxDistanceBlocks, long licenseFeeCents) {
        /** Legacy shape: no license fee. */
        public Settings(int feeBasisPoints, int maxUnitsPerTrade, long maxUnitPriceCents,
                        long cooldownMillis, double maxDistanceBlocks) {
            this(feeBasisPoints, maxUnitsPerTrade, maxUnitPriceCents,
                cooldownMillis, maxDistanceBlocks, 0L);
        }
    }

    private final ShopRepository repository;
    private final EconomyService economy;
    private final Clock clock;
    private volatile Settings settings;
    private final Map<Long, Shop> shops = new HashMap<>();
    private long nextId = 1L;
    private final Map<UUID, Long> lastTradeAt = new HashMap<>();

    public ShopService(ShopRepository repository, EconomyService economy,
                       Clock clock, Settings settings) {
        this.repository = repository;
        this.economy = economy;
        this.clock = clock;
        this.settings = settings;
        repository.load(shops);
        for (Long id : shops.keySet()) {
            nextId = Math.max(nextId, id + 1);
        }
    }

    public void updateSettings(Settings s) {
        this.settings = s;
    }

    // -------------------------------------------------------------- registry

    public synchronized Shop createShop(UUID ownerId, String dimensionKey,
                                        long x, long y, long z,
                                        Shop.TradeMode mode, String itemId,
                                        long unitPriceCents, String ownerName) {
        if (unitPriceCents <= 0 || unitPriceCents > settings.maxUnitPriceCents()) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE,
                "unit price outside allowed range");
        }
        // Ensure the owner has a wallet before anyone trades with them.
        economy.getOrCreateAccount(ownerId, ownerName == null ? "shop owner" : ownerName);
        // Business license: one-time sink charged at founding.
        if (settings.licenseFeeCents() > 0) {
            economy.withdraw(ownerId, settings.licenseFeeCents(), TxType.LICENSE,
                "shop license", null);
        }
        Shop shop = new Shop(nextId++, ownerId, dimensionKey, x, y, z,
            mode, itemId.toLowerCase(), unitPriceCents, now());
        shops.put(shop.id(), shop);
        persist();
        return shop;
    }

    /** Owner-only removal. Admins pass {@code asAdmin=true}. */
    public synchronized void removeShop(UUID actor, long shopId, boolean asAdmin) {
        Shop shop = requireShop(shopId);
        requireOwnership(actor, shop, asAdmin);
        shops.remove(shopId);
        persist();
    }

    public synchronized void setPrice(UUID actor, long shopId, long newUnitPriceCents,
                                      boolean asAdmin) {
        Shop shop = requireShop(shopId);
        requireOwnership(actor, shop, asAdmin);
        if (newUnitPriceCents <= 0 || newUnitPriceCents > settings.maxUnitPriceCents()) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE,
                "unit price outside allowed range");
        }
        shops.put(shopId, new Shop(shop.id(), shop.ownerId(), shop.dimensionKey(),
            shop.x(), shop.y(), shop.z(), shop.mode(), shop.itemId(),
            newUnitPriceCents, shop.createdAtEpochMs()));
        persist();
    }

    public synchronized Shop findShop(long id) {
        return shops.get(id);
    }

    public synchronized List<Shop> all() {
        return new ArrayList<>(shops.values());
    }

    public synchronized List<Shop> byOwner(UUID ownerId) {
        return shops.values().stream()
            .filter(s -> s.ownerId().equals(ownerId))
            .sorted(Comparator.comparingLong(Shop::id))
            .toList();
    }

    /** Nearest shop to a position within radius (same dimension). */
    public synchronized Shop nearest(String dimensionKey, long x, long y, long z,
                                     double maxDistanceBlocks) {
        Shop best = null;
        double bestD = maxDistanceBlocks * maxDistanceBlocks;
        for (Shop s : shops.values()) {
            if (!s.dimensionKey().equals(dimensionKey)) {
                continue;
            }
            double d = s.distanceSquared(x, y, z);
            if (d <= bestD) {
                bestD = d;
                best = s;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- trades

    /**
     * Player sells items into a BUY shop. The player's own inventory is
     * {@code playerView}; the shop container is {@code shopView}.
     */
    public synchronized TradeReceipt sellToShop(UUID sellerId, long shopId, int qty,
                                                StockView playerView, StockView shopView) {
        checkCooldown(sellerId);
        Shop shop = requireShop(shopId);
        ensureMode(shop, Shop.TradeMode.BUY);
        int want = clampTradable(qty);
        int held = playerView.countPlain(shop.itemId());
        want = Math.min(want, held);
        if (want < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_ITEMS,
                "you hold no plain " + shop.itemId());
        }
        // The shop container must physically hold what it buys.
        int capacity = shopView.freeCapacity(shop.itemId());
        want = Math.min(want, capacity);
        if (want < 1) {
            throw new EconomyException(EconomyException.Reason.SHOP_STORAGE_FULL,
                "shop storage is full");
        }

        long gross = shop.unitPriceCents() * want;
        long fee = feeOn(gross);
        var ownerAcc = economy.findAccount(shop.ownerId()).orElseThrow(
            () -> new EconomyException(EconomyException.Reason.UNKNOWN_ACCOUNT, "shop owner"));
        if (ownerAcc.balanceCents() < gross) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "shop owner cannot afford " + gross);
        }

        // Item leg first; compensate if money fails (cannot after checks).
        int extracted = playerView.extract(shop.itemId(), want);
        if (extracted < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_ITEMS,
                "items vanished during trade");
        }
        try {
            economy.transfer(shop.ownerId(), sellerId, gross, TxType.SHOP_REVENUE,
                "shop #" + shop.id() + " sale x" + extracted, null);
            if (fee > 0) {
                economy.withdraw(sellerId, fee, TxType.FEE,
                    "shop #" + shop.id() + " fee", null);
            }
            int stored = shopView.insert(shop.itemId(), extracted);
            if (stored < extracted) { // cannot happen post-check; keep honest
                playerView.insert(shop.itemId(), extracted - stored);
            }
        } catch (EconomyException moneyFailure) {
            playerView.insert(shop.itemId(), extracted); // rollback item leg
            throw moneyFailure;
        }
        markTraded(sellerId);
        persistIfDirty();
        return new TradeReceipt(shop.id(), shop.mode(), shop.itemId(),
            extracted, shop.unitPriceCents(), gross, fee);
    }

    /**
     * Player buys items from a SELL shop's stock container.
     */
    public synchronized TradeReceipt buyFromShop(UUID buyerId, long shopId, int qty,
                                                 StockView playerView, StockView shopView) {
        checkCooldown(buyerId);
        Shop shop = requireShop(shopId);
        ensureMode(shop, Shop.TradeMode.SELL);
        int stock = shopView.countPlain(shop.itemId());
        int space = playerView.freeCapacity(shop.itemId());
        int want = Math.min(clampTradable(qty), Math.min(stock, space));
        if (want < 1) {
            throw new EconomyException(stock < 1
                ? EconomyException.Reason.INSUFFICIENT_POOL
                : EconomyException.Reason.INSUFFICIENT_SPACE,
                stock < 1 ? "shop out of stock" : "not enough inventory space");
        }

        long gross = shop.unitPriceCents() * want;
        long fee = feeOn(gross);
        long required = gross + fee;
        if (economy.balanceOf(buyerId) < required) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "need " + required + ", have " + economy.balanceOf(buyerId));
        }

        int extracted = shopView.extract(shop.itemId(), want);
        int given = extracted > 0 ? playerView.insert(shop.itemId(), extracted) : 0;
        if (given < extracted) {
            // Compensate: push anything the player couldn't hold back into the shop.
            shopView.insert(shop.itemId(), extracted - given);
        }
        if (given < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_SPACE,
                "could not transfer items");
        }
        try {
            long tradedGross = shop.unitPriceCents() * given;
            long tradedFee = feeOn(tradedGross);
            economy.transfer(buyerId, shop.ownerId(), tradedGross, TxType.SHOP_PURCHASE,
                "shop #" + shop.id() + " purchase x" + given, null);
            if (tradedFee > 0) {
                economy.withdraw(buyerId, tradedFee, TxType.FEE,
                    "shop #" + shop.id() + " fee", null);
            }
            markTraded(buyerId);
            persistIfDirty();
            return new TradeReceipt(shop.id(), shop.mode(), shop.itemId(),
                given, shop.unitPriceCents(), tradedGross, tradedFee);
        } catch (EconomyException moneyFailure) {
            playerView.extract(shop.itemId(), given);
            shopView.insert(shop.itemId(), given); // rollback item leg
            throw moneyFailure;
        }
    }

    // -------------------------------------------------------------- internals

    private int clampTradable(int qty) {
        if (qty <= 0) {
            throw new EconomyException(EconomyException.Reason.NON_POSITIVE_AMOUNT, "qty");
        }
        return Math.min(qty, settings.maxUnitsPerTrade());
    }

    private long feeOn(long cents) {
        return cents * settings.feeBasisPoints() / 10_000L;
    }

    private void ensureMode(Shop shop, Shop.TradeMode expected) {
        if (shop.mode() != expected) {
            throw new EconomyException(EconomyException.Reason.SHOP_WRONG_MODE,
                "shop #" + shop.id() + " is a " + shop.mode() + " shop");
        }
    }

    private void requireOwnership(UUID actor, Shop shop, boolean asAdmin) {
        if (!asAdmin && !shop.ownerId().equals(actor)) {
            throw new EconomyException(EconomyException.Reason.SHOP_NOT_OWNER,
                "shop #" + shop.id() + " belongs to someone else");
        }
    }

    private Shop requireShop(long id) {
        Shop shop = shops.get(id);
        if (shop == null) {
            throw new EconomyException(EconomyException.Reason.SHOP_NOT_FOUND,
                "#" + id);
        }
        return shop;
    }

    private void checkCooldown(UUID playerId) {
        long cooldown = settings.cooldownMillis();
        if (cooldown <= 0) {
            return;
        }
        Long last = lastTradeAt.get(playerId);
        if (last != null && now() - last < cooldown) {
            throw new EconomyException(EconomyException.Reason.RATE_LIMITED,
                "wait between shop trades");
        }
    }

    private void markTraded(UUID playerId) {
        lastTradeAt.put(playerId, now());
    }

    /** Shops are small; every mutation persists immediately (atomic write). */
    private void persist() {
        repository.saveAll(shops);
    }

    private void persistIfDirty() {
        // Trades don't mutate shop metadata; kept for symmetry/future stats.
    }

    private long now() {
        return clock.millis();
    }
}
