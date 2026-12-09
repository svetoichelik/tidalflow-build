package dev.tidalflow;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.tidalflow.sim.WaterGrid;
import dev.tidalflow.sim.WaterManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class TidalCommands {
    private TidalCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("tidal")
                .requires(s -> s.hasPermission(2))
                .then(tsunamiNode("tsunami"))
                .then(Commands.literal("status").executes(TidalCommands::status))
                .then(Commands.literal("wake")
                        .executes(c -> wake(c, 16))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 32))
                                .executes(c -> wake(c, IntegerArgumentType.getInteger(c, "radius")))))
                .then(Commands.literal("clear")
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 64))
                                .executes(c -> clear(c, IntegerArgumentType.getInteger(c, "radius"))))));
        d.register(tsunamiNode("tsunami"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> tsunamiNode(String name) {
        return Commands.literal(name)
                .requires(s -> s.hasPermission(2))
                .executes(c -> tsunami(c, 6, 40))
                .then(Commands.argument("height", IntegerArgumentType.integer(1, 24))
                        .executes(c -> tsunami(c, IntegerArgumentType.getInteger(c, "height"), 40))
                        .then(Commands.argument("width", IntegerArgumentType.integer(4, 160))
                                .executes(c -> tsunami(c, IntegerArgumentType.getInteger(c, "height"),
                                        IntegerArgumentType.getInteger(c, "width")))));
    }

    private static int tsunami(CommandContext<CommandSourceStack> c, int height, int width) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ServerLevel level = p.serverLevel();
        Vec3 look = p.getLookAngle();
        double dx = look.x, dz = look.z;
        double n = Math.hypot(dx, dz);
        if (n < 1e-4) { dx = 0; dz = 1; } else { dx /= n; dz /= n; }
        double dist = 40 + height * 2;
        Vec3 origin = new Vec3(p.getX() + dx * dist, p.getY(), p.getZ() + dz * dist);
        int thick = Math.max(3, height / 2 + 2);
        // the wave starts in front of the player and rushes towards them
        int cells = WaterManager.get(level).spawnWave(origin, -dx, -dz, height, width, thick);
        c.getSource().sendSuccess(() -> Component.literal("Tsunami launched: " + cells + " cells of water"), true);
        return cells;
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        WaterGrid g = WaterManager.get(c.getSource().getLevel());
        c.getSource().sendSuccess(() -> Component.literal("Tidal Flow: " + g.stats()), false);
        return 1;
    }

    private static int wake(CommandContext<CommandSourceStack> c, int radius) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        int n = WaterManager.get(p.serverLevel()).wake(p.blockPosition(), radius);
        c.getSource().sendSuccess(() -> Component.literal("Activated " + n + " sections"), true);
        return n;
    }

    private static int clear(CommandContext<CommandSourceStack> c, int radius) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        int n = WaterManager.get(p.serverLevel()).clearArea(p.blockPosition(), radius);
        c.getSource().sendSuccess(() -> Component.literal("Removed " + n + " cells of simulated water"), true);
        return n;
    }
}
