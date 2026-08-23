package com.mercatus.core.account;

import com.mercatus.core.money.MoneyMath;
import com.mercatus.core.service.EconomyException;

import java.util.UUID;

/**
 * A single player wallet. Mutable only through {@link #applyCredit} /
 * {@link #applyDebit}, which validate every change. Higher layers
 * ({@code EconomyService}) are the intended callers and are responsible for
 * ledger bookkeeping; these methods only enforce per-account invariants:
 *
 * <ul>
 *   <li>balance is never negative</li>
 *   <li>balance never exceeds its configured cap</li>
 *   <li>version increments on every mutation (future optimistic locking)</li>
 * </ul>
 */
public class Account {

    private UUID id;
    private String name;
    private long balanceCents;
    private long createdAtEpochMs;
    private long updatedAtEpochMs;
    private long version;

    /** No-arg constructor for JSON deserialization only. */
    public Account() {
    }

    public Account(UUID id, String name, long startingBalanceCents, long now) {
        this.id = id;
        this.name = name;
        this.balanceCents = 0L;
        this.createdAtEpochMs = now;
        this.updatedAtEpochMs = now;
        if (startingBalanceCents > 0) {
            applyCredit(startingBalanceCents, MoneyMath.ABS_MAX_BALANCE);
        }
    }

    /**
     * Adds funds, enforcing the cap. Returns the new balance.
     */
    public long applyCredit(long cents, long cap) {
        MoneyMath.requireNonNegative(cents);
        this.balanceCents = MoneyMath.checkedAdd(this.balanceCents, cents, cap);
        touch();
        return this.balanceCents;
    }

    /**
     * Removes funds, rejecting overdrafts. Returns the new balance.
     */
    public long applyDebit(long cents) {
        MoneyMath.requireValidAmount(cents);
        this.balanceCents = MoneyMath.checkedSub(this.balanceCents, cents);
        touch();
        return this.balanceCents;
    }

    private void touch() {
        this.version++;
    }

    /**
     * Privileged rehydration path for the persistence layer only. Applies no
     * validation because persisted state was already validated when written.
     */
    public void restore(UUID id, String name, long balanceCents,
                        long createdAtEpochMs, long updatedAtEpochMs, long version) {
        if (balanceCents < 0) {
            throw new IllegalArgumentException("persisted negative balance for " + id);
        }
        this.id = id;
        this.name = name;
        this.balanceCents = balanceCents;
        this.createdAtEpochMs = createdAtEpochMs;
        this.updatedAtEpochMs = updatedAtEpochMs;
        this.version = version;
    }

    public void markUpdated(long now, int versionBump) {
        this.updatedAtEpochMs = now;
        this.version += versionBump;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public void rename(String newName) {
        if (newName != null && !newName.equals(this.name)) {
            this.name = newName;
            touch();
        }
    }

    public long balanceCents() {
        return balanceCents;
    }

    public long createdAtEpochMs() {
        return createdAtEpochMs;
    }

    public long updatedAtEpochMs() {
        return updatedAtEpochMs;
    }

    public long version() {
        return version;
    }
}
