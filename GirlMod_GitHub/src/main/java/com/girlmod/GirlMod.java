package com.girlmod;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

public class GirlMod implements ModInitializer {
    public static final String MOD_ID = "girlmod";

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> RomanceManager.SERVER = server);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RomanceManager.SERVER = null);
        ModAttachments.init();
        ModEffects.init();
        ModItems.init();
        ClothesEffectsHandler.init();
        CosmeticsHandler.init();
        WardrobeCommand.init();
        RomanceManager.init();
        CycleManager.init();
        WindManager.init();
        ClothManager.init();
        NpcRigManager.init();
    }
}
