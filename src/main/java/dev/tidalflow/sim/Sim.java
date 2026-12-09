package dev.tidalflow.sim;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 3D water simulation core.
 *  - vertical: pressure cellular automaton (cells may be slightly over-full under load)
 *  - horizontal: "virtual pipes" with momentum (flux), which produces real waves
 */
public final class Sim {
    public static final float MAX = 1.0f, COMPRESS = 0.02f, MIN_FLOW = 0.01f, MAX_SPEED = 1.0f;
    public static final float K = 0.2f, FLUX_DAMP = 0.95f, EPS = 0.002f, MIN_MASS = 0.01f;
    public static final int QUIET_LIMIT = 40;
    public static final Comparator<Section> BY_SY = Comparator.comparingInt(s -> s.sy);

    private Sim() {}

    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (z & 0x3FFFFF) << 20) | ((long) y & 0xFFFFF);
    }

    public static void link(Map<Long, Section> map, Section s) {
        s.nb[0] = map.get(key(s.sx - 1, s.sy, s.sz));
        s.nb[1] = map.get(key(s.sx + 1, s.sy, s.sz));
        s.nb[2] = map.get(key(s.sx, s.sy - 1, s.sz));
        s.nb[3] = map.get(key(s.sx, s.sy + 1, s.sz));
        s.nb[4] = map.get(key(s.sx, s.sy, s.sz - 1));
        s.nb[5] = map.get(key(s.sx, s.sy, s.sz + 1));
    }

    public static void recount(Section s) {
        boolean h = false;
        for (int i = 0; i < Section.CELLS; i++) {
            byte k = s.kind[i];
            if (k == Section.RESERVOIR || (k == Section.OPEN && s.v[i] >= MIN_MASS)) { h = true; break; }
        }
        s.has = h;
    }

    /** True if the face layer of the section towards direction d holds simulated (non-reservoir) water. */
    public static boolean faceHasWater(Section s, int d) {
        for (int a = 0; a < 16; a++) {
            for (int b = 0; b < 16; b++) {
                int i;
                switch (d) {
                    case 0: i = Section.idx(0, a, b); break;
                    case 1: i = Section.idx(15, a, b); break;
                    case 2: i = Section.idx(a, 0, b); break;
                    case 3: i = Section.idx(a, 15, b); break;
                    case 4: i = Section.idx(a, b, 0); break;
                    default: i = Section.idx(a, b, 15); break;
                }
                if (s.kind[i] == Section.OPEN && s.v[i] > 0.01f) return true;
            }
        }
        return false;
    }

    /** One simulation step. Sections must be linked, flagged inWork and sorted by sy ascending. */
    public static void step(List<Section> work) {
        for (Section s : work) {
            boolean n = s.has;
            if (!n) for (Section b : s.nb) if (b != null && b.has) { n = true; break; }
            s.near = n;
        }
        for (Section s : work) if (s.near) vertical(s);
        for (Section s : work) if (s.near) computeFlux(s);
        for (Section s : work) if (s.near) computeScale(s);
        for (Section s : work) if (s.near) applyFlux(s);
        for (Section s : work) {
            if (s.near) postCells(s);
            finishActivity(s);
        }
    }

    // ---------------------------------------------------------------- vertical

    private static float stable(float total) {
        if (total <= MAX) return MAX;
        if (total < 2 * MAX + COMPRESS) return (MAX * MAX + total * COMPRESS) / (MAX + COMPRESS);
        return (total + COMPRESS) / 2f;
    }

    private static void vertical(Section s) {
        for (int y = 0; y < 16; y++) {
            Section b;
            if (y > 0) b = s;
            else {
                b = s.nb[2];
                if (b == null || !b.inWork) continue;
            }
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int ia = Section.idx(x, y, z);
                    int ib = y > 0 ? ia - 256 : Section.idx(x, 15, z);
                    byte ka = s.kind[ia], kb = b.kind[ib];
                    if (ka == Section.SOLID || kb == Section.SOLID) continue;
                    if (ka == Section.RESERVOIR && kb == Section.RESERVOIR) continue;
                    vflow(s, ia, b, ib, kb == Section.RESERVOIR);
                }
            }
        }
    }

    /** a = upper cell, b = lower cell. */
    private static void vflow(Section a, int ia, Section b, int ib, boolean bIsReservoir) {
        float va = a.v[ia], vb = b.v[ib];
        if (va <= 0.0005f && vb <= 0.0005f) return;
        float t;
        if (bIsReservoir) {
            if (va <= 0.0005f) return;
            t = Math.min(va, 0.5f);
        } else {
            float net = stable(va + vb) - vb;
            if (net > 0) {
                t = Math.min(net, va);
                if (t > MIN_FLOW) t *= 0.5f;
                t = Math.min(t, MAX_SPEED);
            } else {
                float up = Math.min(Math.min(-net, vb), MAX_SPEED);
                if (up > MIN_FLOW) up *= 0.5f;
                t = -up;
            }
        }
        if (t == 0f) return;
        a.v[ia] = va - t;
        b.v[ib] = vb + t;
        if (Math.abs(t) > EPS) { a.moved = true; b.moved = true; }
    }

    // -------------------------------------------------------------- horizontal

    private static boolean supported(Section s, int i) {
        Section t = s;
        int j;
        if ((i >> 8) > 0) j = i - 256;
        else {
            t = s.nb[2];
            if (t == null) return true;
            j = i + 3840;
        }
        return t.kind[j] != Section.OPEN || t.v[j] >= 0.9f;
    }

    private static float fluxOf(Section a, int ia, Section b, int ib, float old) {
        float va = a.v[ia], vb = b.v[ib];
        if (va <= 0.0005f && vb <= 0.0005f) return 0f;
        if (!supported(a, ia) && !supported(b, ib)) return 0f;
        float d = va - vb;
        if (Math.abs(d) < 0.004f) d = 0f;
        float f = old * FLUX_DAMP + K * d;
        if (f > 0.5f) f = 0.5f;
        else if (f < -0.5f) f = -0.5f;
        return Math.abs(f) < 0.0005f ? 0f : f;
    }

    private static void computeFlux(Section s) {
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int i = Section.idx(x, y, z);
                    if (s.kind[i] == Section.SOLID) { s.fx[i] = 0f; s.fz[i] = 0f; continue; }
                    Section b;
                    int j;
                    if (x < 15) { b = s; j = i + 1; } else { b = s.nb[1]; j = i - 15; }
                    if (b == null || !b.inWork || b.kind[j] == Section.SOLID) s.fx[i] = 0f;
                    else s.fx[i] = fluxOf(s, i, b, j, s.fx[i]);
                    if (z < 15) { b = s; j = i + 16; } else { b = s.nb[5]; j = i - 240; }
                    if (b == null || !b.inWork || b.kind[j] == Section.SOLID) s.fz[i] = 0f;
                    else s.fz[i] = fluxOf(s, i, b, j, s.fz[i]);
                }
            }
        }
    }

    private static void computeScale(Section s) {
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int i = Section.idx(x, y, z);
                    if (s.kind[i] == Section.SOLID) { s.sc[i] = 0f; continue; }
                    float out = Math.max(0f, s.fx[i]) + Math.max(0f, s.fz[i]);
                    float l, bk;
                    if (x > 0) l = s.fx[i - 1];
                    else { Section n = s.nb[0]; l = (n != null && n.inWork) ? n.fx[i + 15] : 0f; }
                    if (z > 0) bk = s.fz[i - 16];
                    else { Section n = s.nb[4]; bk = (n != null && n.inWork) ? n.fz[i + 240] : 0f; }
                    if (l < 0) out -= l;
                    if (bk < 0) out -= bk;
                    float v = Math.max(0f, s.v[i]);
                    s.sc[i] = out > v ? (out > 0f ? v / out : 1f) : 1f;
                }
            }
        }
    }

    private static void applyFlux(Section s) {
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int i = Section.idx(x, y, z);
                    float f = s.fx[i];
                    if (f != 0f) {
                        Section b;
                        int j;
                        if (x < 15) { b = s; j = i + 1; } else { b = s.nb[1]; j = i - 15; }
                        float e = f > 0f ? f * s.sc[i] : f * b.sc[j];
                        s.fx[i] = e;
                        s.v[i] -= e;
                        b.v[j] += e;
                        if (Math.abs(e) > EPS) { s.moved = true; b.moved = true; }
                    }
                    f = s.fz[i];
                    if (f != 0f) {
                        Section b;
                        int j;
                        if (z < 15) { b = s; j = i + 16; } else { b = s.nb[5]; j = i - 240; }
                        float e = f > 0f ? f * s.sc[i] : f * b.sc[j];
                        s.fz[i] = e;
                        s.v[i] -= e;
                        b.v[j] += e;
                        if (Math.abs(e) > EPS) { s.moved = true; b.moved = true; }
                    }
                }
            }
        }
    }

    // --------------------------------------------------------------------- post

    private static void postCells(Section s) {
        boolean h = false;
        for (int i = 0; i < Section.CELLS; i++) {
            byte k = s.kind[i];
            if (k == Section.SOLID) continue;
            if (k == Section.RESERVOIR) { s.v[i] = MAX; h = true; continue; }
            float x = s.v[i];
            if (x < MIN_MASS) s.v[i] = 0f;
            else h = true;
        }
        s.has = h;
    }

    private static void finishActivity(Section s) {
        if (s.moved) {
            s.moved = false;
            s.quiet = 0;
            s.active = true;
            s.dirtyWrite = true;
        } else if (s.active) {
            s.dirtyWrite = true;
            if (++s.quiet >= QUIET_LIMIT) s.active = false;
        }
    }
}
