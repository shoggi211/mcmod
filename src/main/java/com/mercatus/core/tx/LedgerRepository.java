package com.mercatus.core.tx;

import java.util.Optional;
import java.util.stream.Stream;

/**
 * Append-only journal storage.
 *
 * <p>Id assignment contract for {@link #append}:</p>
 * <ul>
 *   <li>{@code id == UNASSIGNED_ID} → repository assigns the next strictly
 *       increasing id.</li>
 *   <li>{@code groupId == UNASSIGNED_ID} → set equal to the assigned id.</li>
 *   <li>Caller-supplied non-sentinel values are stored as-is (used to group
 *       multi-leg transactions under one id).</li>
 * </ul>
 */
public interface LedgerRepository {

    /** Sentinel handled by implementations; see interface javadoc. */
    long UNASSIGNED_ID = LedgerEntry.UNASSIGNED_ID;

    void load();

    /** Appends an entry per the id contract above. Returns the stored entry. */
    LedgerEntry append(LedgerEntry entry);

    /** Persists any buffered entries durably. */
    void flush();

    Optional<LedgerEntry> findByIdempotencyKey(String key);

    long size();

    Stream<LedgerEntry> stream();
}
