package cn.axiomroads.loft.core;

import java.util.*;
import cn.axiomroads.loft.core.GridLine.Cell;
import cn.axiomroads.loft.core.ConnectedLoft.Voxel;

/** Resolves marker geometry before any Axiom/world writes. No Minecraft dependency. */
public final class RoadPlan {
    private RoadPlan() {}
    public enum Kind {
        ASPHALT("black_wool", "00", "00"),
        WHITE("white_wool", "125", "106"),
        YELLOW("yellow_wool", "126", "109"),
        DOUBLE_YELLOW("orange_wool", "113", "117");
        public final String marker, straight, corner;
        Kind(String marker, String straight, String corner) {
            this.marker = "minecraft:" + marker; this.straight = straight; this.corner = corner;
        }
        public String blockId(boolean turn, boolean half) {
            return "k_roads:" + (half ? "ah_" : "af_") + (turn ? corner : straight);
        }
    }
    public enum Facing {
        NORTH(0,-1), EAST(1,0), SOUTH(0,1), WEST(-1,0);
        public final int dx,dz;
        Facing(int dx,int dz) { this.dx=dx; this.dz=dz; }
        public Facing straight() { return dx==0 ? NORTH : EAST; }
        public String property() { return name().toLowerCase(Locale.ROOT); }
    }
    public record Pair(Facing first, Facing second) {}
    public record Tile(Kind kind, boolean corner, Facing facing, boolean half) {
        public String blockId() { return kind.blockId(corner,half); }
    }
    private static final Comparator<Cell> CELL_ORDER = Comparator.comparingInt(Cell::x)
        .thenComparingInt(Cell::z).thenComparingInt(Cell::y);

    /** Exact paired-corner table supplied in repline.js. Directions are travel directions. */
    public static Pair corner(Facing before, Facing after) {
        if(before==null || after==null)return null;
        return switch(before.name()+">"+after.name()) {
            case "NORTH>EAST" -> new Pair(Facing.WEST,Facing.EAST);
            case "EAST>NORTH" -> new Pair(Facing.EAST,Facing.WEST);
            case "EAST>SOUTH" -> new Pair(Facing.NORTH,Facing.SOUTH);
            case "SOUTH>EAST" -> new Pair(Facing.SOUTH,Facing.NORTH);
            case "NORTH>WEST" -> new Pair(Facing.NORTH,Facing.SOUTH);
            case "WEST>SOUTH" -> new Pair(Facing.WEST,Facing.EAST);
            case "WEST>NORTH" -> new Pair(Facing.SOUTH,Facing.NORTH);
            case "SOUTH>WEST" -> new Pair(Facing.EAST,Facing.WEST);
            default -> null;
        };
    }

    public static Map<Cell,Tile> select(Map<Cell,Voxel> voxels, LoftTemplate template,
                                        Map<Integer,Kind> markers, HeightProfile heights, boolean halves,
                                        List<ConnectedLoft.LineRun> runs) {
        Map<Cell,Tile> tiles=new HashMap<>();
        for(var entry:voxels.entrySet()) {
            Cell c=entry.getKey(); Voxel v=entry.getValue(); Kind kind=markers.get(v.state());
            if(kind==null)continue;
            int slice=(int)(v.sourceOrder()/((long)template.width*template.height));
            // Buried template markers and vertical DDA elbows are solid foundations.
            // Only one top cell per source surface receives line texture / half height.
            boolean support=markers.containsKey(template.state(v.sourceX(),v.sourceY()+1,slice));
            Voxel above=voxels.get(new Cell(c.x(),c.y()+1,c.z()));
            support |= above!=null && markers.containsKey(above.state()) && above.sourceY()==v.sourceY();
            boolean half=!support && halves && heights.half(v.station(),c.y()-v.sourceY());
            tiles.put(c,new Tile(support?Kind.ASPHALT:kind,false,axis(v.yaw()),half));
        }
        orientRuns(runs,voxels,template,markers,tiles);
        return Collections.unmodifiableMap(tiles);
    }

