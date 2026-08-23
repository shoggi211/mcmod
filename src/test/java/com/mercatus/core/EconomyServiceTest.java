package com.mercatus.core;

import com.mercatus.core.account.Account;
import com.mercatus.core.service.EconomyException;
import com.mercatus.core.service.EconomyService;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.TransactionRecord;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.core.tx.TxType;
import com.mercatus.persist.memory.InMemoryAccountRepository;
import com.mercatus.persist.memory.InMemoryLedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EconomyServiceTest {

    private static final long STARTING_GRANT = 10_000L; // $100.00
    private static final long MAX_BALANCE = 1_000_000_000_00L; // $1,000,000,000.00
    private static final long MAX_TX = 10_000_000_00L;         // $10,000,000.00

    private InMemoryAccountRepository accounts;
    private InMemoryLedgerRepository ledger;
    private EconomyService svc;
    private UUID alice;
    private UUID bob;

    @BeforeEach
    void setUp() {
        accounts = new InMemoryAccountRepository();
        ledger = new InMemoryLedgerRepository();
        Clock fixed = Clock.fixed(Instant.parse("2026-08-22T00:00:00Z"), ZoneOffset.UTC);
        svc = new EconomyService(accounts, ledger, fixed,
            new EconomyService.Settings(STARTING_GRANT, MAX_BALANCE, MAX_TX));
        alice = UUID.randomUUID();
        bob = UUID.randomUUID();
        svc.getOrCreateAccount(alice, "Alice");
        svc.getOrCreateAccount(bob, "Bob");
    }

    // ------------------------------------------------------------ provisioning

    @Test
    void startingGrantAppliedExactlyOnce() {
        assertEquals(STARTING_GRANT, svc.balanceOf(alice));
        svc.getOrCreateAccount(alice, "Alice");
        svc.getOrCreateAccount(alice, "Alice");
        assertEquals(STARTING_GRANT, svc.balanceOf(alice));
    }

    @Test
    void startingGrantIsJournalledAsCreation() {
        List<LedgerEntry> entries = ledger.stream()
            .filter(e -> e.primary().equals(alice)).toList();
        assertEquals(1, entries.size());
        LedgerEntry grant = entries.get(0);
        assertEquals(TxType.STARTING_GRANT, grant.type());
        assertEquals(TxFlow.CREDIT, grant.flow());
    }

    // -------------------------------------------------------------- transfers

    @Test
    void transferMovesMoneyBetweenAccounts() {
        TransactionRecord rec = svc.transfer(alice, bob, 4_000L, TxType.PAYMENT, "test", null);
        assertEquals(6_000L, svc.balanceOf(alice));
        assertEquals(14_000L, svc.balanceOf(bob));
        assertEquals(2, rec.entryIds().size());
        assertNotEquals(rec.entryIds().get(0), rec.entryIds().get(1));
    }

    @Test
    void failedTransferLeavesBothBalancesUntouched() {
        assertThrows(EconomyException.class,
            () -> svc.transfer(alice, bob, STARTING_GRANT + 1, TxType.PAYMENT, "overdraft", null));
        assertEquals(STARTING_GRANT, svc.balanceOf(alice));
        assertEquals(STARTING_GRANT, svc.balanceOf(bob));
        // No debit leg may have been written for the failed attempt.
        assertEquals(2, ledger.size()); // only the two starting grants
    }

    @Test
    void selfTransferRejected() {
        assertThrows(EconomyException.class,
            () -> svc.transfer(alice, alice, 100L, TxType.PAYMENT, "self", null));
    }

    @Test
    void unknownAccountRejected() {
        UUID ghost = UUID.randomUUID();
        assertThrows(EconomyException.class,
            () -> svc.transfer(alice, ghost, 100L, TxType.PAYMENT, "ghost", null));
    }

    @Test
    void zeroAndNegativeAmountsRejected() {
        assertThrows(EconomyException.class,
            () -> svc.transfer(alice, bob, 0L, TxType.PAYMENT, "zero", null));
        assertThrows(EconomyException.class,
            () -> svc.deposit(alice, -5L, TxType.ADMIN_GRANT, "negative", null));
    }

    // ------------------------------------------------------- creation/sinking

    @Test
    void depositRequiresCreationType() {
        assertThrows(EconomyException.class,
            () -> svc.deposit(alice, 100L, TxType.FEE, "wrong", null));
        svc.deposit(alice, 100L, TxType.ADMIN_GRANT, "ok", null);
        assertEquals(STARTING_GRANT + 100L, svc.balanceOf(alice));
    }

    @Test
    void withdrawRequiresDestructionType() {
        assertThrows(EconomyException.class,
            () -> svc.withdraw(alice, 100L, TxType.MARKET_SALE, "wrong", null));
        svc.withdraw(alice, 100L, TxType.ADMIN_TAKE, "ok", null);
        assertEquals(STARTING_GRANT - 100L, svc.balanceOf(alice));
    }

    @Test
    void withdrawCannotOverdraft() {
        assertThrows(EconomyException.class,
            () -> svc.withdraw(alice, STARTING_GRANT + 1, TxType.ADMIN_TAKE, "over", null));
        assertEquals(STARTING_GRANT, svc.balanceOf(alice));
    }

    // ------------------------------------------------------------------ caps

    @Test
    void perTransactionCapEnforced() {
        assertThrows(EconomyException.class,
            () -> svc.deposit(alice, MAX_TX + 100L, TxType.ADMIN_GRANT, "too big", null));
    }

    @Test
    void balanceCapEnforced() {
        long nearCap = MAX_BALANCE - STARTING_GRANT;
        assertThrows(EconomyException.class,
            () -> svc.deposit(alice, nearCap + 100L, TxType.ADMIN_GRANT, "cap", null));
    }

    // ------------------------------------------------------------ idempotency

    @Test
    void idempotencyKeyExecutesExactlyOnce() {
        String key = "order-123";
        svc.deposit(alice, 500L, TxType.DEPOSIT, "first", key);
        assertThrows(EconomyException.class,
            () -> svc.deposit(alice, 500L, TxType.DEPOSIT, "retry", key));
        assertEquals(STARTING_GRANT + 500L, svc.balanceOf(alice));
        assertTrue(svc.ledgerSize() == 3);
    }

    // ------------------------------------------------------------ invariants

    /**
     * Core conservation invariant under a deterministic pseudo-random op mix:
     * sum(CREDIT) - sum(DEBIT) == sum(balances), and no balance ever dips
     * below zero.
     */
    @Test
    void conservationHoldsAcrossRandomOperationSequence() {
        Random rng = new Random(42); // deterministic on purpose
        UUID carol = UUID.randomUUID();
        svc.getOrCreateAccount(carol, "Carol");

        long minObserved = Long.MAX_VALUE;
        for (int i = 0; i < 2_000; i++) {
            UUID from = switch (rng.nextInt(3)) { case 0 -> alice; case 1 -> bob; default -> carol; };
            UUID to = switch (rng.nextInt(3)) { case 0 -> alice; case 1 -> bob; default -> carol; };
            long amount = 1L + rng.nextInt(3_000);
            int op = rng.nextInt(10);
            try {
                switch (op) {
                    case 0, 1, 2, 3 -> svc.transfer(from, to, amount, TxType.PAYMENT, "sim", null);
                    case 4, 5 -> svc.deposit(from, amount % 500, TxType.ADMIN_GRANT, "sim+", null);
                    case 6 -> svc.withdraw(from, Math.min(amount, svc.balanceOf(from)),
                        TxType.ADMIN_TAKE, "sim-", null);
                    default -> svc.getOrCreateAccount(from, "x");
                }
            } catch (EconomyException expectedOnInvalidOps) {
                // rejections are part of the simulation; state must stay consistent
            }
            minObserved = Math.min(minObserved, Math.min(
                svc.balanceOf(alice), Math.min(svc.balanceOf(bob), svc.balanceOf(carol))));
        }

        assertTrue(minObserved >= 0, "a balance went negative during the run");

        long credits = ledger.stream().filter(e -> e.flow() == TxFlow.CREDIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long debits = ledger.stream().filter(e -> e.flow() == TxFlow.DEBIT)
            .mapToLong(LedgerEntry::amountCents).sum();
        long balances = svc.totalSupplyCents();
        assertEquals(balances, credits - debits,
            "conservation violated: credits-debits != sum(balances)");
    }

    /** Every balance change must leave a matching ledger trail (no silent mutation). */
    @Test
    void everyBalanceChangeIsJournalledWithResultingSnapshot() {
        Account a = svc.findAccount(alice).orElseThrow();
        svc.transfer(alice, bob, 2_500L, TxType.PAYMENT, "trail", null);
        List<LedgerEntry> mine = ledger.stream()
            .filter(e -> e.primary().equals(alice))
            .sorted(java.util.Comparator.comparingLong(LedgerEntry::id))
            .toList();
        LedgerEntry last = mine.get(mine.size() - 1);
        assertEquals(a.balanceCents(), last.resultingBalanceCents());
        assertEquals(TxFlow.DEBIT, last.flow());
        assertEquals(bob, last.counterparty());
    }

    // ----------------------------------------------------------- concurrency

    /** Concurrent transfers through the synchronized service must conserve money. */
    @Test
    void concurrentTransfersConserveTotalSupply() throws Exception {
        java.util.concurrent.ExecutorService pool =
            java.util.concurrent.Executors.newFixedThreadPool(8);
        long supplyBefore = svc.totalSupplyCents();
        try {
            for (int t = 0; t < 8; t++) {
                final int worker = t;
                pool.submit(() -> {
                    Random rng = new Random(1000 + worker);
                    for (int i = 0; i < 200; i++) {
                        try {
                            if (rng.nextBoolean()) {
                                svc.transfer(alice, bob, 7L, TxType.PAYMENT, "race", null);
                            } else {
                                svc.transfer(bob, alice, 7L, TxType.PAYMENT, "race", null);
                            }
                        } catch (EconomyException ignored) {
                            // insufficient funds at some moments is fine
                        }
                    }
                });
            }
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(supplyBefore, svc.totalSupplyCents(),
            "concurrent activity changed total supply — race condition!");
    }

    // ------------------------------------------------------------- aggregates

    @Test
    void flowAggregatesTrackCreationAndDestructionByType() {
        svc.deposit(alice, 1_000L, TxType.ADMIN_GRANT, "agg+", null);
        svc.deposit(alice, 500L, TxType.ADMIN_GRANT, "agg+", null);
        svc.deposit(bob, 300L, TxType.MARKET_SALE, "agg+", null);
        svc.withdraw(alice, 200L, TxType.FEE, "agg-", null);
        svc.withdraw(bob, 100L, TxType.ADMIN_TAKE, "agg-", null);

        var created = svc.createdByType();
        var destroyed = svc.destroyedByType();
        assertEquals(1_500L, created.get(TxType.ADMIN_GRANT));
        assertEquals(300L, created.get(TxType.MARKET_SALE));
        assertEquals(200L, destroyed.get(TxType.FEE));
        assertEquals(100L, destroyed.get(TxType.ADMIN_TAKE));

        long totalCreated = created.values().stream().mapToLong(Long::longValue).sum();
        long totalDestroyed = destroyed.values().stream().mapToLong(Long::longValue).sum();

        // Transfers must NOT appear in creation/destruction aggregates.
        svc.transfer(alice, bob, 777L, TxType.PAYMENT, "no-flow", null);
        assertEquals(totalCreated, svc.createdByType().values().stream()
            .mapToLong(Long::longValue).sum(), "transfer leaked into creation totals");
        assertEquals(totalDestroyed, svc.destroyedByType().values().stream()
            .mapToLong(Long::longValue).sum(), "transfer leaked into destruction totals");

        // Cross-check with the conservation invariant: grants are part of
        // totalCreated, so supply == created − destroyed exactly.
        assertEquals(svc.totalSupplyCents(), totalCreated - totalDestroyed,
            "aggregates disagree with balances");
    }

    @Test
    void startingGrantCountedAsCreation() {
        UUID carol = UUID.randomUUID();
        svc.getOrCreateAccount(carol, "Carol");
        // setUp already provisioned alice and bob; carol makes three grants.
        assertEquals(STARTING_GRANT * 3, svc.createdByType().get(TxType.STARTING_GRANT));
    }
}
