package com.mercatus.core.region;

import java.util.List;

/** Storage boundary for region definitions. */
public interface RegionRepository {

    List<RegionDef> load();

    void saveAll(List<RegionDef> regions);
}
