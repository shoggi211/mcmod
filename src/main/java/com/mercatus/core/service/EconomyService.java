package com.mercatus.core.service;

import com.mercatus.core.account.Account;
import com.mercatus.core.account.AccountRepository;
import com.mercatus.core.money.MoneyMath;
import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.LedgerRepository;
import com.mercatus.core.tx.TransactionRecord;
import com.mercatus.core.tx.TxFlow;
import com.mercatus.core.tx.TxType;

import java.time.Clock;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The single authoritative mutation path for the economy.
 *
 * <p>Threading: every method is {@code synchronized}. On a live server all
 * callers run on the main server thread, so contention is nil; the monitor
 * exists so a future async caller cannot corrupt state silently. Multi-leg
 * atomicity follows from validate-then-commit inside one monitor hold.</p>
 *
 * <p>Invariants (enforced here, proven in the test suite):</p>
 * <ul>
 *   <li>balances never go negative</li>
 *   <li>money is only created through explicit source types</li>
 *   <li>money is only destroyed through explicit sink types</li>
 *   <li>every balance change produces exactly one ledger entry</li>
 *   <li>a given idempotency key executes at most once</li>
 * </ul>
 */
public final class EconomyService {

    /** Tunable limits injected from configuration; swapped atomically on reload. */
    public record Settings(long startingGrantCents, long maxBalanceCents, long maxSingleTxCents,
                           int paymentTaxBasisPoints, long paymentTaxFreeThresholdCents) {
        /** Legacy shape: no payment tax. */
        public Settings(long startingGrantCents, long maxBalanceCents, long maxSingleTxCents) {
            this(startingGrantCents, maxBalanceCents, maxSingleTxCents, 0, 0L);
        }

        public Settings {
            if (startingGrantCents < 0) {
                throw new IllegalArgumentException("negative starting grant");
            }
            if (paymentTaxBasisPoints < 0 || paymentTaxBasisPoints > 5_000) {
                throw new IllegalArgumentException("payment tax out of range");
            }
            if (paymentTaxFreeThresholdCents < 0) {
                paymentTaxFreeThresholdCents = 0;
            }
        }
    }

    private static final Set<TxType> CREATION_TYPES = Collections.unmodifiableSet(EnumSet.of(
        TxType.STARTING_GRANT, TxType.ADMIN_GRANT, TxType.DEPOSIT, TxType.MARKET_SALE,
        TxType.ORDER_REFUND, TxType.ORDER_PAYOUT));
    private static final Set<TxType> DESTRUCTION_TYPES = Collections.unmodifiableSet(EnumSet.of(
        TxType.ADMIN_TAKE, TxType.WITHDRAWAL, TxType.FEE, TxType.TAX,
        TxType.LICENSE, TxType.MARKET_PURCHASE, TxType.ORDER_ESCROW));
    private static final Set<TxType> TRANSFER_TYPES = Collections.unmodifiableSet(EnumSet.of(
        TxType.PAYMENT, TxType.SHOP_REVENUE, TxType.SHOP_PURCHASE, TxType.TRANSFER,
        TxType.ORDER_TRADE));

    private final AccountRepository accounts;
    private final LedgerRepository ledger;
    private final Clock clock;
    private final boolean writeThroughAccounts;
    private volatile Settings settings;
    /** Lifetime currency created per source type ([0]) / destroyed per sink type ([1]). */
    private final java.util.Map<TxType, long[]> flows = new java.util.EnumMap<>(TxType.class);
    private volatile boolean accountsDirty = false;

    /**
     * @param writeThroughAccounts when true (default for compatibility),
     *     every operation rewrites the account store immediately; when false,
     *     account saves are batched until {@link #flush()} (autosave/stop).
     *     The ledger is always flushed per operation either way.
     */
    public EconomyService(AccountRepository accounts, LedgerRepository ledger,
                          Clock clock, Settings initialSettings) {
        this(accounts, ledger, clock, initialSettings, true);
    }

