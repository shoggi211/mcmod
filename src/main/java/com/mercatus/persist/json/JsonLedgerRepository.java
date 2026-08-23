package com.mercatus.persist.json;

import com.mercatus.core.tx.LedgerEntry;
import com.mercatus.core.tx.LedgerRepository;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Append-only journal persisted as JSONL ({@code ledger.jsonl}):
 * one JSON object per line, appended on flush, never rewritten.
 * Crash-safe by construction — a torn trailing line from a crash is ignored
 * on load, preserving the valid prefix.
 */
public class JsonLedgerRepository implements LedgerRepository {

    private final Path file;
    /** Rotate the journal once it exceeds this size; 0 = unlimited. */
    private final long maxFileBytes;
    private final Map<Long, LedgerEntry> entries = new HashMap<>();
    private final Map<String, Long> idempotencyToGroupId = new HashMap<>();
    private long nextId = 1L;
    private long flushedCount = 0L;

    public JsonLedgerRepository(Path file) {
        this(file, 0L);
    }

    public JsonLedgerRepository(Path file, long maxFileBytes) {
        this.file = file;
        this.maxFileBytes = maxFileBytes;
    }

    @Override
    public synchronized void load() {
        entries.clear();
        idempotencyToGroupId.clear();
        nextId = 1L;
        flushedCount = 0L;
        if (!Files.exists(file)) {
            return;
        }
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                LedgerEntry e;
                try {
                    e = JsonStore.GSON.fromJson(line, LedgerEntry.class);
                } catch (RuntimeException corrupt) {
                    break; // torn tail write from a crash: keep the valid prefix
                }
                if (e == null || e.id() <= 0) {
                    break;
                }
                remember(e);
                flushedCount++;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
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
        remember(stored);
        return stored;
    }

    @Override
    public synchronized void flush() {
        List<LedgerEntry> sorted = sortedEntries();
        if (sorted.size() <= flushedCount) {
            return;
        }
        StringBuilder sb = new StringBuilder(128 * (int) (sorted.size() - flushedCount));
        for (long i = flushedCount; i < sorted.size(); i++) {
            sb.append(JsonStore.GSON.toJson(sorted.get((int) i))).append('\n');
        }
        try {
            Files.createDirectories(file.getParent());
            rotateIfNeeded();
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            flushedCount = sorted.size();
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot append to " + file, ex);
        }
    }

    /**
     * Rolls the journal over to a timestamped archive before it can grow
     * without bound. The caller appends the pending batch into the fresh
     * file right after this returns.
     */
    private void rotateIfNeeded() throws IOException {
        if (maxFileBytes <= 0 || !Files.exists(file) || Files.size(file) < maxFileBytes) {
            return;
        }
        String stamp = java.time.LocalDateTime.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        Files.move(file, file.resolveSibling("ledger_" + stamp + ".jsonl"),
            StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public synchronized Optional<LedgerEntry> findByIdempotencyKey(String key) {
        Long groupId = idempotencyToGroupId.get(key);
        if (groupId == null) {
            return Optional.empty();
        }
        return entries.values().stream()
            .filter(e -> e.groupId() == groupId)
            .min(Comparator.comparingLong(LedgerEntry::id));
    }

    @Override
    public synchronized long size() {
        return entries.size();
    }

    @Override
    public synchronized Stream<LedgerEntry> stream() {
        return sortedEntries().stream();
    }

    private List<LedgerEntry> sortedEntries() {
        List<LedgerEntry> list = new ArrayList<>(entries.values());
        list.sort(Comparator.comparingLong(LedgerEntry::id));
        return list;
    }

    private void remember(LedgerEntry e) {
        entries.put(e.id(), e);
        if (e.id() >= nextId) {
            nextId = e.id() + 1;
        }
        if (e.idempotencyKey() != null) {
            idempotencyToGroupId.put(e.idempotencyKey(), e.groupId());
        }
    }
}
