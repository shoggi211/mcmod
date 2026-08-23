package com.mercatus.persist.memory;

import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.LedgerRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * In-memory journal implementing the id-assignment contract:
 * unassigned ids become nextId++, unassigned groupIds adopt the entry id.
 */
public class InMemoryLedgerRepository implements LedgerRepository {

    protected final List<LedgerEntry> entries = new ArrayList<>();
    protected final Map<String, Long> idempotencyToGroupId = new HashMap<>();
    protected long nextId = 1L;

    @Override
    public void load() {
        // nothing to load
    }

    @Override
    public synchronized LedgerEntry append(LedgerEntry e) {
        long id = e.id() == UNASSIGNED_ID ? nextId++ : e.id();
        if (id >= nextId) {
            nextId = id + 1;
        }
        long groupId = e.groupId() == UNASSIGNED_ID ? id : e.groupId();
        LedgerEntry stored = new LedgerEntry(id, e.timestampEpochMs(), e.type(), e.flow(),
            e.primary(), e.counterparty(), e.amountCents(), e.resultingBalanceCents(),
            groupId, e.memo(), e.idempotencyKey());
        entries.add(stored);
        if (stored.idempotencyKey() != null) {
            idempotencyToGroupId.put(stored.idempotencyKey(), groupId);
        }
        return stored;
    }

    @Override
    public void flush() {
        // nothing to flush
    }

    @Override
    public Optional<LedgerEntry> findByIdempotencyKey(String key) {
        Long groupId = idempotencyToGroupId.get(key);
        if (groupId == null) {
            return Optional.empty();
        }
        return entries.stream().filter(e -> e.groupId() == groupId).findFirst();
    }

    @Override
    public long size() {
        return entries.size();
    }

    @Override
    public Stream<LedgerEntry> stream() {
        return entries.stream();
    }
}
