package com.mercatus.persist.json;

import com.mercatus.core.orders.Order;
import com.mercatus.core.orders.OrderRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** JSON-backed order book ({@code orders.json}), atomic whole-file writes. */
public class JsonOrderRepository implements OrderRepository {

    private final Path file;

    public JsonOrderRepository(Path file) {
        this.file = file;
    }

    @Override
    public void load(Map<Long, Order> into) {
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
        Map<String, Order.Stored> raw = com.mercatus.persist.json.JsonStore.GSON.fromJson(
            json, new com.google.gson.reflect.TypeToken<Map<String, Order.Stored>>() { }.getType());
        if (raw == null) {
            return;
        }
        for (Map.Entry<String, Order.Stored> en : raw.entrySet()) {
            Order.Stored s = en.getValue();
            Order o = new Order(s.id, Order.Type.valueOf(s.type),
                UUID.fromString(s.owner), s.item, s.unitPriceCents,
                s.qtyTotal, s.qtyFilled, s.createdAtEpochMs);
            into.put(o.id(), o);
        }
    }

    @Override
    public void saveAll(Map<Long, Order> orders) {
        Map<String, Order.Stored> out = new LinkedHashMap<>();
        for (Order o : orders.values()) {
            Order.Stored s = new Order.Stored();
            s.id = o.id();
            s.type = o.type().name();
            s.owner = o.ownerId().toString();
            s.item = o.itemId();
            s.unitPriceCents = o.unitPriceCents();
            s.qtyTotal = o.qtyTotal();
            s.qtyFilled = o.qtyFilled();
            s.createdAtEpochMs = o.createdAtEpochMs();
            out.put(Long.toString(o.id()), s);
        }
        JsonStore.writeAtomic(file, JsonStore.GSON.toJson(out));
    }
}
