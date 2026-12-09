package dev.kestrel.core.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Boxes cut out of a structure's free space, for fast "does this new piece hit an already
 * placed piece?" checks. Vanilla keeps the free space as one shape that it re-subtracts
 * from after every piece, which gets slower with every piece placed; here each placed piece is
 * one box in a coarse grid, so a check only looks at the boxes near the new piece.
 * Overlap is strict: boxes that only touch don't overlap, like vanilla's shapes.
 */
public final class BoxHoles {
    private static final int CELL_SHIFT = 5; // 32-block cells

    private final Map<Long, List<double[]>> cells = new HashMap<>();
    private int size;

    public void add(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double[] box = {minX, minY, minZ, maxX, maxY, maxZ};
        int x0 = cell(minX), x1 = cell(maxX), z0 = cell(minZ), z1 = cell(maxZ);
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++)
                cells.computeIfAbsent(key(x, z), k -> new ArrayList<>(4)).add(box);
        size++;
    }

    public boolean overlapsAny(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int x0 = cell(minX), x1 = cell(maxX), z0 = cell(minZ), z1 = cell(maxZ);
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                List<double[]> list = cells.get(key(x, z));
                if (list == null) continue;
                for (double[] b : list)
                    if (minX < b[3] && maxX > b[0] && minY < b[4] && maxY > b[1] && minZ < b[5] && maxZ > b[2]) return true;
            }
        return false;
    }

    public int size() {
        return size;
    }

    private static int cell(double v) {
        return (int) Math.floor(v) >> CELL_SHIFT;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }
}
