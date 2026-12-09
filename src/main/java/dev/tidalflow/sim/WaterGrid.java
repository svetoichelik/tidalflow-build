package dev.tidalflow.sim;

import dev.tidalflow.Config;
import dev.tidalflow.ModContent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Water simulation of one dimension. All methods must be called on the server thread (except the queue* ones). */
public final class WaterGrid {
    private static final int[] DX = {-1, 1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, -1, 1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, -1, 1};
    private static final int WRITE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static BlockState[] simStates;

    public final ServerLevel level;
    private final HashMap<Long, Section> sections = new HashMap<>();
    private final ArrayList<Section> act = new ArrayList<>();
    private final ArrayList<Section> work = new ArrayList<>();
    private final ConcurrentLinkedQueue<Long> dirtyPos = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<long[]> wakeQ = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Long> unloadQ = new ConcurrentLinkedQueue<>();
    private final BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
    private int tickCount, newThisTick;

    public WaterGrid(ServerLevel level) {
        this.level = level;
    }

    // ------------------------------------------------------------ thread-safe API

    public void queueDirty(BlockPos pos) { dirtyPos.add(pos.asLong()); }

    public void queueUnload(int cx, int cz) { unloadQ.add(net.minecraft.world.level.ChunkPos.asLong(cx, cz)); }

    /** Called when a chunk loads: wake sections that contain simulated water so unfinished waves continue. */
    public void queueChunk(ChunkAccess chunk) {
        Block sim = ModContent.SIM_WATER_BLOCK.get();
        var secs = chunk.getSections();
        for (int i = 0; i < secs.length; i++) {
            LevelChunkSection cs = secs[i];
            if (cs.hasOnlyAir()) continue;
            if (cs.maybeHas(st -> st.is(sim))) {
                wakeQ.add(new long[]{chunk.getPos().x, chunk.getSectionYFromSectionIndex(i), chunk.getPos().z, 0});
            }
        }
    }

    // ---------------------------------------------------------------- main tick

    public void tick() {
        tickCount++;
        newThisTick = 0;
        drainUnloads();
        drainWake();
        drainDirty();
        if (sections.isEmpty()) return;

        if (tickCount % 20 == 0) {
            for (Section s : sections.values()) if (s.active) s.needScan = true;
        }
        rescanPending();

        act.clear();
        for (Section s : sections.values()) if (s.active) act.add(s);
        int max = Config.MAX_ACTIVE_SECTIONS.get();
        if (act.size() > max) act.subList(max, act.size()).clear();

        if (!act.isEmpty()) {
            expand();
            buildWork();
            int steps = Config.STEPS_PER_TICK.get();
            for (int i = 0; i < steps; i++) Sim.step(work);
            for (Section s : work) s.inWork = false;
        }
        if (tickCount % Config.WRITE_INTERVAL.get() == 0) writeBack();
        if (tickCount % 20 == 0) prune();
    }

    private void expand() {
        int maxNew = Config.MAX_NEW_SECTIONS.get();
        for (int n = 0; n < act.size(); n++) {
            Section s = act.get(n);
            for (int d = 0; d < 6; d++) {
                if (sections.containsKey(Sim.key(s.sx + DX[d], s.sy + DY[d], s.sz + DZ[d]))) continue;
                if (!Sim.faceHasWater(s, d)) continue;
                if (newThisTick >= maxNew) return;
                Section c = getOrCreate(s.sx + DX[d], s.sy + DY[d], s.sz + DZ[d]);
                if (c != null) {
                    newThisTick++;
                    c.active = true;
                    c.quiet = 0;
                }
            }
        }
    }

    private void buildWork() {
        work.clear();
        for (Section s : act) Sim.link(sections, s);
        for (Section s : act) {
            if (!s.inWork) { s.inWork = true; work.add(s); }
            for (Section b : s.nb) {
                if (b != null && !b.inWork) { b.inWork = true; work.add(b); }
            }
        }
        for (Section s : work) Sim.link(sections, s);
        work.sort(Sim.BY_SY);
    }

    // ------------------------------------------------------------ section store

    private LevelChunk chunkNow(int cx, int cz) {
        return level.getChunkSource().getChunkNow(cx, cz);
    }

