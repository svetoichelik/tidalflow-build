package dev.tidalflow;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class Config {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue ENABLED = B
            .comment("Master switch for the water simulation.")
            .define("enabled", true);
    public static final ModConfigSpec.IntValue STEPS_PER_TICK = B
            .comment("Simulation steps per game tick. Higher = faster, livelier waves but more CPU.")
            .defineInRange("stepsPerTick", 1, 1, 4);
    public static final ModConfigSpec.IntValue MAX_ACTIVE_SECTIONS = B
            .comment("Maximum number of 16x16x16 sections simulated per dimension per tick.")
            .defineInRange("maxActiveSections", 160, 8, 4096);
    public static final ModConfigSpec.IntValue MAX_NEW_SECTIONS = B
            .comment("Maximum number of new sections the flood may claim per tick.")
            .defineInRange("maxNewSectionsPerTick", 6, 1, 64);
    public static final ModConfigSpec.IntValue WRITE_INTERVAL = B
            .comment("Every N ticks the simulation state is written into the world (and sent to all players).")
            .defineInRange("writeIntervalTicks", 2, 1, 10);
    public static final ModConfigSpec.IntValue MAX_BLOCK_WRITES = B
            .comment("Maximum water block changes per dimension per write. Limits network and chunk re-mesh load.")
            .defineInRange("maxBlockWritesPerTick", 6000, 100, 100000);

    public static final ModConfigSpec SPEC = B.build();

    private Config() {}
}
