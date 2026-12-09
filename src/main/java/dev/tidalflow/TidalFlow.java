package dev.tidalflow;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(TidalFlow.MODID)
public class TidalFlow {
    public static final String MODID = "tidalflow";

    public TidalFlow(IEventBus modBus, ModContainer container) {
        ModContent.FLUIDS.register(modBus);
        ModContent.BLOCKS.register(modBus);
        ModContent.ITEMS.register(modBus);
        container.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
    }
}
