package cn.axiomroads.loft.core;

import java.util.*;
import cn.axiomroads.loft.core.GridLine.Cell;
import cn.axiomroads.loft.core.GridLine.Point;

/** Source-aware sweep. Geometry and material ownership are resolved together. */
public final class ConnectedLoft {
    public record Frame(double s, Point center, double yaw) {
        public Frame lerp(Frame b, double t) {
            return new Frame(s + (b.s - s) * t, center.lerp(b.center, t), yaw + wrap(b.yaw - yaw) * t);
        }
        public Point at(double x, double y) {
            return new Point(center.x() + Math.cos(yaw) * x, center.y() + y, center.z() - Math.sin(yaw) * x);
        }
    }
    public record Voxel(int state, double yaw, int featureWidth, double error, long sourceOrder,
                        double station, int sourceX, int sourceY) {}
    public record LineRun(int state, int sourceX, int sourceY, List<Cell> cells) {}
    public record Result(Map<Cell, Voxel> voxels, long competingMaterials, List<LineRun> lineRuns) {}
    private record Column(int x,int y) {}
    private static final class Trace {
        final int state,x,y;final List<Cell> cells=new ArrayList<>();double end;
        Trace(int state,int x,int y) {this.state=state;this.x=x;this.y=y;}
    }
    private final LoftTemplate template;
    @FunctionalInterface public interface CrossSection {
        Point point(Frame frame,double offset,double height);
    }
    private CrossSection section=Frame::at;
    private final boolean solidBeforeClear;
    private final Set<Integer> roadLines;
    private final Set<Integer> roadMaterials;
    private final List<Trace> traces=new ArrayList<>();
    private final Map<Column,Trace> activeTraces=new HashMap<>();
    private long traceCells;
    private final Map<Cell, Voxel> result = new HashMap<>();
    private final int limit;
    private long conflicts;
    private long work;
    private long lastStamp = -1;
    private final HeightProfile heights = new HeightProfile();

    public ConnectedLoft(LoftTemplate template, int voxelLimit) { this(template,voxelLimit,Set.of()); }
    /** Tunnel masks must never displace a swept wall or deck at a voxel boundary. */
    public ConnectedLoft(LoftTemplate template, int voxelLimit, boolean solidBeforeClear) {
        this(template,voxelLimit,Set.of(),Set.of(),solidBeforeClear);
    }
    public ConnectedLoft(LoftTemplate template,int voxelLimit,boolean solidBeforeClear,CrossSection section){
        this(template,voxelLimit,solidBeforeClear);
        this.section=section;
    }
    public ConnectedLoft(LoftTemplate template, int voxelLimit, Set<Integer> roadLines) {
        this(template,voxelLimit,roadLines,roadLines);
    }
    public ConnectedLoft(LoftTemplate template, int voxelLimit, Set<Integer> roadLines, Set<Integer> roadMaterials) {
        this(template,voxelLimit,roadLines,roadMaterials,false);
    }
    private ConnectedLoft(LoftTemplate template, int voxelLimit, Set<Integer> roadLines, Set<Integer> roadMaterials, boolean solidBeforeClear) {
        this.template = template; this.limit = voxelLimit; this.roadLines=Set.copyOf(roadLines);
        this.solidBeforeClear=solidBeforeClear;
        this.roadMaterials=Set.copyOf(roadMaterials);
    }

    public void segment(Frame start, Frame end) {
        if (end.s < start.s) throw new IllegalArgumentException("Path stations must increase");
        heights.segment(start, end);
        for (long k = Math.max(lastStamp + 1, (long)Math.ceil(start.s - 1e-9)); k <= end.s + 1e-9; k++) {
            stamp(interpolate(start, end, Math.clamp(k, start.s, end.s)), (int)k);
            lastStamp = k;
        }
        // Split at every source slice boundary AND midpoint. This preserves sparse seeds.
        double s = start.s;
        while (s < end.s - 1e-10) {
            double boundary = (Math.floor((s + 1e-9) * 2) + 1) * 0.5;
            double next = Math.min(end.s, boundary);
            Frame a = interpolate(start, end, s), b = interpolate(start, end, next);
            double extent = Math.max(template.pivot(), template.width - 1 - template.pivot());
            int divisions = Math.max(1, (int) Math.ceil(((next - s) + extent * Math.abs(wrap(b.yaw - a.yaw))) / 0.25));
            for (int i = 0; i < divisions; i++) sweep(a.lerp(b, (double)i / divisions), a.lerp(b, (double)(i + 1) / divisions));
            s = next;
        }
    }

