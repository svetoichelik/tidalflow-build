package dev.tidalflow;

import dev.tidalflow.sim.WaterManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

@EventBusSubscriber(modid = TidalFlow.MODID)
public final class GameEvents {
    private GameEvents() {}

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        TidalCommands.register(e.getDispatcher());
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post e) {
        if (e.getLevel() instanceof ServerLevel sl) WaterManager.tick(sl);
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent e) {
        if (e.getLevel() instanceof ServerLevel sl) WaterManager.markDirty(sl, e.getPos());
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent e) {
        if (e.getLevel() instanceof ServerLevel sl) WaterManager.markDirty(sl, e.getPos());
    }

    @SubscribeEvent
    public static void onExplosion(ExplosionEvent.Detonate e) {
        if (e.getLevel() instanceof ServerLevel sl) {
            for (BlockPos p : e.getAffectedBlocks()) WaterManager.markDirty(sl, p);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load e) {
        if (!Config.ENABLED.get()) return;
        if (e.getLevel() instanceof ServerLevel sl) WaterManager.get(sl).queueChunk(e.getChunk());
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload e) {
        if (e.getLevel() instanceof ServerLevel sl) {
            WaterManager.get(sl).queueUnload(e.getChunk().getPos().x, e.getChunk().getPos().z);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent e) {
        WaterManager.clear();
    }
}
