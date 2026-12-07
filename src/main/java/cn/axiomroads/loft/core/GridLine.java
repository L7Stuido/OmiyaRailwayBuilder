package cn.axiomroads.loft.core;

import java.util.function.Consumer;

/** Face-connected traversal. Corner ties use a canonical endpoint ordering. */
public final class GridLine {
    private GridLine() {}
    public record Point(double x, double y, double z) {
        public Point lerp(Point b, double t) {
            return new Point(x + (b.x - x) * t, y + (b.y - y) * t, z + (b.z - z) * t);
        }
    }
    public record Cell(int x, int y, int z) {}

    public static void trace(Point a, Point b, Consumer<Cell> out) {
        if (compare(a, b) > 0) { Point tmp = a; a = b; b = tmp; }
        int x = floor(a.x), y = floor(a.y), z = floor(a.z);
        int ex = floor(b.x), ey = floor(b.y), ez = floor(b.z);
        double dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
        int sx = Double.compare(dx, 0), sy = Double.compare(dy, 0), sz = Double.compare(dz, 0);
        double tx = first(a.x, x, sx, dx), ty = first(a.y, y, sy, dy), tz = first(a.z, z, sz, dz);
        double ix = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx);
        double iy = dy == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dy);
        double iz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        out.accept(new Cell(x, y, z));
        while (x != ex || y != ey || z != ez) {
            // Restrict finished axes, including segments ending exactly on a boundary.
            double nx = x == ex ? Double.POSITIVE_INFINITY : tx;
            double ny = y == ey ? Double.POSITIVE_INFINITY : ty;
            double nz = z == ez ? Double.POSITIVE_INFINITY : tz;
            if (nx <= ny + 1e-12 && nx <= nz + 1e-12) { x += sx; tx += ix; }
            else if (ny <= nz + 1e-12) { y += sy; ty += iy; }
            else { z += sz; tz += iz; }
            out.accept(new Cell(x, y, z));
        }
    }

    private static int floor(double v) { return (int) Math.floor(v); }
    private static double first(double a, int cell, int step, double delta) {
        return step == 0 ? Double.POSITIVE_INFINITY : ((step > 0 ? cell + 1 : cell) - a) / delta;
    }
    private static int compare(Point a, Point b) {
        int n = Double.compare(a.x, b.x);
        if (n == 0) n = Double.compare(a.y, b.y);
        return n == 0 ? Double.compare(a.z, b.z) : n;
    }
}
