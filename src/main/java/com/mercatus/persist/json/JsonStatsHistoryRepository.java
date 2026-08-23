package com.mercatus.persist.json;

import com.mercatus.core.stats.StatsSnapshot;
import com.mercatus.core.stats.StatsHistoryRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Snapshot history as a JSON array file ({@code stats_history.json}).
 * The ring is bounded in memory; the file is rewritten atomically only on
 * periodic flush / server stop, never on the sampling path.
 */
public class JsonStatsHistoryRepository implements StatsHistoryRepository {

    private final Path file;

    public JsonStatsHistoryRepository(Path file) {
        this.file = file;
    }

    @Override
    public List<StatsSnapshot> load() {
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        String json;
        try {
            json = Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        if (json.isBlank()) {
            return new ArrayList<>();
        }
        StatsSnapshot.Stored[] raw = JsonStore.GSON.fromJson(json, StatsSnapshot.Stored[].class);
        List<StatsSnapshot> out = new ArrayList<>();
        if (raw != null) {
            for (StatsSnapshot.Stored s : raw) {
                out.add(new StatsSnapshot(s.seq, s.epochMs, s.supply, s.created,
                    s.destroyed, s.txLastHour, s.marketUnitsLastHour));
            }
        }
        return out;
    }

    @Override
    public void saveAll(List<StatsSnapshot> snapshots) {
        List<StatsSnapshot.Stored> out = new ArrayList<>(snapshots.size());
        for (StatsSnapshot s : snapshots) {
            StatsSnapshot.Stored st = new StatsSnapshot.Stored();
            st.seq = s.seq();
            st.epochMs = s.epochMs();
            st.supply = s.supplyCents();
            st.created = s.createdTotalCents();
            st.destroyed = s.destroyedTotalCents();
            st.txLastHour = s.transactionsLastHour();
            st.marketUnitsLastHour = s.marketUnitsLastHour();
            out.add(st);
        }
        JsonStore.writeAtomic(file, JsonStore.GSON.toJson(out));
    }
}
