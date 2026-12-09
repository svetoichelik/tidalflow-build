package dev.tidalflow.sim;

import dev.tidalflow.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class WaterManager {
    private static final Map<ResourceKey<Level>, WaterGrid> GRIDS = new ConcurrentHashMap<>();

    private WaterManager() {}

    public static WaterGrid get(ServerLevel level) {
        return GRIDS.compute(level.dimension(), (k, g) -> (g != null && g.level == level) ? g : new WaterGrid(level));
    }

    public static void tick(ServerLevel level) {
        if (!Config.ENABLED.get()) return;
        get(level).tick();
    }

    public static void markDirty(ServerLevel level, BlockPos pos) {
        if (!Config.ENABLED.get()) return;
        get(level).queueDirty(pos);
    }

    public static void addWater(ServerLevel level, BlockPos pos, float amount) {
        if (!Config.ENABLED.get()) return;
        get(level).addWater(pos, amount);
    }

    public static void clear() {
        GRIDS.clear();
    }
}
