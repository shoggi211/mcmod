package com.mercatus.core.orders;

import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.shop.ShopService.StockView;
import com.mercatus.core.tx.TxType;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Escrowed limit-order book. Synchronized single-writer like the other
 * services. Item escrow for SELL orders is abstract: units leave the owner's
 * inventory at placement and are returned on cancellation; BUY orders lock
 * currency via an ORDER_ESCROW sink.
 *
 * Fee convention (matches shops/market): the filling counterparty pays the
 * fee — buyers pay gross+fee, sellers receive gross−fee — except that BUY
 * order sellers additionally need fee-sized balance because the order's
 * escrow only covers gross.
 */
public final class OrderBookService {

    public record Settings(int feeBasisPoints, int maxUnitsPerOrder,
                           long maxUnitPriceCents, long cooldownMillis) { }

    /** Result of a successful fill. */
    public record FillReceipt(long orderId, Order.Type type, String itemId,
                              int units, long grossCents, long feeCents) {
        public long fillerTotal() {
            return type == Order.Type.SELL ? grossCents + feeCents : grossCents - feeCents;
        }
    }

    private final OrderRepository repository;
    private final EconomyService economy;
    private final Clock clock;
    private volatile Settings settings;
    private final Map<Long, Order> orders = new HashMap<>();
    private long nextId = 1L;
    private final Map<UUID, Long> lastActionAt = new HashMap<>();

    public OrderBookService(OrderRepository repository, EconomyService economy,
                            Clock clock, Settings settings) {
        this.repository = repository;
        this.economy = economy;
        this.clock = clock;
        this.settings = settings;
        repository.load(orders);
        for (Long id : orders.keySet()) {
            nextId = Math.max(nextId, id + 1);
        }
    }

    public void updateSettings(Settings s) {
        this.settings = s;
    }

    // -------------------------------------------------------------- placement

