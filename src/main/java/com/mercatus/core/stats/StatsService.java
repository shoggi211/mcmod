package com.mercatus.core.stats;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Bounded in-memory ring of economy snapshots with derived-rate queries.
 * Persistence is handled by a repository on flush (server stop / periodic),
 * so the hot sampling path never touches disk.
 */
public final class StatsService {

    private final int capacity;
    private final ArrayDeque<StatsSnapshot> ring;
    private long lastSeq = 0;

    public StatsService(int capacity, List<StatsSnapshot> restored) {
        if (capacity < 2) {
            throw new IllegalArgumentException("capacity >= 2 required");
        }
        this.capacity = capacity;
        this.ring = new ArrayDeque<>(capacity);
        if (restored != null && !restored.isEmpty()) {
            List<StatsSnapshot> sorted = new ArrayList<>(restored);
            sorted.sort(java.util.Comparator.comparingLong(StatsSnapshot::seq));
            int from = Math.max(0, sorted.size() - capacity);
            for (StatsSnapshot s : sorted.subList(from, sorted.size())) {
                ring.addLast(s);
                lastSeq = Math.max(lastSeq, s.seq());
            }
        }
    }

    /** Adds one sample; drops the oldest when at capacity. */
    public synchronized void sample(StatsSnapshot snapshot) {
        if (ring.size() >= capacity) {
            ring.pollFirst();
        }
        ring.addLast(snapshot);
        lastSeq = Math.max(lastSeq, snapshot.seq());
    }

    public synchronized List<StatsSnapshot> snapshots() {
        return new ArrayList<>(ring);
    }

    public synchronized int size() {
        return ring.size();
    }

    /**
     * Creation/destruction rate over the given window in minutes, computed
     * from the oldest snapshot inside the window vs the newest. Returns null
     * when fewer than two samples exist inside the window (or the window is
     * negative).
     */
    public synchronized StatsSnapshot.Rate rateOver(long windowMinutes) {
        if (windowMinutes < 0 || ring.size() < 2) {
            return null;
        }
        List<StatsSnapshot> all = new ArrayList<>(ring);
        StatsSnapshot newest = all.get(all.size() - 1);
        long cutoff = newest.epochMs() - windowMinutes * 60_000L;
        StatsSnapshot oldest = newest;
        for (StatsSnapshot s : all) {
            if (s.epochMs() >= cutoff) {
                oldest = s;
                break;
            }
        }
        if (oldest == newest || newest.epochMs() <= oldest.epochMs()) {
            return null;
        }
        double minutes = (newest.epochMs() - oldest.epochMs()) / 60_000.0;
        long dCreated = newest.createdTotalCents() - oldest.createdTotalCents();
        long dDestroyed = newest.destroyedTotalCents() - oldest.destroyedTotalCents();
        return new StatsSnapshot.Rate(
            Math.round(dCreated / minutes),
            Math.round(dDestroyed / minutes),
            minutes);
    }
}
