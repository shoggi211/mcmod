package com.mercatus.core.tx;

import java.util.UUID;

/**
 * Immutable journal record. Exactly one entry per account-side effect.
 * A transfer produces two entries (DEBIT on payer, CREDIT on payee) sharing
 * the same {@code groupId}, so atomicity is auditable after the fact.
 *
 * @param id              monotonically increasing, assigned by the repository
 * @param timestampEpochMs wall-clock time of commit
 * @param type            classification (source/sink semantics)
 * @param flow            direction relative to the primary account
 * @param primary         affected account
 * @param counterparty    other account in a transfer, otherwise null
 * @param amountCents     always positive; direction lives in {@code flow}
 * @param resultingBalanceCents balance of primary immediately after this entry
 * @param groupId         groups multi-leg transactions, equals id for single-leg
 * @param memo            human-readable note, never null
 * @param idempotencyKey  optional caller-supplied key; at most one entry may
 *                        carry a given key (retry protection), otherwise null
 */
public record LedgerEntry(
    long id,
    long timestampEpochMs,
    TxType type,
    TxFlow flow,
    UUID primary,
    UUID counterparty,
    long amountCents,
    long resultingBalanceCents,
    long groupId,
    String memo,
    String idempotencyKey
) {
    /** Sentinel id used before the repository assigns the real one. */
    public static final long UNASSIGNED_ID = -1L;

    public LedgerEntry {
        if (memo == null) {
            memo = "";
        }
    }
}