    /**
     * Places a SELL order: extracts {@code qty} plain units from the owner's
     * stock view into the order's escrow.
     */
    public synchronized Order placeSellOrder(UUID ownerId, String itemId, long unitPriceCents,
                                             int qty, StockView ownerStock) {
        checkCooldown(ownerId);
        validatePrice(unitPriceCents);
        int want = clampUnits(qty);
        int held = ownerStock.countPlain(itemId);
        want = Math.min(want, held);
        if (want < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_ITEMS,
                "you hold no plain " + itemId);
        }
        ensureAccount(ownerId);
        int extracted = ownerStock.extract(itemId, want);
        try {
            persistOrder(newOrder(Order.Type.SELL, ownerId, itemId, unitPriceCents, extracted));
        } catch (RuntimeException persistenceFailure) {
            ownerStock.insert(itemId, extracted); // never lose items to a save error
            throw persistenceFailure;
        }
        return orders.get(nextId - 1);
    }

    /**
     * Places a BUY order: locks {@code unit × qty} currency via ORDER_ESCROW.
     */
    public synchronized Order placeBuyOrder(UUID ownerId, String itemId, long unitPriceCents,
                                            int qty) {
        checkCooldown(ownerId);
        validatePrice(unitPriceCents);
        int want = clampUnits(qty);
        ensureAccount(ownerId);
        long cost = Math.multiplyExact(unitPriceCents, (long) want);
        economy.withdraw(ownerId, cost, TxType.ORDER_ESCROW,
            "buy order escrow " + itemId + " x" + want, null);
        try {
            persistOrder(newOrder(Order.Type.BUY, ownerId, itemId, unitPriceCents, want));
        } catch (RuntimeException persistenceFailure) {
            economy.deposit(ownerId, cost, TxType.ORDER_REFUND,
                "order save failure refund", null);
            throw persistenceFailure;
        }
        return orders.get(nextId - 1);
    }

    // ------------------------------------------------------------------ fills

    /**
     * Fills a SELL order as a buyer: pays the owner gross+fee, receives goods.
     */
    public synchronized FillReceipt fillSellOrder(UUID buyerId, long orderId, int qty,
                                                  StockView buyerView) {
        checkCooldown(buyerId);
        Order order = requireOpen(orderId, Order.Type.SELL);
        requireNotSelf(buyerId, order);
        int want = clampUnits(qty);
        want = Math.min(want, order.remaining());
        if (want < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_POOL,
                "order fully filled");
        }
        if (buyerView.freeCapacity(order.itemId()) < want) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_SPACE,
                "not enough inventory space");
        }
        long gross = order.unitPriceCents() * (long) want;
        long fee = feeOn(gross);
        if (economy.balanceOf(buyerId) < gross + fee) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "need " + (gross + fee));
        }

        // Items first (space pre-checked), then money — compensating on
        // any money-leg failure by taking the goods straight back.
        int given = buyerView.insert(order.itemId(), want);
        if (given < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_SPACE,
                "could not transfer items");
        }
        try {
            long tradedGross = order.unitPriceCents() * (long) given;
            long tradedFee = feeOn(tradedGross);
            economy.transfer(buyerId, order.ownerId(), tradedGross, TxType.ORDER_TRADE,
                "fill sell order #" + orderId, null);
            if (tradedFee > 0) {
                economy.withdraw(buyerId, tradedFee, TxType.FEE,
                    "order #" + orderId + " fee", null);
            }
            reduceRemaining(orderId, given);
            markAction(buyerId);
            return new FillReceipt(orderId, Order.Type.SELL, order.itemId(),
                given, tradedGross, tradedFee);
        } catch (EconomyException moneyFailure) {
            buyerView.extract(order.itemId(), given); // rollback item leg
            throw moneyFailure;
        }
    }

    /**
     * Fills a BUY order as a seller: delivers goods, receives gross from
     * escrow minus nothing (fee charged to seller separately).
     */
    public synchronized FillReceipt fillBuyOrder(UUID sellerId, long orderId, int qty,
                                                 StockView sellerView) {
        checkCooldown(sellerId);
        Order order = requireOpen(orderId, Order.Type.BUY);
        requireNotSelf(sellerId, order);
        int want = clampUnits(qty);
        want = Math.min(want, order.remaining());
        if (want < 1) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_POOL,
                "order fully filled");
        }
        long gross = order.unitPriceCents() * (long) want;
        long fee = feeOn(gross);
        if (sellerView.countPlain(order.itemId()) < want) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_ITEMS,
                "you hold too few " + order.itemId());
        }
        if (economy.balanceOf(sellerId) < fee) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "you cannot cover the trading fee");
        }
        int extracted = sellerView.extract(order.itemId(), want);
        if (extracted < want) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_ITEMS,
                "items vanished during trade");
        }
        try {
            economy.deposit(sellerId, gross, TxType.ORDER_PAYOUT,
                "fill buy order #" + orderId, null);
            if (fee > 0) {
                economy.withdraw(sellerId, fee, TxType.FEE, "order #" + orderId + " fee", null);
            }
        } catch (EconomyException moneyFailure) {
            sellerView.insert(order.itemId(), extracted); // rollback item leg
            throw moneyFailure;
        }
        reduceRemaining(orderId, extracted);
        markAction(sellerId);
        return new FillReceipt(orderId, Order.Type.BUY, order.itemId(),
            extracted, gross, fee);
    }

    // ------------------------------------------------------------- lifecycle

    /**
     * Cancels an open order owned by {@code actor}. SELL orders return their
     * remaining items (space required); BUY orders refund remaining escrow.
     */
    public synchronized void cancelOrder(UUID actor, long orderId, boolean asAdmin,
                                         StockView ownerStock) {
        Order order = requireOpen(orderId, null);
        if (!asAdmin && !order.ownerId().equals(actor)) {
            throw new EconomyException(EconomyException.Reason.SHOP_NOT_OWNER,
                "not your order");
        }
        int remaining = order.remaining();
        switch (order.type()) {
            case SELL -> {
                int returned = ownerStock.insert(order.itemId(), remaining);
                if (returned < remaining) {
                    // keep order alive with whatever didn't fit
                    reduceRemainingPartial(orderId, returned);
                    throw new EconomyException(EconomyException.Reason.INSUFFICIENT_SPACE,
                        "freed " + returned + "/" + remaining
                            + " — clear space and retry");
                }
            }
            case BUY -> economy.deposit(order.ownerId(), order.escrowedCents(),
                TxType.ORDER_REFUND, "cancel buy order #" + orderId, null);
        }
        removeAndPersist(orderId);
    }

    public synchronized Order find(long id) {
        return orders.get(id);
    }

    public synchronized List<Order> all() {
        return new ArrayList<>(orders.values());
    }

    public synchronized List<Order> byOwner(UUID owner) {
        return orders.values().stream()
            .filter(o -> o.ownerId().equals(owner))
            .sorted(Comparator.comparingLong(Order::id))
            .toList();
    }

    /** Open orders for one item, best price first for the given side. */
    public synchronized List<Order> bookFor(String itemId, Order.Type type, int limit) {
        return orders.values().stream()
            .filter(o -> o.itemId().equals(itemId) && o.type() == type && o.remaining() > 0)
            .sorted(type == Order.Type.BUY
                ? Comparator.comparingLong(Order::unitPriceCents).reversed()
                : Comparator.comparingLong(Order::unitPriceCents))
            .limit(limit)
            .toList();
    }

    // -------------------------------------------------------------- internals

    private Order newOrder(Order.Type type, UUID ownerId, String itemId,
                           long unitPriceCents, int qty) {
        return new Order(nextId, type, ownerId, itemId.toLowerCase(),
            unitPriceCents, qty, 0, now());
    }

    private void persistOrder(Order o) {
        orders.put(o.id(), o);
        nextId = Math.max(nextId, o.id() + 1);
        try {
            repository.saveAll(orders);
        } catch (RuntimeException persistenceFailure) {
            // Roll the phantom order out of memory so escrow claims cannot
            // survive alongside their compensation (items/money returned).
            orders.remove(o.id());
            throw persistenceFailure;
        }
    }

    private void reduceRemaining(long orderId, int filled) {
        Order o = orders.get(orderId);
        Order updated = new Order(o.id(), o.type(), o.ownerId(), o.itemId(),
            o.unitPriceCents(), o.qtyTotal(), o.qtyFilled() + filled, o.createdAtEpochMs());
        orders.put(orderId, updated);
        repository.saveAll(orders);
    }

    /** Used when a cancelled SELL order could only partially return items. */
    private void reduceRemainingPartial(long orderId, int returned) {
        Order o = orders.get(orderId);
        Order updated = new Order(o.id(), o.type(), o.ownerId(), o.itemId(),
            o.unitPriceCents(), o.qtyTotal() - returned, o.qtyFilled(), o.createdAtEpochMs());
        orders.put(orderId, updated);
        repository.saveAll(orders);
    }

    private void removeAndPersist(long orderId) {
        orders.remove(orderId);
        repository.saveAll(orders);
    }

    private Order requireOpen(long id, Order.Type expected) {
        Order o = orders.get(id);
        if (o == null) {
            throw new EconomyException(EconomyException.Reason.ORDER_NOT_FOUND,
                "#" + id);
        }
        if (expected != null && o.type() != expected) {
            throw new EconomyException(EconomyException.Reason.ORDER_WRONG_SIDE,
                "#" + id + " is a " + o.type() + " order");
        }
        if (o.remaining() <= 0) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_POOL,
                "order fully filled");
        }
        return o;
    }

    private void requireNotSelf(UUID actor, Order order) {
        if (order.ownerId().equals(actor)) {
            throw new EconomyException(EconomyException.Reason.SELF_TRANSFER,
                "you cannot fill your own order");
        }
    }

    private void ensureAccount(UUID id) {
        economy.balanceOf(id); // throws UNKNOWN_ACCOUNT when missing
    }

    private long feeOn(long cents) {
        return cents * settings.feeBasisPoints() / 10_000L;
    }

    private void validatePrice(long cents) {
        if (cents <= 0 || cents > settings.maxUnitPriceCents()) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE,
                "price outside allowed range");
        }
    }

    private int clampUnits(int qty) {
        if (qty <= 0) {
            throw new EconomyException(EconomyException.Reason.NON_POSITIVE_AMOUNT, "qty");
        }
        return Math.min(qty, settings.maxUnitsPerOrder());
    }

    private void checkCooldown(UUID playerId) {
        if (settings.cooldownMillis() <= 0) {
            return;
        }
        Long last = lastActionAt.get(playerId);
        if (last != null && now() - last < settings.cooldownMillis()) {
            throw new EconomyException(EconomyException.Reason.RATE_LIMITED,
                "wait between order actions");
        }
    }

    private void markAction(UUID playerId) {
        lastActionAt.put(playerId, now());
    }

    private long now() {
        return clock.millis();
    }
}
