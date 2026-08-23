package com.mercatus.core.region;

import java.util.List;
import java.util.UUID;

/**
 * A named circular market zone in one dimension. Positions are horizontal
 * (x/z); height is ignored. Regions are world data (persisted via
 * {@link RegionRepository}), managed with admin commands.
 *
 * @param id            stable region key used in market state ids ("global" is reserved)
 * @param dimensionKey  e.g. "minecraft:overworld"
 * @param x             center x
 * @param z             center z
 * @param radius        containment radius in blocks (> 0)
 */
public record RegionDef(UUID id, String regionKey, String dimensionKey,
                        long x, long z, double radius) {

    /** Reserved key for the default worldwide market. */
    public static final String GLOBAL = "global";

    public RegionDef {
        if (regionKey == null || regionKey.isBlank() || "global".equalsIgnoreCase(regionKey)) {
            throw new IllegalArgumentException("regionKey required, 'global' is reserved");
        }
        if (radius <= 0) {
            throw new IllegalArgumentException("radius must be positive");
        }
    }

    public boolean contains(String dim, long px, long pz) {
        return dimensionKey.equals(dim)
            && (px - x) * (px - x) + (pz - z) * (pz - z) <= radius * radius;
    }

    public double distanceSquared(long px, long pz) {
        double dx = px - x, dz = pz - z;
        return dx * dx + dz * dz;
    }

    /** Persistence DTO. */
    public static final class Stored {
        public String id;
        public String regionKey;
        public String dimension;
        public long x, z;
        public double radius;
    }

    /** Pure resolution: nearest containing region by center distance, else global. */
    public static String resolve(List<RegionDef> regions, String dim, long px, long pz) {
        RegionDef best = null;
        double bestD = Double.MAX_VALUE;
        for (RegionDef r : regions) {
            if (!r.contains(dim, px, pz)) {
                continue;
            }
            double d = r.distanceSquared(px, pz);
            if (d < bestD) {
                bestD = d;
                best = r;
            }
        }
        return best == null ? GLOBAL : best.regionKey();
    }
}
