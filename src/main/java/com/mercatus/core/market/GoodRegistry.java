package com.mercatus.core.market;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Extensible registry of tradable goods. The id is the Minecraft item id
 * string (e.g. "minecraft:iron_ingot") so the MC layer can resolve items
 * while core stays framework-free. No giant switch statements — goods are
 * data, registered from defaults + configuration.
 */
public final class GoodRegistry {

    /** An immutable good definition. */
    public record Good(String id, String displayName, long basePriceCents) {
        public Good {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("good id required");
            }
            if (basePriceCents <= 0) {
                throw new IllegalArgumentException("base price must be positive: " + id);
            }
        }
    }

    private final Map<String, Good> goods = new LinkedHashMap<>();

    /** Registers a good; a duplicate id replaces nothing and throws. */
    public synchronized void register(Good good) {
        Good existing = goods.get(good.id());
        if (existing != null) {
            throw new IllegalStateException("duplicate good id: " + good.id());
        }
        goods.put(good.id(), good);
    }

    /**
     * Merges an override: replaces base price if the good exists, registers
     * it otherwise. Used by config-provided definitions.
     */
    public synchronized void upsert(Good good) {
        goods.put(good.id(), good);
    }

    public synchronized Optional<Good> find(String id) {
        return Optional.ofNullable(goods.get(id));
    }

    public synchronized boolean contains(String id) {
        return goods.containsKey(id);
    }

    public synchronized Collection<Good> all() {
        return Collections.unmodifiableCollection(goods.values());
    }

    public synchronized int size() {
        return goods.size();
    }
}
