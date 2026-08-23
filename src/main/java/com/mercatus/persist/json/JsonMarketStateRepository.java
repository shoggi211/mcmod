package com.mercatus.persist.json;

import com.google.gson.reflect.TypeToken;
import com.mercatus.core.market.MarketState;
import com.mercatus.core.market.MarketStateRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * JSON-backed market store ({@code markets.json}): map of good id → snapshot.
 * Atomic whole-file writes on flush, same crash-safety as accounts.
 */
public class JsonMarketStateRepository implements MarketStateRepository {

    private static final Type TYPE =
        new TypeToken<Map<String, MarketState.Snapshot>>() { }.getType();

    private final Path file;

    public JsonMarketStateRepository(Path file) {
        this.file = file;
    }

    @Override
    public void load(Map<String, MarketState> into) {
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
        Map<String, MarketState.Snapshot> raw = JsonStore.GSON.fromJson(json, TYPE);
        if (raw == null) {
            return;
        }
        for (Map.Entry<String, MarketState.Snapshot> en : raw.entrySet()) {
            MarketState st = new MarketState(en.getKey(), 0L);
            st.restore(en.getValue());
            into.put(en.getKey(), st);
        }
    }

    @Override
    public void saveAll(Map<String, MarketState> states) {
        JsonStore.writeAtomic(file,
            JsonStore.GSON.toJson(MarketState.snapshotAll(states)));
    }
}
