package com.mercatus.core.orders;

import java.util.Map;

/** Storage boundary for the order book. */
public interface OrderRepository {

    /** Rehydrates orders into the given map (id → order). Called once at start. */
    void load(Map<Long, Order> into);

    /** Persists all orders atomically. */
    void saveAll(Map<Long, Order> orders);
}
