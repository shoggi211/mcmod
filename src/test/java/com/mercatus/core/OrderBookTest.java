package com.mercatus.core;

import com.mercatus.core.orders.Order;
import com.mercatus.core.orders.OrderBookService;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Escrowed order book: placement, fills, fees, cancels, conservation. */
class OrderBookTest {

    private static final String IRON = "minecraft:iron_ingot";

    private InMemoryAccountRepository accounts;
    private InMemoryLedgerRepository ledger;
    private EconomyService economy;
    private OrderBookService book;
    private UUID maker;   // places orders
    private UUID taker;   // fills them

    /** Fake stock identical in shape to the shop test double. */
    static final class FakeStock implements com.mercatus.core.shop.ShopService.StockView {
        long units;
        FakeStock(long initial) { units = initial; }
        @Override public int countPlain(String itemId) { return (int) units; }
        @Override public int extract(String itemId, int qty) {
            int take = (int) Math.min(units, qty);
            units -= take;
            return take;
        }
        @Override public int insert(String itemId, int qty) { units += qty; return qty; }
        @Override public int freeCapacity(String itemId) { return Integer.MAX_VALUE; }
    }

    static final class InMemoryOrderRepo implements com.mercatus.core.orders.OrderRepository {
        @Override public void load(Map<Long, Order> into) { }
        @Override public void saveAll(Map<Long, Order> orders) { }
    }

    @BeforeEach
    void setUp() {
        accounts = new InMemoryAccountRepository();
        ledger = new InMemoryLedgerRepository();
        economy = new EconomyService(accounts, ledger,
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new EconomyService.Settings(10_000_00L, 1_000_000_000_00L, 10_000_000_00L));
        book = new OrderBookService(new InMemoryOrderRepo(), economy,
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new OrderBookService.Settings(200 /*2%*/, 2304, 10_000_00L, 0));
        maker = UUID.randomUUID();
        taker = UUID.randomUUID();
        economy.getOrCreateAccount(maker, "Maker");
        economy.getOrCreateAccount(taker, "Taker");
    }

    // -------------------------------------------------------------- sell side

    @Test
    void sellOrderEscrowsItemsAtPlacement() {
        FakeStock stock = new FakeStock(20);
        Order o = book.placeSellOrder(maker, IRON, 3_00L, 15, stock);
        assertEquals(5, stock.units, "items must leave the owner's hands");
        assertEquals(15, o.remaining());
    }

    @Test
    void sellOrderFillPaysOwnerAndFeesBuyer() {
        Order o = book.placeSellOrder(maker, IRON, 3_00L, 10, new FakeStock(10));

        var r = book.fillSellOrder(taker, o.id(), 4, new FakeStock(0));

        assertEquals(4, r.units());
        assertEquals(1_200L, r.grossCents());
        assertEquals(24L, r.feeCents());
        assertEquals(10_000_00L - 1_224L, economy.balanceOf(taker), "buyer pays gross+fee");
        assertEquals(10_000_00L + 1_200L, economy.balanceOf(maker), "owner gets gross");
    }

    @Test
    void sellOrderCancelReturnsItems() {
        FakeStock stock = new FakeStock(6);
        Order o = book.placeSellOrder(maker, IRON, 3_00L, 6, stock);
        book.cancelOrder(maker, o.id(), false, stock);
        assertEquals(6, stock.units, "items must come back on cancel");
        assertTrue(book.find(o.id()) == null || book.find(o.id()).remaining() == 0
            || !book.all().contains(book.find(o.id())),
            "cancelled order removed from book");
    }

    @Test
    void onlyOwnerCanCancel() {
        Order o = book.placeSellOrder(maker, IRON, 3_00L, 2, new FakeStock(2));
        assertThrows(EconomyException.class,
            () -> book.cancelOrder(taker, o.id(), false, new FakeStock(0)));
        book.cancelOrder(taker, o.id(), true, new FakeStock(0)); // admin bypass
    }

    // --------------------------------------------------------------- buy side

    @Test
    void buyOrderEscrowsMoneyAtPlacement() {
        Order o = book.placeBuyOrder(maker, IRON, 3_00L, 8);
        assertEquals(10_000_00L - 24_00L, economy.balanceOf(maker));
        assertEquals(24_00L, o.escrowedCents());
    }