    public EconomyService(AccountRepository accounts, LedgerRepository ledger,
                          Clock clock, Settings initialSettings, boolean writeThroughAccounts) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.clock = clock;
        this.writeThroughAccounts = writeThroughAccounts;
        this.settings = initialSettings;
    }

    // ---------------------------------------------------------------- state

    public Settings settings() {
        return settings;
    }

    public synchronized void updateSettings(Settings newSettings) {
        this.settings = newSettings;
    }

    /**
     * Creates the wallet if absent (journalling the configured starting grant
     * exactly once) and refreshes the stored player name.
     */
    public synchronized Account getOrCreateAccount(UUID playerId, String playerName) {
        Optional<Account> existing = accounts.find(playerId);
        if (existing.isPresent()) {
            existing.get().rename(playerName);
            persistBoth();
            return existing.get();
        }
        Account acc = accounts.getOrCreate(playerId, playerName, now());
        long grant = Math.min(settings().startingGrantCents(), effectiveCap());
        if (grant > 0) {
            long newBalance = acc.applyCredit(grant, effectiveCap());
            LedgerEntry entry = append(TxType.STARTING_GRANT, TxFlow.CREDIT, acc, null, grant,
                newBalance, "starting grant", null, LedgerEntry.UNASSIGNED_ID);
            recordFlow(TxType.STARTING_GRANT, TxFlow.CREDIT, grant);
            persistBoth();
        }
        return acc;
    }

    public synchronized Optional<Account> findAccount(UUID playerId) {
        return accounts.find(playerId);
    }

    /** Resolves an account by exact player name (case-insensitive). */
    public synchronized Optional<Account> findByName(String name) {
        String lower = name.toLowerCase();
        return accounts.all().stream()
            .filter(a -> a.name() != null && a.name().toLowerCase().equals(lower))
            .findFirst();
    }

    public synchronized long balanceOf(UUID playerId) {
        return requireAccount(playerId).balanceCents();
    }

    /** Total currency in existence: sum of all balances (overflow fails loudly). */
    public synchronized long totalSupplyCents() {
        long sum = 0;
        for (Account a : accounts.all()) {
            sum = Math.addExact(sum, a.balanceCents());
        }
        return sum;
    }

    public synchronized int accountCount() {
        return accounts.count();
    }

    public synchronized long ledgerSize() {
        return ledger.size();
    }

    /** Read-only view of all accounts (for export/audit tooling). */
    public synchronized java.util.Collection<Account> allAccounts() {
        return accounts.all();
    }

    /** Most recent journal entries, oldest first (bounded). */
    public synchronized List<LedgerEntry> recentLedger(int maxEntries) {
        return ledger.tail(Math.min(Math.max(1, maxEntries), 50_000));
    }

    /** Most recent entries touching the given account, newest first. */
    public synchronized List<LedgerEntry> recentLedgerFor(UUID accountId, int maxEntries) {
        var stream = ledger.tail(20_000).stream()
            .filter(e -> accountId.equals(e.primary())
                || accountId.equals(e.counterparty()));
        // newest first for audit readability
        var list = stream.sorted(java.util.Comparator.comparingLong(LedgerEntry::id).reversed())
            .limit(Math.max(1, maxEntries))
            .toList();
        return list;
    }

    // ------------------------------------------------------ phase 5: taxation

    /** Tax (in cents) levied on a payment of {@code cents}, or 0 if exempt. */
    private long paymentTaxOn(long cents) {
        Settings s = settings;
        if (s.paymentTaxBasisPoints() <= 0 || cents <= s.paymentTaxFreeThresholdCents()) {
            return 0;
        }
        return cents * s.paymentTaxBasisPoints() / 10_000L;
    }

    /**
     * Runs one wealth-tax pass: every account above {@code thresholdCents}
     * pays {@code basisPoints} of its EXCESS, rounded down; levies below
     * {@code minLevyCents} are skipped to avoid journal spam.
     *
     * @return record of accounts levied and total destroyed
     */
    public record WealthTaxResult(int accountsLevied, long totalLeviedCents) { }

    public synchronized WealthTaxResult applyWealthTax(long thresholdCents,
                                                       int basisPoints, long minLevyCents) {
        if (basisPoints < 0 || basisPoints > 10_000) {
            throw new IllegalArgumentException("basisPoints out of range: " + basisPoints);
        }
        if (minLevyCents < 0) {
            minLevyCents = 0;
        }
        if (basisPoints == 0 || thresholdCents < 0) {
            return new WealthTaxResult(0, 0);
        }
        int levied = 0;
        long total = 0;
        for (Account a : accounts.all()) {
            long excess = a.balanceCents() - thresholdCents;
            if (excess <= 0) {
                continue;
            }
            long levy;
            try {
                levy = Math.multiplyExact(excess, basisPoints) / 10_000L;
            } catch (ArithmeticException overflow) {
                // Safe without the min(): (excess/10_000)*bp <= excess because
                // bp is pre-validated to <= 10_000.
                levy = excess / 10_000L * basisPoints;
            }
            if (levy < minLevyCents || levy > a.balanceCents()) {
                continue;
            }
            // Levies may exceed the per-transaction cap on very rich wallets —
            // apply in chunks so large fortunes are taxed like everyone else.
            boolean anyApplied = false;
            long remaining = levy;
            while (remaining > 0) {
                long chunk = Math.min(remaining, settings().maxSingleTxCents());
                try {
                    withdraw(a.id(), chunk, TxType.TAX, "wealth tax", null);
                    total += chunk;
                    remaining -= chunk;
                    anyApplied = true;
                } catch (EconomyException raced) {
                    if (raced.reason() == EconomyException.Reason.INSUFFICIENT_FUNDS
                            || raced.reason() == EconomyException.Reason.CAP_EXCEEDED) {
                        break; // balance moved under us; next pass catches the rest
                    }
                    throw raced;
                }
            }
            if (anyApplied) {
                levied++;
            }
        }
        return new WealthTaxResult(levied, total);
    }

    // ------------------------------------------------- phase 5: wealth stats

    /** Point-in-time wealth distribution snapshot. */
    public record WealthSnapshot(
        int accountCount,
        long totalSupplyCents,
        long meanCents,
        long medianCents,
        List<WealthEntry> richest,
        int[] quintileSharePercent   // index 0 = richest quintile … 4 = poorest
    ) { }

    public record WealthEntry(UUID accountId, String name, long balanceCents) { }

    /**
     * Quintile shares: what percentage of total supply the richest 20% hold,
     * the next 20%, etc. Rounding may leave the shares summing to ±1% of 100.
     */
    public synchronized WealthSnapshot wealthSnapshot(int topN) {
        List<Account> sorted = accounts.all().stream()
            .sorted(java.util.Comparator.comparingLong(Account::balanceCents).reversed())
            .toList();
        int n = sorted.size();
        long supply = totalSupplyCents();

        long mean = n == 0 ? 0 : supply / n;
        long median;
        if (n == 0) {
            median = 0;
        } else if (n % 2 == 1) {
            median = sorted.get(n / 2).balanceCents();
        } else {
            median = (sorted.get(n / 2 - 1).balanceCents()
                + sorted.get(n / 2).balanceCents()) / 2;
        }

        List<WealthEntry> top = new java.util.ArrayList<>(Math.min(topN, n));
        for (int i = 0; i < Math.min(topN, n); i++) {
            Account a = sorted.get(i);
            top.add(new WealthEntry(a.id(), a.name(), a.balanceCents()));
        }

        int[] quintileShares = new int[5];
        if (n > 0 && supply > 0) {
            int quintileSize = Math.max(1, n / 5);
            for (int q = 0; q < 5; q++) {
                int from = q * quintileSize;
                int to = (q == 4) ? n : Math.min(n, (q + 1) * quintileSize);
                long sum = 0;
                for (int i = from; i < to; i++) {
                    sum += sorted.get(i).balanceCents();
                }
                quintileShares[q] = (int) Math.round(sum * 100.0 / supply);
            }
        }
        return new WealthSnapshot(n, supply, mean, median, top, quintileShares);
    }

    // -------------------------------------------- phase 5: activity counters

    private final long[] minuteBuckets = new long[60]; // rolling last hour
    private long currentMinuteStart = Long.MIN_VALUE;

    /** Ages the ring buffer to the current minute without recording anything. */
    private void ageBuckets() {
        long minute = clock.millis() / 60_000L;
        if (currentMinuteStart == Long.MIN_VALUE) {
            currentMinuteStart = minute;
            return;
        }
        if (minute > currentMinuteStart) {
            // Only rotate forward; a backwards clock step must not freeze
            // stale counts into the window or wipe live buckets.
            long shift = Math.min(minute - currentMinuteStart, minuteBuckets.length);
            for (long s = 0; s < shift; s++) {
                System.arraycopy(minuteBuckets, 1, minuteBuckets, 0, minuteBuckets.length - 1);
                minuteBuckets[minuteBuckets.length - 1] = 0;
            }
            currentMinuteStart = minute;
        }
    }

    private void noteTransaction() {
        ageBuckets();
        minuteBuckets[minuteBuckets.length - 1]++;
    }

    /** Successful economy transactions in roughly the last hour. Read-only. */
    public synchronized long transactionsLastHour() {
        ageBuckets();
        long sum = 0;
        for (long v : minuteBuckets) {
            sum += v;
        }
        return sum;
    }

    // ----------------------------------------------------- phase 5: supply trend

    private final com.mercatus.core.market.PriceHistory supplyHistory =
        new com.mercatus.core.market.PriceHistory(256);

    /** Call once per market tick with the shared monotonic tick sequence. */
    public synchronized void sampleSupply(long tickSeq) {
        supplyHistory.add(tickSeq, totalSupplyCents());
    }

    /** Supply % change over the window (empty until enough samples). */
    public synchronized Optional<Double> supplyTrendPct(long windowTicks, long tickSeq) {
        return supplyHistory.changePct(windowTicks, tickSeq);
    }

    /** Currency created since server start, per source type (unmodifiable). */
    public synchronized java.util.Map<TxType, Long> createdByType() {
        java.util.Map<TxType, Long> out = new java.util.EnumMap<>(TxType.class);
        flows.forEach((t, pair) -> {
            if (pair[0] > 0) {
                out.put(t, pair[0]);
            }
        });
        return java.util.Collections.unmodifiableMap(out);
    }

    /** Currency destroyed since server start, per sink type (unmodifiable). */
    public synchronized java.util.Map<TxType, Long> destroyedByType() {
        java.util.Map<TxType, Long> out = new java.util.EnumMap<>(TxType.class);
        flows.forEach((t, pair) -> {
            if (pair[1] > 0) {
                out.put(t, pair[1]);
            }
        });
        return java.util.Collections.unmodifiableMap(out);
    }

    private void recordFlow(TxType type, TxFlow flow, long cents) {
        flows.computeIfAbsent(type, t -> new long[2])[flow == TxFlow.CREDIT ? 0 : 1] += cents;
    }

    // ----------------------------------------------------------- operations

    /** Credits new money into existence from an explicit source type. */
    public synchronized TransactionRecord deposit(UUID targetId, long cents, TxType type,
                                                  String memo, String idempotencyKey) {
        requireCreationType(type);
        checkIdempotency(idempotencyKey);
        MoneyMath.requireValidAmount(cents);
        enforcePerTransactionCap(cents);

        Account target = requireAccount(targetId);
        long newBalance = target.applyCredit(cents, effectiveCap());
        LedgerEntry entry = append(type, TxFlow.CREDIT, target, null, cents, newBalance,
            memo, idempotencyKey, LedgerEntry.UNASSIGNED_ID);
        recordFlow(type, TxFlow.CREDIT, cents);
        noteTransaction();
        persistBoth();
        return new TransactionRecord(entry.groupId(), List.of(entry.id()), List.of(targetId));
    }

    /** Removes money from existence via an explicit sink type. */
    public synchronized TransactionRecord withdraw(UUID targetId, long cents, TxType type,
                                                   String memo, String idempotencyKey) {
        requireDestructionType(type);
        checkIdempotency(idempotencyKey);
        MoneyMath.requireValidAmount(cents);
        enforcePerTransactionCap(cents);

        Account target = requireAccount(targetId);
        long newBalance = target.applyDebit(cents);
        LedgerEntry entry = append(type, TxFlow.DEBIT, target, null, cents, newBalance,
            memo, idempotencyKey, LedgerEntry.UNASSIGNED_ID);
        recordFlow(type, TxFlow.DEBIT, cents);
        noteTransaction();
        persistBoth();
        return new TransactionRecord(entry.groupId(), List.of(entry.id()), List.of(targetId));
    }

    /**
     * Moves money between accounts. Both legs commit together or not at all:
     * every check runs before either balance is touched.
     */
    public synchronized TransactionRecord transfer(UUID fromId, UUID toId, long cents, TxType type,
                                                   String memo, String idempotencyKey) {
        if (fromId.equals(toId)) {
            throw new EconomyException(EconomyException.Reason.SELF_TRANSFER, "source equals destination");
        }
        if (!TRANSFER_TYPES.contains(type)) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT,
                type + " is not allowed for transfer");
        }
        checkIdempotency(idempotencyKey);
        MoneyMath.requireValidAmount(cents);
        enforcePerTransactionCap(cents);

        Account from = requireAccount(fromId);
        Account to = requireAccount(toId);

        // Validate everything before mutating anything.
        if (from.balanceCents() < cents) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "have " + from.balanceCents() + ", need " + cents);
        }
        long projectedToBalance = MoneyMath.checkedAdd(to.balanceCents(), cents, effectiveCap());

        long now = now();
        long fromNew = from.applyDebit(cents);
        LedgerEntry leg1 = ledger.append(new LedgerEntry(LedgerEntry.UNASSIGNED_ID, now,
            type, TxFlow.DEBIT, fromId, toId, cents, fromNew,
            LedgerEntry.UNASSIGNED_ID, memo, idempotencyKey));
        long groupId = leg1.id();

        long toNew = to.applyCredit(cents, effectiveCap());
        if (toNew != projectedToBalance) {
            throw new IllegalStateException("projected vs actual credit mismatch — aborting");
        }
        LedgerEntry leg2 = ledger.append(new LedgerEntry(LedgerEntry.UNASSIGNED_ID, now,
            type, TxFlow.CREDIT, toId, fromId, cents, toNew,
            groupId, memo, null));

        // Payment tax: recipient bears it; destroyed as an explicit TAX sink.
        long tax = paymentTaxOn(cents);
        long taxLegId = -1L;
        if (tax > 0) {
            long taxedNew = to.applyDebit(tax);
            var taxLeg = ledger.append(new LedgerEntry(LedgerEntry.UNASSIGNED_ID, now,
                TxType.TAX, TxFlow.DEBIT, toId, null, tax, taxedNew,
                groupId, "payment tax", null));
            recordFlow(TxType.TAX, TxFlow.DEBIT, tax);
            taxLegId = taxLeg.id();
        }

        noteTransaction();
        persistBoth();
        List<Long> ids = taxLegId >= 0 ? List.of(leg1.id(), leg2.id(), taxLegId)
            : List.of(leg1.id(), leg2.id());
        return new TransactionRecord(groupId, ids, List.of(fromId, toId));
    }

    // -------------------------------------------------------------- helpers

    /** Durably persists the journal FIRST (write-ahead), then accounts. */
    private void persistBoth() {
        ledger.flush();
        if (writeThroughAccounts) {
            accounts.saveAll();
        } else {
            accountsDirty = true;
        }
    }

    /** Durably persists the journal FIRST, then accounts (when due). */
    public synchronized void flush() {
        ledger.flush();
        if (writeThroughAccounts || accountsDirty) {
            accounts.saveAll();
            accountsDirty = false;
        }
    }

    private LedgerEntry append(TxType type, TxFlow flow, Account primary, Account counterparty,
                               long cents, long resultingBalance, String memo, String idemKey,
                               long groupId) {
        return ledger.append(new LedgerEntry(LedgerEntry.UNASSIGNED_ID, now(),
            type, flow, primary.id(), counterparty == null ? null : counterparty.id(),
            cents, resultingBalance, groupId, memo, idemKey));
    }

    private void checkIdempotency(String key) {
        if (key == null) {
            return;
        }
        if (ledger.findByIdempotencyKey(key).isPresent()) {
            throw new EconomyException(EconomyException.Reason.DUPLICATE_IDEMPOTENCY_KEY, key);
        }
    }

    private void enforcePerTransactionCap(long cents) {
        if (cents > settings().maxSingleTxCents()) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE,
                "exceeds configured per-transaction cap");
        }
    }

    private long effectiveCap() {
        return Math.min(settings().maxBalanceCents(), MoneyMath.ABS_MAX_BALANCE);
    }

    private Account requireAccount(UUID id) {
        return accounts.find(id)
            .orElseThrow(() -> new EconomyException(EconomyException.Reason.UNKNOWN_ACCOUNT, id.toString()));
    }

    private void requireCreationType(TxType type) {
        if (!CREATION_TYPES.contains(type)) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, type + " is not a creation type");
        }
    }

    private void requireDestructionType(TxType type) {
        if (!DESTRUCTION_TYPES.contains(type)) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, type + " is not a destruction type");
        }
    }

    private long now() {
        return clock.millis();
    }
}



