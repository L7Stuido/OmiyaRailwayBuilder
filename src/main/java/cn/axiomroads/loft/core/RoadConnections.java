package cn.axiomroads.loft.core;

import java.util.*;
import cn.axiomroads.loft.core.GridLine.Cell;
import cn.axiomroads.loft.core.RoadPlan.*;

/** Check the actual texture exits, not just adjacency of the supporting blocks. */
public final class RoadConnections {
    private RoadConnections() {}
    public static Facing opposite(Facing direction) { return Facing.values()[(direction.ordinal()+2)%4]; }
    public static Facing direction(Cell from,Cell to) {
        int dx=to.x()-from.x(),dz=to.z()-from.z();
        if(Math.abs(dx)+Math.abs(dz)!=1 || Math.abs(to.y()-from.y())>1)return null;
        return dx>0?Facing.EAST:dx<0?Facing.WEST:dz>0?Facing.SOUTH:Facing.NORTH;
    }
    /** Ports verified against the top-face textures in the supplied KRoads jar. */
    public static Set<Facing> exits(Tile tile) {
        if(tile.kind()==Kind.ASPHALT)return Set.of();
        if(!tile.corner())return tile.facing().dx==0?Set.of(Facing.NORTH,Facing.SOUTH):Set.of(Facing.EAST,Facing.WEST);
        return switch(tile.facing()) {
            case NORTH -> Set.of(Facing.WEST,Facing.SOUTH);
            case EAST -> Set.of(Facing.NORTH,Facing.WEST);
            case SOUTH -> Set.of(Facing.EAST,Facing.NORTH);
            case WEST -> Set.of(Facing.SOUTH,Facing.EAST);
        };
    }
    public static boolean joins(Cell a,Tile left,Cell b,Tile right) {
        Facing dir=direction(a,b);
        return dir!=null && left!=null && right!=null && left.kind()==right.kind()
            && exits(left).contains(dir) && exits(right).contains(opposite(dir));
    }
    /** Reconcile every tile with both neighbors; a turn never consumes the next tile. */
    public static int repair(List<Cell> chain,boolean closed,Map<Cell,Tile> tiles) {
        int changed=0,n=chain.size();
        for(int i=0;i<n;i++) {
            Cell cell=chain.get(i);Tile old=tiles.get(cell);
            Facing in=i>0?direction(chain.get(i-1),cell):closed?direction(chain.getLast(),cell):null;
            Facing out=i+1<n?direction(cell,chain.get(i+1)):closed?direction(cell,chain.getFirst()):null;
            if(in==null && out==null)continue;
            Tile correct;
            if(in==null || out==null || in==out) {
                correct=new Tile(old.kind(),false,(out==null?in:out).straight(),old.half());
            } else {
                Pair turn=RoadPlan.corner(in,out);
                if(turn==null)throw new IllegalStateException("Unsupported road reversal at "+cell);
                correct=new Tile(old.kind(),true,turn.first(),old.half());
            }
            if(!old.equals(correct)) {tiles.put(cell,correct);changed++;}
        }
        // Validation runs after all changes, including the closed-loop seam.
        int edges=closed?n:Math.max(0,n-1);
        for(int i=0;i<edges;i++) {
            Cell a=chain.get(i),b=chain.get((i+1)%n);
            if(!joins(a,tiles.get(a),b,tiles.get(b)))
                throw new IllegalStateException("Road connection could not be resolved: "+a+" -> "+b);
        }
        return changed;
    }
}