    @Test
    void buyOrderFillPaysSellerFromEscrowAndChargesFee() {
        Order o = book.placeBuyOrder(maker, IRON, 3_00L, 10);
        long escrowedBefore = economy.balanceOf(maker);

        FakeStock sellerStock = new FakeStock(5);
        var r = book.fillBuyOrder(taker, o.id(), 5, sellerStock);

        assertEquals(5, r.units());
        assertEquals(0, sellerStock.units);
        assertEquals(10_000_00L + 15_00L - 30L, economy.balanceOf(taker)); // grant + gross − fee
        assertEquals(escrowedBefore, economy.balanceOf(maker), "escrow untouched by fill");

        // Cancel remainder → refund of what's left: grant − escrowed 3000 + refunded 1500.
        book.cancelOrder(maker, o.id(), false, new FakeStock(0));
        assertEquals(10_000_00L - 30_00L + 15_00L, economy.balanceOf(maker));
    }

    @Test
    void selfTradeRejectedBothDirections() {
        Order sell = book.placeSellOrder(maker, IRON, 3_00L, 2, new FakeStock(2));
        Order buy = book.placeBuyOrder(taker, IRON, 3_00L, 2);
        assertThrows(EconomyException.class,
            () -> book.fillSellOrder(maker, sell.id(), 1, new FakeStock(0)));
        assertThrows(EconomyException.class,
            () -> book.fillBuyOrder(taker, buy.id(), 1, new FakeStock(5)));
    }

    @Test
    void overfillClampsToRemaining() {
        Order o = book.placeSellOrder(maker, IRON, 3_00L, 3, new FakeStock(3));
        var r = book.fillSellOrder(taker, o.id(), 99, new FakeStock(0));
        assertEquals(3, r.units());
        assertThrows(EconomyException.class,
            () -> book.fillSellOrder(taker, o.id(), 1, new FakeStock(0)),
            "fully filled order must reject further fills");
    }

    @Test
    void buyerWithoutSpaceOrFundsCannotTakeEscrowedGoods() {
        Order o = book.placeSellOrder(maker, IRON, 3_00L, 2, new FakeStock(2));
        economy.withdraw(taker, economy.balanceOf(taker) - 10L,
            TxTypeHelper.adminTake(), "drain", null);
        assertThrows(EconomyException.class,
            () -> book.fillSellOrder(taker, o.id(), 2, new FakeStock(0)));
        // Goods stay escrowed: nothing was inserted into the empty buyer stock.
        assertEquals(2, o.remaining());
    }

    /** Tiny helper to keep imports tidy. */
    static final class TxTypeHelper {
        static com.mercatus.core.tx.TxType adminTake() {
            return com.mercatus.core.tx.TxType.ADMIN_TAKE;
        }
    }

    // ------------------------------------------------------------ invariants

    @Test
    void conservationHoldsAcrossMixedBookActivity() {
        java.util.Random rng = new java.util.Random(23);
        Map<UUID, FakeStock> stocks = new HashMap<>();
        stocks.put(maker, new FakeStock(200));
        stocks.put(taker, new FakeStock(200));

        for (int i = 0; i < 300; i++) {
            boolean makerActs = rng.nextBoolean();
            UUID actor = makerActs ? maker : taker;
            UUID other = makerActs ? taker : maker;
            try {
                int roll = rng.nextInt(10);
                if (roll < 2) {
                    book.placeSellOrder(actor, IRON, 3_00L, 1 + rng.nextInt(10),
                        stocks.get(actor));
                } else if (roll < 4) {
                    book.placeBuyOrder(actor, IRON, 3_00L, 1 + rng.nextInt(10));
                } else if (roll < 7) {
                    var sells = book.bookFor(IRON, Order.Type.SELL, 1);
                    var buys = book.bookFor(IRON, Order.Type.BUY, 1);
                    if (!sells.isEmpty() && sells.get(0).ownerId() != actor) {
                        book.fillSellOrder(actor, sells.get(0).id(), 1 + rng.nextInt(5),
                            stocks.get(actor));
                    } else if (!buys.isEmpty() && buys.get(0).ownerId() != actor) {
                        book.fillBuyOrder(actor, buys.get(0).id(), 1 + rng.nextInt(5),
                            stocks.get(actor));
                    }
                } else {
                    var mine = book.byOwner(actor);
                    if (!mine.isEmpty()) {
                        Order target = mine.get(rng.nextInt(mine.size()));
                        try {
                            book.cancelOrder(actor, target.id(), false, stocks.get(actor));
                        } catch (EconomyException spaceIssues) {
                            // cancel may legitimately fail on SELL space; fine
                        }
                    }
                }
            } catch (EconomyException expected) {
                // insufficient funds/items/rate limits — allowed
            }
        }

        long credits = ledger.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledger.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        assertEquals(economy.totalSupplyCents(), credits - debits,
            "order book activity violated global conservation");
        for (FakeStock s : stocks.values()) {
            assertTrue(s.units >= 0);
        }
    }
}
