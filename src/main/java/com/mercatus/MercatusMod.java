package com.mercatus;

import com.mercatus.config.MercatusConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

/**
 * Entrypoint. Registers the SERVER config; everything else is wired through
 * {@link com.mercatus.event.GameEvents} on the game bus.
 * (Verified against NeoForge 21.11.45: FMLJavaModLoadingContext no longer
 * exists — ModContainer is constructor-injected.)
 */
@Mod(MercatusMod.MOD_ID)
public final class MercatusMod {

    public static final String MOD_ID = "mercatus";

    public MercatusMod(ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, MercatusConfig.SPEC);
    }
}