    private void sweep(Frame a, Frame b) {
        int slice = (int) Math.floor((a.s + b.s) * 0.5 + 0.5);
        work += template.work(slice);
        if (work > 50_000_000) throw new IllegalStateException("Connected loft exceeds preview work budget; shorten the path or clipboard");
        for (var cell : template.cells(slice)) {
            int x=cell.x(),y=cell.y();
            int state = template.state(x, y, slice);
            if (state == 0 || template.strip(x,y,slice)) continue;
            // A source cell owns a half-open station interval. At an air boundary
            // move infinitesimally inside it, otherwise a cardinal 1m pole becomes 2m.
            // Occupied neighbors keep the boundary traversal, including its elbow.
            double inset = Math.min(0.25, 1e-8 / Math.max(1e-10, b.s - a.s));
            Frame begin = Math.abs(a.s - (slice - 0.5)) < 1e-9 && template.state(x, y, slice - 1) == 0 ? a.lerp(b, inset) : a;
            Frame end = Math.abs(b.s - (slice + 0.5)) < 1e-9 && template.state(x, y, slice + 1) == 0 ? b.lerp(a, inset) : b;
            double offset = x - template.pivot();
            Point p = section.point(begin,offset,y), q = section.point(end,offset,y);
            int width = exposedLine(state,x,y,slice)?-1:template.priority(x, y, slice);
            long order = ((long)slice * template.height + y) * template.width + x;
            line(p, q, state, a.yaw + wrap(b.yaw-a.yaw)/2, width, order, begin.s, end.s, x, y);
            // Original occupied adjacency only; never bridge an intentional air gap.
            if (x + 1 < template.width && adjacent(state,template.state(x + 1, y, slice)) && !template.strip(x+1,y,slice)) {
                lateral(begin, x, y, slice, order); lateral(end, x, y, slice, order);
            }
        }
    }

    private void stamp(Frame frame, int slice) {
        work+=template.work(slice);
        if(work>50_000_000)throw new IllegalStateException("Connected loft exceeds preview work budget; shorten the path or clipboard");
        for (var cell : template.cells(slice)) {
            int x=cell.x(),y=cell.y();
            if (!template.strip(x,y,slice)) continue;
            Point point=section.point(frame,x-template.pivot(),y);
            long order=((long)slice*template.height+y)*template.width+x;
            // Exactly one XZ anchor for the entire vertical column, never a swept footprint.
            line(point,point,template.state(x,y,slice),frame.yaw,0,order,frame.s,frame.s,x,y);
            if(x+1<template.width && adjacent(template.state(x,y,slice),template.state(x+1,y,slice))) lateral(frame,x,y,slice,order);
            if(x>0 && adjacent(template.state(x,y,slice),template.state(x-1,y,slice)) && !template.strip(x-1,y,slice)) lateral(frame,x-1,y,slice,order-1);
        }
    }

    private boolean adjacent(int a,int b) {
        // Extra clipboard air padding must not extend or trim the solid boundary.
        return a!=0&&b!=0&&(!solidBeforeClear||(a>0)==(b>0));
    }

    private void lateral(Frame f, int x, int y, int z, long order) {
        Point p = section.point(f,x-template.pivot(),y), q = section.point(f,x+1-template.pivot(),y);
        int left = template.state(x, y, z), right = template.state(x + 1, y, z);
        // Different materials divide at the middle; side filling cannot reserve a thin line.
        Point middle = p.lerp(q, 0.5);
        // Road line ownership comes only from its longitudinal trace. Lateral
        // surface filling must not grow branches that steal the line traversal.
        if(!roadLines.contains(left))line(p, left == right ? q : middle, left, f.yaw, 1_000_000, order, f.s, f.s, x, y);
        if (left != right && !roadLines.contains(right)) line(middle, q, right, f.yaw, 1_000_000, order + 1, f.s, f.s, x+1, y);
    }

