package com.panoramod;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(Panoramod.MODID)
public class Panoramod {
    public static final String MODID = "panoramod";

    public Panoramod(IEventBus modEventBus, net.neoforged.fml.ModContainer modContainer) {
        if (net.neoforged.fml.loading.FMLEnvironment.dist == Dist.CLIENT) {
            modEventBus.addListener(KeyBindings::register);
            NeoForge.EVENT_BUS.register(Events.class);
        }
    }
}
