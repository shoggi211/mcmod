package com.mercatus.core.market;

import java.util.Map;

/**
 * Storage boundary for market state. The service owns the authoritative
 * map; the repository loads it once at startup and persists it on flush.
 */
public interface MarketStateRepository {

    /** Rehydrates states into the given map. Called once at startup. */
    void load(Map<String, MarketState> into);

    /** Persists all state atomically. */
    void saveAll(Map<String, MarketState> states);
}
