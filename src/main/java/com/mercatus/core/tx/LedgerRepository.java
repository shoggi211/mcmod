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

    /** Most recent {@code maxEntries} entries, oldest first. */
    default java.util.List<LedgerEntry> tail(int maxEntries) {
        java.util.List<LedgerEntry> all = stream()
            .sorted(java.util.Comparator.comparingLong(LedgerEntry::id)).toList();
        int from = Math.max(0, all.size() - maxEntries);
        return all.subList(from, all.size());
    }
}
