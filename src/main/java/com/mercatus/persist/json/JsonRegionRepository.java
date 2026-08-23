package com.mercatus.persist.json;

import com.mercatus.core.region.RegionDef;
import com.mercatus.core.region.RegionRepository;
import com.mercatus.persist.json.JsonStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** JSON-backed region definitions ({@code regions.json}). */
public class JsonRegionRepository implements RegionRepository {

    private final Path file;

    public JsonRegionRepository(Path file) {
        this.file = file;
    }

    @Override
    public List<RegionDef> load() {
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
        RegionDef.Stored[] raw = JsonStore.GSON.fromJson(json, RegionDef.Stored[].class);
        List<RegionDef> out = new ArrayList<>();
        if (raw != null) {
            for (RegionDef.Stored s : raw) {
                out.add(new RegionDef(UUID.fromString(s.id), s.regionKey, s.dimension,
                    s.x, s.z, s.radius));
            }
        }
        return out;
    }

    @Override
    public void saveAll(List<RegionDef> regions) {
        List<RegionDef.Stored> out = new ArrayList<>(regions.size());
        for (RegionDef r : regions) {
            RegionDef.Stored s = new RegionDef.Stored();
            s.id = r.id().toString();
            s.regionKey = r.regionKey();
            s.dimension = r.dimensionKey();
            s.x = r.x();
            s.z = r.z();
            s.radius = r.radius();
            out.add(s);
        }
        JsonStore.writeAtomic(file, JsonStore.GSON.toJson(out));
    }
}
