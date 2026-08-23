package com.mercatus.core.shop;

import java.util.Map;

/** Storage boundary for the shop registry. */
public interface ShopRepository {

    /** Rehydrates shops into the given map (id → shop). Called once at start. */
    void load(Map<Long, Shop> into);

    /** Persists all shops atomically. */
    void saveAll(Map<Long, Shop> shops);
}