    private record Chain(List<Cell> cells,boolean closed,Kind kind) {}
    private static void orientRuns(List<ConnectedLoft.LineRun> runs,Map<Cell,Voxel> voxels,LoftTemplate template,
                                   Map<Integer,Kind> markers,Map<Cell,Tile> tiles) {
        List<Chain> chains=new ArrayList<>();Set<Cell> selected=new HashSet<>();
        for(var run:runs) {
            List<Cell> surface=new ArrayList<>();
            for(Cell c:run.cells()) {
                Voxel v=voxels.get(c);
                if(v==null || v.state()!=run.state() || v.sourceX()!=run.sourceX() || v.sourceY()!=run.sourceY())
                    throw new IllegalStateException("Overlapping road lines at "+c+"; increase lane spacing or curve radius");
                int slice=(int)(v.sourceOrder()/((long)template.width*template.height));
                if(markers.containsKey(template.state(v.sourceX(),v.sourceY()+1,slice)))continue;
                // Fold the vertical part of a DDA step into its top surface cell.
                if(!surface.isEmpty() && surface.getLast().x()==c.x() && surface.getLast().z()==c.z()) {
                    if(c.y()>surface.getLast().y())surface.set(surface.size()-1,c);
                } else surface.add(c);
            }
            if(surface.isEmpty())continue;
            // A curve grazing a grid corner may revisit a cell. Remove local loops
            // without allowing them to become a second branch of the same line.
            List<Cell> path=new ArrayList<>();Map<Cell,Integer> seen=new HashMap<>();boolean closed=false;
            for(int i=0;i<surface.size();i++) {
                Cell c=surface.get(i);Integer index=seen.get(c);
                if(index!=null) {
                    if(index==0 && path.size()>3 && i==surface.size()-1) {closed=true;break;}
                    if(path.size()-index>4)throw new IllegalStateException("Road line crosses itself at "+c+"; increase curve radius");
                    while(path.size()>index+1)seen.remove(path.removeLast());
                } else {seen.put(c,path.size());path.add(c);}
            }
            if(closed) {
                int first=0;for(int i=1;i<path.size();i++)if(CELL_ORDER.compare(path.get(i),path.get(first))<0)first=i;
                Collections.rotate(path,-first);
                if(CELL_ORDER.compare(path.get(1),path.getLast())>0)Collections.reverse(path.subList(1,path.size()));
            } else if(CELL_ORDER.compare(path.getFirst(),path.getLast())>0)Collections.reverse(path);
            Kind kind=markers.get(run.state());
            for(Cell c:path) {
                Tile old=tiles.get(c);
                tiles.put(c,new Tile(kind,false,old.facing(),old.half()));selected.add(c);
            }
            chains.add(new Chain(path,closed,kind));
        }
        // Discard only redundant sampled line cells; keep a solid road underneath.
        tiles.replaceAll((c,t)->t.kind()!=Kind.ASPHALT && !selected.contains(c)
            ? new Tile(Kind.ASPHALT,false,Facing.NORTH,t.half()) : t);
        for(Chain chain:chains)RoadConnections.repair(chain.cells,chain.closed,tiles);
        // Run a final check after every lane has been resolved. Conflicting crossings
        // must not silently produce a broken preview that can be committed.
        for(Chain chain:chains) {
            int n=chain.cells.size(),edges=chain.closed?n:Math.max(0,n-1);
            for(int i=0;i<edges;i++) {
                Cell a=chain.cells.get(i),b=chain.cells.get((i+1)%n);
                if(tiles.get(a).kind()!=chain.kind || !RoadConnections.joins(a,tiles.get(a),b,tiles.get(b)))
                    throw new IllegalStateException("Conflicting road connection at "+a);
            }
        }
    }

    private static Facing axis(double yaw) {
        return Math.abs(Math.sin(yaw))>Math.abs(Math.cos(yaw))?Facing.EAST:Facing.NORTH;
    }
}
