package dev.tidalflow;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;

/** Water that behaves like vanilla water for entities, but never spreads on its own: the simulation owns it. */
public abstract class SimWaterFluid {
    private SimWaterFluid() {}

    public static class Source extends BaseFlowingFluid.Source {
        public Source(Properties properties) {
            super(properties);
        }

        @Override
        public void tick(Level level, BlockPos pos, FluidState state) {
        }

        @Override
        protected boolean isRandomlyTicking() {
            return false;
        }
    }

    public static class Flowing extends BaseFlowingFluid.Flowing {
        public Flowing(Properties properties) {
            super(properties);
        }

        @Override
        public void tick(Level level, BlockPos pos, FluidState state) {
        }

        @Override
        protected boolean isRandomlyTicking() {
            return false;
        }
    }
}