    private void line(Point a, Point b, int state, double yaw, int width, long order, double s0, double s1, int sourceX, int sourceY) {
        int slice=(int)(order/((long)template.width*template.height));
        if(exposedLine(state,sourceX,sourceY,slice))recordTrace(a,b,state,sourceX,sourceY,s0,s1);
        GridLine.trace(a, b, cell -> {
            double error = distanceSquared(cell, a, b);
            double t = projection(cell,a,b);
            Voxel candidate = new Voxel(state, yaw, width, error, order,s0+(s1-s0)*t,sourceX,sourceY);
            Voxel previous = result.get(cell);
            if (previous != null && previous.state != state) conflicts++;
            if (previous == null || better(candidate, previous)) {
                if (previous == null && result.size() >= limit) throw new IllegalStateException("Connected loft exceeds " + limit + " blocks; shorten the path or clipboard");
                result.put(cell, candidate);
            }
        });
    }

    private boolean exposedLine(int state,int x,int y,int slice) {
        return roadLines.contains(state) && !roadMaterials.contains(template.state(x,y+1,slice));
    }

    private void recordTrace(Point a,Point b,int state,int x,int y,double start,double end) {
        Column column=new Column(x,y);Trace trace=activeTraces.get(column);
        // Source air / asphalt / changed marker splits the run. Never infer continuity
        // merely because two endpoints happen to be close in the destination grid.
        if(trace==null || trace.state!=state || Math.abs(trace.end-start)>1e-8) {
            trace=new Trace(state,x,y);traces.add(trace);activeTraces.put(column,trace);
        }
        trace.end=end;List<Cell> step=new ArrayList<>();GridLine.trace(a,b,step::add);
        Cell from=new Cell((int)Math.floor(a.x()),(int)Math.floor(a.y()),(int)Math.floor(a.z()));
        if(!step.getFirst().equals(from))Collections.reverse(step);
        for(Cell cell:step)if(trace.cells.isEmpty() || !trace.cells.getLast().equals(cell)) {
            if(++traceCells>4_000_000)throw new IllegalStateException("Road continuity trace exceeds 4,000,000 cells");
            trace.cells.add(cell);
        }
    }

    private boolean better(Voxel a, Voxel b) {
        if(solidBeforeClear&&(a.state>0)!=(b.state>0))return a.state>0;
        if (a.featureWidth != b.featureWidth) return a.featureWidth < b.featureWidth;
        if (Math.abs(a.error - b.error) > 1e-9) return a.error < b.error;
        return a.sourceOrder < b.sourceOrder;
    }
    private static double distanceSquared(Cell c, Point a, Point b) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        double t = projection(c,a,b);
        double x = c.x() + 0.5 - a.x() - t * dx, y = c.y() + 0.5 - a.y() - t * dy, z = c.z() + 0.5 - a.z() - t * dz;
        return x * x + y * y + z * z;
    }
    private static double projection(Cell c, Point a, Point b) {
        double dx = b.x()-a.x(), dy = b.y()-a.y(), dz = b.z()-a.z();
        double len = dx * dx + dy * dy + dz * dz;
        return len == 0 ? 0 : Math.clamp(((c.x()+.5-a.x())*dx+(c.y()+.5-a.y())*dy+(c.z()+.5-a.z())*dz)/len,0,1);
    }
    private static Frame interpolate(Frame a, Frame b, double s) { return a.lerp(b, b.s == a.s ? 0 : (s - a.s) / (b.s - a.s)); }
    public Result finish() {
        return new Result(Collections.unmodifiableMap(result), conflicts,
            traces.stream().map(t->new LineRun(t.state,t.x,t.y,List.copyOf(t.cells))).toList());
    }
    public HeightProfile heights() { return heights; }
    public static double wrap(double angle) { return Math.atan2(Math.sin(angle), Math.cos(angle)); }
}