    private Section getOrCreate(int sx, int sy, int sz) {
        long k = Sim.key(sx, sy, sz);
        Section s = sections.get(k);
        if (s != null) return s;
        if (sy < level.getMinSection() || sy >= level.getMaxSection()) return null;
        LevelChunk c = chunkNow(sx, sz);
        if (c == null) return null;
        s = new Section(sx, sy, sz);
        scan(s, c);
        sections.put(k, s);
        return s;
    }

    private static int simAmount(BlockState st) {
        int l = st.getValue(LiquidBlock.LEVEL);
        return l == 0 ? 8 : (l >= 8 ? 8 : 8 - l);
    }

    private static BlockState simState(int a) {
        if (simStates == null) {
            BlockState[] arr = new BlockState[9];
            Block b = ModContent.SIM_WATER_BLOCK.get();
            for (int k = 1; k <= 8; k++) arr[k] = b.defaultBlockState().setValue(LiquidBlock.LEVEL, k == 8 ? 0 : 8 - k);
            simStates = arr;
        }
        return simStates[a];
    }

    /** Reads the real blocks of a section into the grid (kinds, reservoirs, existing sim water). */
    private void scan(Section s, LevelChunk chunk) {
        LevelChunkSection cs = chunk.getSection(chunk.getSectionIndexFromSectionY(s.sy));
        boolean fresh = !s.scanned;
        s.scanned = true;
        s.needScan = false;
        boolean air = cs.hasOnlyAir();
        int bx = s.sx << 4, by = s.sy << 4, bz = s.sz << 4;
        Block simBlock = ModContent.SIM_WATER_BLOCK.get();
        BlockState airState = Blocks.AIR.defaultBlockState();

        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int i = Section.idx(x, y, z);
                    BlockState st = air ? airState : cs.getBlockState(x, y, z);
                    byte old = s.kind[i];
                    if (st.isAir()) {
                        openEmpty(s, i, old);
                    } else if (st.getBlock() == simBlock) {
                        int a = simAmount(st);
                        s.kind[i] = Section.OPEN;
                        if (fresh || s.written[i] <= 0) s.v[i] = a / 8f;
                        s.written[i] = (byte) a;
                    } else if (st.getBlock() == Blocks.WATER) {
                        int lvl = st.getValue(LiquidBlock.LEVEL);
                        if (lvl == 0) {
                            s.kind[i] = Section.RESERVOIR;
                            s.v[i] = 1f;
                            s.fx[i] = 0f;
                            s.fz[i] = 0f;
                            s.written[i] = 0;
                        } else {
                            float a = (lvl >= 8 ? 8 : 8 - lvl) / 8f;
                            s.kind[i] = Section.OPEN;
                            if (old != Section.OPEN || s.v[i] < a) s.v[i] = a;
                            s.written[i] = -1;
                        }
                    } else if (st.canBeReplaced() && st.getFluidState().isEmpty()
                            && st.getCollisionShape(chunk, mp.set(bx + x, by + y, bz + z)).isEmpty()) {
                        openEmpty(s, i, old);
                    } else {
                        s.kind[i] = Section.SOLID;
                        s.v[i] = 0f;
                        s.fx[i] = 0f;
                        s.fz[i] = 0f;
                        s.written[i] = 0;
                    }
                }
            }
        }
        Sim.recount(s);
    }

    private static void openEmpty(Section s, int i, byte old) {
        if (old == Section.RESERVOIR) s.v[i] = 0f;
        s.kind[i] = Section.OPEN;
        if (s.written[i] != 0) {
            // a block we wrote (or vanilla flowing water) is gone from the world
            s.v[i] = 0f;
            s.written[i] = 0;
        }
    }

    private void rescanPending() {
        int budget = 16;
        for (Section s : sections.values()) {
            if (budget <= 0) return;
            if (!s.needScan) continue;
            LevelChunk c = chunkNow(s.sx, s.sz);
            if (c == null) continue;
            scan(s, c);
            budget--;
        }
    }

    // ------------------------------------------------------------------ queues

    private void drainUnloads() {
        Long cp;
        while ((cp = unloadQ.poll()) != null) {
            final int cx = net.minecraft.world.level.ChunkPos.getX(cp);
            final int cz = net.minecraft.world.level.ChunkPos.getZ(cp);
            sections.values().removeIf(s -> s.sx == cx && s.sz == cz);
        }
    }

    private void drainWake() {
        ArrayList<long[]> retry = null;
        long[] w;
        while ((w = wakeQ.poll()) != null) {
            Section s = getOrCreate((int) w[0], (int) w[1], (int) w[2]);
            if (s == null) {
                if (w[3] < 100) {
                    w[3]++;
                    if (retry == null) retry = new ArrayList<>();
                    retry.add(w);
                }
                continue;
            }
            s.active = true;
            s.quiet = 0;
        }
        if (retry != null) wakeQ.addAll(retry);
    }

    private void drainDirty() {
        Long p;
        while ((p = dirtyPos.poll()) != null) touch(BlockPos.of(p));
    }

    private boolean isWater(BlockPos q) {
        return level.hasChunkAt(q) && level.getFluidState(q).is(FluidTags.WATER);
    }

    /** A block changed at pos: wake / create the sections around it if water is nearby. */
    private void touch(BlockPos pos) {
        if (!level.hasChunkAt(pos)) return;
        boolean water = isWater(pos);
        for (int d = 0; d < 6 && !water; d++) water = isWater(pos.offset(DX[d], DY[d], DZ[d]));
        if (water) {
            for (int d = -1; d < 6; d++) {
                int x = d < 0 ? pos.getX() : pos.getX() + DX[d];
                int y = d < 0 ? pos.getY() : pos.getY() + DY[d];
                int z = d < 0 ? pos.getZ() : pos.getZ() + DZ[d];
                if (!level.hasChunkAt(mp.set(x, y, z))) continue;
                Section s = getOrCreate(x >> 4, y >> 4, z >> 4);
                if (s != null) { s.needScan = true; s.active = true; s.quiet = 0; }
            }
        } else {
            Section s = sections.get(Sim.key(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
            if (s != null) { s.needScan = true; s.active = true; s.quiet = 0; }
        }
    }

    // ----------------------------------------------------------- world write-back

    private void writeBack() {
        int budget = Config.MAX_BLOCK_WRITES.get();
        Block simBlock = ModContent.SIM_WATER_BLOCK.get();
        for (Section s : sections.values()) {
            if (!s.dirtyWrite) continue;
            if (budget <= 0) return;
            LevelChunk chunk = chunkNow(s.sx, s.sz);
            if (chunk == null) continue;
            LevelChunkSection cs = chunk.getSection(chunk.getSectionIndexFromSectionY(s.sy));
            int bx = s.sx << 4, by = s.sy << 4, bz = s.sz << 4;
            boolean leftover = false;
            for (int i = 0; i < Section.CELLS; i++) {
                if (s.kind[i] != Section.OPEN) continue;
                float v = s.v[i];
                int a = v >= 0.0625f ? Math.min(8, Math.max(1, Math.round(v * 8f))) : 0;
                if (a == s.written[i]) continue;
                if (budget <= 0) { leftover = true; break; }
                int x = i & 15, z = (i >> 4) & 15, y = i >> 8;
                BlockState cur = cs.getBlockState(x, y, z);
                mp.set(bx + x, by + y, bz + z);
                if (a > 0) {
                    boolean ok = cur.isAir() || cur.is(simBlock)
                            || (cur.is(Blocks.WATER) && cur.getValue(LiquidBlock.LEVEL) != 0)
                            || (cur.canBeReplaced() && cur.getFluidState().isEmpty());
                    if (!ok) { s.needScan = true; continue; }
                    BlockState ns = simState(a);
                    if (cur != ns) level.setBlock(mp, ns, WRITE_FLAGS);
                } else if (cur.is(simBlock)) {
                    level.setBlock(mp, Blocks.AIR.defaultBlockState(), WRITE_FLAGS);
                }
                s.written[i] = (byte) a;
                budget--;
            }
            s.dirtyWrite = s.active || leftover;
        }
    }

    private void prune() {
        Iterator<Section> it = sections.values().iterator();
        while (it.hasNext()) {
            Section s = it.next();
            if (s.active) { s.idle = 0; continue; }
            s.idle += 20;
            if (s.idle >= 100 && !s.dirtyWrite && !s.needScan) it.remove();
        }
    }

    // ------------------------------------------------------------- public actions

    public void addWater(BlockPos p, float amount) {
        Section s = getOrCreate(p.getX() >> 4, p.getY() >> 4, p.getZ() >> 4);
        if (s == null) return;
        int i = Section.idx(p.getX() & 15, p.getY() & 15, p.getZ() & 15);
        if (s.kind[i] != Section.OPEN) return;
        s.v[i] += amount;
        s.has = true;
        s.active = true;
        s.quiet = 0;
        s.dirtyWrite = true;
    }

    /** Spawns a wall of water that rushes along (dirX, dirZ). Returns the number of cells filled. */
    public int spawnWave(Vec3 origin, double dirX, double dirZ, int height, int width, int thick) {
        double len = Math.hypot(dirX, dirZ);
        if (len < 1e-6) { dirX = 0; dirZ = 1; len = 1; }
        dirX /= len;
        dirZ /= len;
        double px = -dirZ, pz = dirX;
        float ix = (float) (dirX * 0.3), iz = (float) (dirZ * 0.3);
        HashSet<Long> seen = new HashSet<>();
        int cells = 0;
        for (double w = -width / 2.0; w <= width / 2.0; w += 0.5) {
            for (double t = 0; t < thick; t += 0.5) {
                int x = Mth.floor(origin.x + dirX * t + px * w);
                int z = Mth.floor(origin.z + dirZ * t + pz * w);
                if (!seen.add(BlockPos.asLong(x, 0, z))) continue;
                LevelChunk c = chunkNow(x >> 4, z >> 4);
                if (c == null) continue;
                int ground = c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
                for (int h = 0; h < height; h++) {
                    int y = ground + h;
                    Section s = getOrCreate(x >> 4, y >> 4, z >> 4);
                    if (s == null) continue;
                    int i = Section.idx(x & 15, y & 15, z & 15);
                    if (s.kind[i] != Section.OPEN) continue;
                    s.v[i] = 1f;
                    s.fx[i] = ix;
                    s.fz[i] = iz;
                    s.has = true;
                    s.active = true;
                    s.quiet = 0;
                    s.dirtyWrite = true;
                    cells++;
                }
            }
        }
        return cells;
    }

    /** Removes all simulated water within a sphere. */
    public int clearArea(BlockPos c, int r) {
        int removed = 0;
        for (int sx = (c.getX() - r) >> 4; sx <= (c.getX() + r) >> 4; sx++) {
            for (int sy = (c.getY() - r) >> 4; sy <= (c.getY() + r) >> 4; sy++) {
                for (int sz = (c.getZ() - r) >> 4; sz <= (c.getZ() + r) >> 4; sz++) {
                    Section s = getOrCreate(sx, sy, sz);
                    if (s == null) continue;
                    for (int i = 0; i < Section.CELLS; i++) {
                        if (s.kind[i] != Section.OPEN || (s.v[i] <= 0f && s.written[i] <= 0)) continue;
                        int wx = (sx << 4) + (i & 15), wz = (sz << 4) + ((i >> 4) & 15), wy = (sy << 4) + (i >> 8);
                        long dx = wx - c.getX(), dy = wy - c.getY(), dz = wz - c.getZ();
                        if (dx * dx + dy * dy + dz * dz > (long) r * r) continue;
                        s.v[i] = 0f;
                        s.fx[i] = 0f;
                        s.fz[i] = 0f;
                        removed++;
                    }
                    s.active = true;
                    s.quiet = 0;
                    s.dirtyWrite = true;
                    Sim.recount(s);
                }
            }
        }
        return removed;
    }

    /** Loads the grid around a position (imports existing sim water and vanilla water bodies as reservoirs). */
    public int wake(BlockPos c, int r) {
        int n = 0;
        for (int sx = (c.getX() - r) >> 4; sx <= (c.getX() + r) >> 4; sx++) {
            for (int sy = (c.getY() - r) >> 4; sy <= (c.getY() + r) >> 4; sy++) {
                for (int sz = (c.getZ() - r) >> 4; sz <= (c.getZ() + r) >> 4; sz++) {
                    Section s = getOrCreate(sx, sy, sz);
                    if (s == null) continue;
                    s.active = true;
                    s.quiet = 0;
                    n++;
                }
            }
        }
        return n;
    }

    public String stats() {
        int active = 0;
        double mass = 0;
        for (Section s : sections.values()) {
            if (s.active) active++;
            for (int i = 0; i < Section.CELLS; i++) if (s.kind[i] == Section.OPEN) mass += s.v[i];
        }
        return "sections=" + sections.size() + ", active=" + active + ", simulated water volume=" + Math.round(mass) + " blocks";
    }
}
