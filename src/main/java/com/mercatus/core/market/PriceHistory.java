package com.mercatus.core.market;

import java.util.Optional;

/**
 * Fixed-capacity ring buffer of tick-sampled prices.
 *
 * Samples are keyed by a monotonically increasing <b>tick sequence number</b>
 * (not wall-clock time) so trend computation is fully deterministic and
 * immune to fixed/frozen clocks. In-memory only by design: history is
 * diagnostic data, not authoritative state, and rebuilds while the server runs.
 */
public final class PriceHistory {

    public record Sample(long seq, long midCents) {
    }

    private final long[] seqs;
    private final long[] mids;
    private int head;      // next write position
    private int size;

    public PriceHistory(int capacity) {
        if (capacity < 2) {
            throw new IllegalArgumentException("capacity >= 2 required");
        }
        this.seqs = new long[capacity];
        this.mids = new long[capacity];
    }

    /** Adds one sample; {@code seq} must be non-decreasing across calls. */
    public synchronized void add(long seq, long midCents) {
        seqs[head] = seq;
        mids[head] = midCents;
        head = (head + 1) % seqs.length;
        if (size < seqs.length) {
            size++;
        }
    }

    public synchronized Optional<Sample> latest() {
        if (size == 0) {
            return Optional.empty();
        }
        int idx = (head - 1 + seqs.length) % seqs.length;
        return Optional.of(new Sample(seqs[idx], mids[idx]));
    }

    /** Oldest sample with {@code seq >= nowSeq - windowTicks}, if any. */
    public synchronized Optional<Sample> oldestWithin(long windowTicks, long nowSeq) {
        long cutoff = nowSeq - windowTicks;
        Optional<Sample> found = Optional.empty();
        for (int i = 0; i < size; i++) {
            int idx = (head - 1 - i + seqs.length) % seqs.length; // newest → oldest
            if (seqs[idx] < cutoff) {
                break;
            }
            found = Optional.of(new Sample(seqs[idx], mids[idx]));
        }
        return found;
    }

    /**
     * Relative change of the latest price vs the oldest sample inside the
     * window: (latest − oldest) / oldest. Empty until two distinct samples
     * exist inside the window.
     */
    public synchronized Optional<Double> changePct(long windowTicks, long nowSeq) {
        Optional<Sample> old = oldestWithin(windowTicks, nowSeq);
        Optional<Sample> newS = latest();
        if (old.isEmpty() || newS.isEmpty()) {
            return Optional.empty();
        }
        Sample o = old.get(), n = newS.get();
        if (o.midCents() <= 0 || o.seq() == n.seq()) {
            return Optional.empty();
        }
        return Optional.of((n.midCents() - o.midCents()) / (double) o.midCents());
    }

    public synchronized int size() {
        return size;
    }
}
