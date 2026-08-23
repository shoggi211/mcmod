package com.mercatus.core;

import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.shop.Shop;
import com.mercatus.core.shop.ShopService;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.core.tx.TxType;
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
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Player-shop economics: permissions, modes, stock/space limits, fee sinks,
 * rollback correctness, and global conservation across shop activity.
 */
class ShopServiceTest {

    private static final String IRON = "minecraft:iron_ingot";
    private static final long UNIT = 3_00L; // $3.00

    private InMemoryAccountRepository accounts;
    private InMemoryLedgerRepository ledger;
    private EconomyService economy;
    private ShopService shops;
    private UUID owner;
    private UUID seller;

    /** Fake stock: unlimited capacity, exact counting — pure core test double. */
    static final class FakeStock implements ShopService.StockView {
        long units;
        final AtomicLong extractCalls = new AtomicLong();

        FakeStock(long initial) {
            this.units = initial;
        }

        @Override public int countPlain(String itemId) {
            return (int) units;
        }

        @Override public int extract(String itemId, int qty) {
            extractCalls.incrementAndGet();
            int take = (int) Math.min(units, qty);
            units -= take;
            return take;
        }

        @Override public int insert(String itemId, int qty) {
            units += qty;
            return qty;
        }

        @Override public int freeCapacity(String itemId) {
            return Integer.MAX_VALUE;
        }
    }

    /** Stock that refuses inserts (full container). */
    static final class FullStock implements ShopService.StockView {
        @Override public int countPlain(String itemId) { return 0; }
        @Override public int extract(String itemId, int qty) { return 0; }
        @Override public int insert(String itemId, int qty) { return 0; }
        @Override public int freeCapacity(String itemId) { return 0; }
    }

    @BeforeEach
    void setUp() {
        accounts = new InMemoryAccountRepository();
        ledger = new InMemoryLedgerRepository();
        economy = new EconomyService(accounts, ledger,
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new EconomyService.Settings(10_000_00L, 1_000_000_000_00L, 10_000_000_00L));
        shops = new ShopService(new InMemoryShopRepo(), economy,
            Clock.fixed(Instant.parse("2026-08-23T00:00:00Z"), ZoneOffset.UTC),
            new ShopService.Settings(200 /*2% fee*/, 576, 10_000_00L, 0, 8.0));
        owner = UUID.randomUUID();
        seller = UUID.randomUUID();
        economy.getOrCreateAccount(owner, "Owner");
        economy.getOrCreateAccount(seller, "Seller");
    }

    static final class InMemoryShopRepo implements com.mercatus.core.shop.ShopRepository {
        @Override public void load(Map<Long, Shop> into) { }
        @Override public void saveAll(Map<Long, Shop> shops) { }
    }

    private Shop buyShop() {
        return shops.createShop(owner, "minecraft:overworld", 10, 64, 10,
            Shop.TradeMode.BUY, IRON, UNIT, "Owner");
    }

    private Shop sellShop(long initialStock) {
        Shop s = shops.createShop(owner, "minecraft:overworld", 10, 64, 12,
            Shop.TradeMode.SELL, IRON, UNIT, "Owner");
        shopStocks.computeIfAbsent(s.id(), k -> new FakeStock(initialStock));
        return s;
    }

    private final Map<Long, FakeStock> shopStocks = new HashMap<>();

    // -------------------------------------------------------------- creation

    @Test
    void createAssignsSequentialIdsAndPersists() {
        Shop a = buyShop();
        Shop b = shops.createShop(owner, "minecraft:overworld", 1, 2, 3,
            Shop.TradeMode.SELL, IRON, 5_00L, "Owner");
        assertEquals(a.id() + 1, b.id());
        assertEquals(2, shops.all().size());
    }

    @Test
    void priceAboveCapRejected() {
        assertThrows(EconomyException.class, () -> shops.createShop(owner,
            "minecraft:overworld", 0, 0, 0, Shop.TradeMode.BUY, IRON,
            10_001_00L, "Owner"));
    }

    // ------------------------------------------------------------ permissions

    @Test
    void onlyOwnerCanRemoveOrReprice() {
        Shop shop = buyShop();
        assertThrows(EconomyException.class,
            () -> shops.removeShop(seller, shop.id(), false));
        assertThrows(EconomyException.class,
            () -> shops.setPrice(seller, shop.id(), 9_00L, false));
        shops.setPrice(owner, shop.id(), 9_00L, false);
        shops.removeShop(owner, shop.id(), false);
        assertEquals(0, shops.all().size());
    }

    // ------------------------------------------------------- sell-to-buy-shop

    @Test
    void sellingToShopMovesItemsAndMoneyWithFee() {
        Shop shop = buyShop();
        FakeStock shopStock = new FakeStock(0);
        FakeStock sellerInv = new FakeStock(10);

        var r = shops.sellToShop(seller, shop.id(), 4, sellerInv, shopStock);

        assertEquals(4, r.units());
        assertEquals(1_200L, r.grossCents());
        assertEquals(24L, r.feeCents()); // 2%
        assertEquals(1_176L, r.counterpartyNetCents());

        assertEquals(6, sellerInv.units);
        assertEquals(4, shopStock.units); // goods now belong to the shop container
        assertEquals(10_000_00L - 1_200L, economy.balanceOf(owner));
        assertEquals(10_000_00L + 1_176L, economy.balanceOf(seller));
    }

