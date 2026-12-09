package dev.tidalflow.sim;

/** One 16x16x16 block of the simulation grid. Pure data, no Minecraft dependencies. */
public final class Section {
    public static final int CELLS = 4096;
    public static final byte OPEN = 0, SOLID = 1, RESERVOIR = 2;

    public final int sx, sy, sz;
    /** Water volume per cell, 1.0 = full block. */
    public final float[] v = new float[CELLS];
    /** Horizontal flux towards +X / +Z (gives waves their inertia). */
    public final float[] fx = new float[CELLS];
    public final float[] fz = new float[CELLS];
    final float[] sc = new float[CELLS];
    public final byte[] kind = new byte[CELLS];
    /** What we believe is in the world: 0 = none, 1..8 = sim water amount, -1 = must be (over)written. */
    public final byte[] written = new byte[CELLS];
    /** Neighbours: -X +X -Y +Y -Z +Z. */
    final Section[] nb = new Section[6];

    public boolean active, needScan, scanned, dirtyWrite;
    public boolean has;
    public int quiet, idle;
    boolean moved, near, inWork;

    public Section(int sx, int sy, int sz) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
    }

    public static int idx(int x, int y, int z) {
        return (y << 8) | (z << 4) | x;
    }
}
