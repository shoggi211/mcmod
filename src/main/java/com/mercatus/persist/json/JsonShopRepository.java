package com.mercatus.persist.json;

import com.mercatus.core.shop.Shop;
import com.mercatus.core.shop.ShopRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * JSON-backed shop registry ({@code shops.json}), atomic whole-file writes.
 */
public class JsonShopRepository implements ShopRepository {

    private final Path file;

    public JsonShopRepository(Path file) {
        this.file = file;
    }

    @Override
    public void load(Map<Long, Shop> into) {
        into.clear();
        if (!Files.exists(file)) {
            return;
        }
        String json;
        try {
            json = Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        if (json.isBlank()) {
            return;
        }
        Map<String, Shop.Stored> raw = JsonStore.GSON.fromJson(json,
            new com.google.gson.reflect.TypeToken<Map<String, Shop.Stored>>() { }.getType());
        if (raw == null) {
            return;
        }
        for (Map.Entry<String, Shop.Stored> en : raw.entrySet()) {
            Shop.Stored s = en.getValue();
            Shop shop = new Shop(s.id, UUID.fromString(s.owner), s.dimension,
                s.x, s.y, s.z, Shop.TradeMode.valueOf(s.mode), s.item,
                s.unitPriceCents, s.createdAtEpochMs);
            into.put(shop.id(), shop);
        }
    }

    @Override
    public void saveAll(Map<Long, Shop> shops) {
        Map<String, Shop.Stored> out = new LinkedHashMap<>();
        for (Shop shop : shops.values()) {
            Shop.Stored s = new Shop.Stored();
            s.id = shop.id();
            s.owner = shop.ownerId().toString();
            s.dimension = shop.dimensionKey();
            s.x = shop.x();
            s.y = shop.y();
            s.z = shop.z();
            s.mode = shop.mode().name();
            s.item = shop.itemId();
            s.unitPriceCents = shop.unitPriceCents();
            s.createdAtEpochMs = shop.createdAtEpochMs();
            out.put(Long.toString(shop.id()), s);
        }
        JsonStore.writeAtomic(file, JsonStore.GSON.toJson(out));
    }
}
