package dev.tidalflow;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModContent {
    public static final DeferredRegister<Fluid> FLUIDS = DeferredRegister.create(Registries.FLUID, TidalFlow.MODID);
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(TidalFlow.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(TidalFlow.MODID);

    public static final DeferredHolder<Fluid, FlowingFluid> SIM_WATER =
            FLUIDS.register("sim_water", () -> new SimWaterFluid.Source(props()));
    public static final DeferredHolder<Fluid, FlowingFluid> FLOWING_SIM_WATER =
            FLUIDS.register("flowing_sim_water", () -> new SimWaterFluid.Flowing(props()));

    public static final DeferredBlock<LiquidBlock> SIM_WATER_BLOCK = BLOCKS.register("sim_water",
            () -> new LiquidBlock(SIM_WATER, BlockBehaviour.Properties.of()
                    .mapColor(MapColor.WATER)
                    .replaceable()
                    .noCollission()
                    .strength(100.0F)
                    .pushReaction(PushReaction.DESTROY)
                    .noLootTable()
                    .liquid()
                    .sound(SoundType.EMPTY)));

    public static final DeferredBlock<WaterTapBlock> WATER_TAP = BLOCKS.register("water_tap",
            () -> new WaterTapBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.COPPER)));

    public static final DeferredItem<BlockItem> WATER_TAP_ITEM = ITEMS.registerSimpleBlockItem("water_tap", WATER_TAP);

    private static BaseFlowingFluid.Properties props() {
        // Shares vanilla water's FluidType: same textures, tint, sounds, swimming and drowning rules.
        return new BaseFlowingFluid.Properties(NeoForgeMod.WATER_TYPE, SIM_WATER, FLOWING_SIM_WATER)
                .block(SIM_WATER_BLOCK)
                .slopeFindDistance(0)
                .levelDecreasePerBlock(1)
                .tickRate(5);
    }

    private ModContent() {}
}
