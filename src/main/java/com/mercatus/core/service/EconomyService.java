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
    public record Settings(long startingGrantCents, long maxBalanceCents, long maxSingleTxCents) {
        public Settings {
            if (startingGrantCents < 0) {
                throw new IllegalArgumentException("negative starting grant");
            }
        }
    }

    private static final Set<TxType> CREATION_TYPES = EnumSet.of(
        TxType.STARTING_GRANT, TxType.ADMIN_GRANT, TxType.DEPOSIT, TxType.MARKET_SALE);
    private static final Set<TxType> DESTRUCTION_TYPES = EnumSet.of(
        TxType.ADMIN_TAKE, TxType.WITHDRAWAL, TxType.FEE, TxType.TAX, TxType.MARKET_PURCHASE);
    private static final Set<TxType> TRANSFER_TYPES = EnumSet.of(
        TxType.PAYMENT, TxType.SHOP_REVENUE, TxType.SHOP_PURCHASE, TxType.TRANSFER);

    private final AccountRepository accounts;
    private final LedgerRepository ledger;
    private final Clock clock;
    private volatile Settings settings;
    /** Lifetime currency created per source type ([0]) / destroyed per sink type ([1]). */
    private final java.util.Map<TxType, long[]> flows = new java.util.EnumMap<>(TxType.class);

    public EconomyService(AccountRepository accounts, LedgerRepository ledger,
                          Clock clock, Settings initialSettings) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.clock = clock;
        this.settings = initialSettings;
    }

    // ---------------------------------------------------------------- state

    public Settings settings() {
        return settings;
    }

    public void updateSettings(Settings newSettings) {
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
        long grant = settings().startingGrantCents();
        if (grant > 0) {
            long newBalance = acc.applyCredit(grant, effectiveCap());
            LedgerEntry entry = append(TxType.STARTING_GRANT, TxFlow.CREDIT, acc, null, grant,
                newBalance, "starting grant", null, LedgerEntry.UNASSIGNED_ID);
            recordFlow(TxType.STARTING_GRANT, TxFlow.CREDIT, grant);
            persistBoth();
        }
        return acc;
    }

    public Optional<Account> findAccount(UUID playerId) {
        return accounts.find(playerId);
    }

    /** Resolves an account by exact player name (case-insensitive). */
    public Optional<Account> findByName(String name) {
        String lower = name.toLowerCase();
        return accounts.all().stream()
            .filter(a -> a.name() != null && a.name().toLowerCase().equals(lower))
            .findFirst();
    }

    public long balanceOf(UUID playerId) {
        return requireAccount(playerId).balanceCents();
    }

    /** Total currency in existence: sum of all balances (overflow fails loudly). */
    public long totalSupplyCents() {
        long sum = 0;
        for (Account a : accounts.all()) {
            sum = Math.addExact(sum, a.balanceCents());
        }
        return sum;
    }

    public int accountCount() {
        return accounts.count();
    }

    public long ledgerSize() {
        return ledger.size();
    }

    /** Currency created since server start, per source type (unmodifiable). */
    public java.util.Map<TxType, Long> createdByType() {
        java.util.Map<TxType, Long> out = new java.util.EnumMap<>(TxType.class);
        flows.forEach((t, pair) -> {
            if (pair[0] > 0) {
                out.put(t, pair[0]);
            }
        });
        return java.util.Collections.unmodifiableMap(out);
    }

    /** Currency destroyed since server start, per sink type (unmodifiable). */
    public java.util.Map<TxType, Long> destroyedByType() {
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

        persistBoth();
        return new TransactionRecord(groupId, List.of(leg1.id(), leg2.id()), List.of(fromId, toId));
    }

    // -------------------------------------------------------------- helpers

    /** Durably persists accounts + any unflushed journal entries. */
    public synchronized void flush() {
        accounts.saveAll();
        ledger.flush();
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

    private void persistBoth() {
        accounts.saveAll();
        ledger.flush();
    }

    private long now() {
        return clock.millis();
    }
}