    @Test
    void sellPartialWhenHoldingFewer() {
        Shop shop = buyShop();
        var r = shops.sellToShop(seller, shop.id(), 100, new FakeStock(7), new FakeStock(0));
        assertEquals(7, r.units());
    }

    @Test
    void sellRejectedWhenShopStorageFull() {
        Shop shop = buyShop();
        EconomyException e = assertThrows(EconomyException.class,
            () -> shops.sellToShop(seller, shop.id(), 1, new FakeStock(5), new FullStock()));
        assertEquals(EconomyException.Reason.SHOP_STORAGE_FULL, e.reason());
    }

    @Test
    void sellRollsBackItemsIfOwnerCannotPay() {
        Shop shop = buyShop();
        // Drain owner below the price of 4 units.
        economy.withdraw(owner, economy.balanceOf(owner) - 1_000L,
            TxType.ADMIN_TAKE, "drain", null);

        FakeStock sellerInv = new FakeStock(10);
        EconomyException e = assertThrows(EconomyException.class,
            () -> shops.sellToShop(seller, shop.id(), 4, sellerInv, new FakeStock(0)));
        assertEquals(EconomyException.Reason.INSUFFICIENT_FUNDS, e.reason());
        assertEquals(10, sellerInv.units, "seller's items must be returned");
        assertEquals(1_000L, economy.balanceOf(owner), "owner must not be charged");
    }

    @Test
    void wrongModeRejected() {
        Shop sell = sellShop(10);
        EconomyException e = assertThrows(EconomyException.class,
            () -> shops.sellToShop(seller, sell.id(), 1, new FakeStock(5), new FakeStock(0)));
        assertEquals(EconomyException.Reason.SHOP_WRONG_MODE, e.reason());
    }

    // ----------------------------------------------------- buy-from-sell-shop

    @Test
    void buyingFromShopTransfersToOwnerAndChargesFee() {
        Shop shop = sellShop(10);
        FakeStock buyerInv = new FakeStock(0);

        var r = shops.buyFromShop(seller, shop.id(), 4, buyerInv,
            shopStocks.get(shop.id()));

        assertEquals(4, r.units());
        assertEquals(1_200L, r.grossCents());
        assertEquals(1_224L, r.counterpartyNetCents()); // gross + fee
        assertEquals(4, buyerInv.units);
        assertEquals(6, shopStocks.get(shop.id()).units);
        assertEquals(10_000_00L - 1_224L, economy.balanceOf(seller));
        assertEquals(10_000_00L + 1_200L, economy.balanceOf(owner));
    }

    @Test
    void buyPartialWhenStockLow() {
        Shop shop = sellShop(3);
        var r = shops.buyFromShop(seller, shop.id(), 50, new FakeStock(0),
            shopStocks.get(shop.id()));
        assertEquals(3, r.units());
    }

    @Test
    void buyRollsBackItemsIfBuyerCannotAfford() {
        Shop shop = sellShop(10);
        economy.withdraw(seller, economy.balanceOf(seller) - 100L,
            TxType.ADMIN_TAKE, "drain", null);
        FakeStock buyerInv = new FakeStock(0);
        EconomyException e = assertThrows(EconomyException.class,
            () -> shops.buyFromShop(seller, shop.id(), 4, buyerInv,
                shopStocks.get(shop.id())));
        assertEquals(EconomyException.Reason.INSUFFICIENT_FUNDS, e.reason());
        assertEquals(0, buyerInv.units, "buyer must not keep goods");
        assertEquals(10, shopStocks.get(shop.id()).units, "stock must be restored");
    }

    // ------------------------------------------------------------- invariants

    @Test
    void conservationHoldsAcrossMixedShopActivity() {
        java.util.Random rng = new java.util.Random(11);
        Shop buy = buyShop();
        Shop sell = sellShop(50);
        FakeStock buyStock = new FakeStock(0);
        FakeStock sellStock = shopStocks.get(sell.id());

        for (int i = 0; i < 300; i++) {
            try {
                if (rng.nextBoolean()) {
                    shops.sellToShop(seller, buy.id(), 1 + rng.nextInt(20),
                        new FakeStock(100), buyStock);
                } else {
                    shops.buyFromShop(seller, sell.id(), 1 + rng.nextInt(20),
                        new FakeStock(0), sellStock);
                }
            } catch (EconomyException expected) {
                // owner broke / shop empty / caps — allowed, state must stay sane
            }
        }

        long credits = ledger.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledger.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        assertEquals(economy.totalSupplyCents(), credits - debits,
            "shop activity violated global conservation");
        assertTrue(economy.balanceOf(seller) >= 0);
        assertTrue(economy.balanceOf(owner) >= 0);
        assertTrue(buyStock.units >= 0);
        assertTrue(sellStock.units >= 0);
    }
}
