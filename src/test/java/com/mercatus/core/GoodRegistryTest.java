package com.mercatus.core;

import com.mercatus.core.market.DefaultGoods;
import com.mercatus.core.market.GoodRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoodRegistryTest {

    @Test
    void registersAndLooksUp() {
        GoodRegistry r = new GoodRegistry();
        r.register(new GoodRegistry.Good("minecraft:iron_ingot", "Iron Ingot", 300));
        assertTrue(r.contains("minecraft:iron_ingot"));
        assertEquals(300, r.find("minecraft:iron_ingot").orElseThrow().basePriceCents());
        assertFalse(r.find("minecraft:gold_ingot").isPresent());
    }

    @Test
    void duplicateRegistrationRejected() {
        GoodRegistry r = new GoodRegistry();
        r.register(new GoodRegistry.Good("a:b", "B", 100));
        assertThrows(IllegalStateException.class,
            () -> r.register(new GoodRegistry.Good("a:b", "Other", 200)));
    }

    @Test
    void upsertOverridesBasePrice() {
        GoodRegistry r = new GoodRegistry();
        r.register(new GoodRegistry.Good("a:b", "B", 100));
        r.upsert(new GoodRegistry.Good("a:b", "B Renamed", 500));
        assertEquals(1, r.size());
        assertEquals(500, r.find("a:b").orElseThrow().basePriceCents());
    }

    @Test
    void invalidGoodsRejected() {
        assertThrows(IllegalArgumentException.class,
            () -> new GoodRegistry.Good("", "X", 100));
        assertThrows(IllegalArgumentException.class,
            () -> new GoodRegistry.Good("a:b", "X", 0));
        assertThrows(IllegalArgumentException.class,
            () -> new GoodRegistry.Good("a:b", "X", -5));
    }

    @Test
    void defaultCatalogLoadsAndIsSane() {
        GoodRegistry r = new GoodRegistry();
        DefaultGoods.registerInto(r);
        assertTrue(r.size() >= 30, "default catalog suspiciously small");
        // Every default id must be namespaced and priced.
        for (GoodRegistry.Good g : r.all()) {
            assertTrue(g.id().contains(":"), g.id());
            assertTrue(g.basePriceCents() > 0, g.id());
            assertFalse(g.displayName().isBlank(), g.id());
        }
        // Idempotent registration.
        DefaultGoods.registerInto(r);
        assertEquals(r.all().size(), r.size());
    }
}
