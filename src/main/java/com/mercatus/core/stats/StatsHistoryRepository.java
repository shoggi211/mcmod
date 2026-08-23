package com.mercatus.core.stats;

import java.util.List;

/** Storage boundary for persisted snapshot history. */
public interface StatsHistoryRepository {

    /** Loads previously saved snapshots (may be empty). */
    List<StatsSnapshot> load();

    /** Persists the full snapshot list atomically. */
    void saveAll(List<StatsSnapshot> snapshots);
}
