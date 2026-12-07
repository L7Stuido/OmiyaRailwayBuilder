package cn.axiomroads.loft.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static cn.axiomroads.loft.core.RoadPlan.*;
import cn.axiomroads.loft.core.GridLine.*;
import cn.axiomroads.loft.core.ConnectedLoft.*;

class RoadConnectionTest {
    private static final Map<Integer,Kind> MARKERS=Map.of(1,Kind.ASPHALT,2,Kind.WHITE,3,Kind.YELLOW,4,Kind.DOUBLE_YELLOW);
    // Independent expectation from the supplied models: north diagonal joins west/south.
    private static Set<Facing> ports(Tile t) {
        if(!t.corner())return t.facing().dx==0?Set.of(Facing.NORTH,Facing.SOUTH):Set.of(Facing.EAST,Facing.WEST);
        return switch(t.facing()) {
            case NORTH -> Set.of(Facing.WEST,Facing.SOUTH);
            case EAST -> Set.of(Facing.NORTH,Facing.WEST);
            case SOUTH -> Set.of(Facing.EAST,Facing.NORTH);
            case WEST -> Set.of(Facing.SOUTH,Facing.EAST);
        };
    }
    private static Facing opposite(Facing f) {return Facing.values()[(f.ordinal()+2)%4];}
    private static void connected(List<Cell> chain,Map<Cell,Tile> tiles) {
        for(int i=1;i<chain.size();i++) {
            Cell a=chain.get(i-1),b=chain.get(i);
            Facing dir=b.x()>a.x()?Facing.EAST:b.x()<a.x()?Facing.WEST:b.z()>a.z()?Facing.SOUTH:Facing.NORTH;
            assertTrue(ports(tiles.get(a)).contains(dir)&&ports(tiles.get(b)).contains(opposite(dir)),
                "Disconnected texture edge "+a+" "+tiles.get(a)+" -> "+b+" "+tiles.get(b));
        }
    }
    private static Map<Cell,Tile> plan(List<Cell> chain,int state) {
        Map<Cell,Voxel> voxels=new HashMap<>();
        for(int i=0;i<chain.size();i++)voxels.put(chain.get(i),new Voxel(state,0,1,0,i,i,0,0));
        var trace=new ArrayList<>(chain);
        if(chain.size()>3 && RoadConnections.direction(chain.getLast(),chain.getFirst())!=null)trace.add(chain.getFirst());
        return select(voxels,new LoftTemplate(1,1,1,new int[]{state}),MARKERS,new HeightProfile(),false,
            List.of(new LineRun(state,0,0,trace)));
    }
    @Test void twoStepTurnFollowedByStraightDoesNotForceAWrongSecondCorner() {
        var chain=List.of(new Cell(0,0,0),new Cell(1,0,0),new Cell(1,0,1),new Cell(1,0,2));
        connected(chain,plan(chain,2));
    }
    @Test void everyCombinationOfMonotoneStairLengthsConnectsInAllQuadrants() {
        for(int sx:new int[]{-1,1})for(int sz:new int[]{-1,1})
            for(int a=1;a<=5;a++)for(int b=1;b<=5;b++)for(int state=2;state<=4;state++) {
                List<Cell> chain=new ArrayList<>();int x=0,z=0;chain.add(new Cell(x,0,z));
                for(int j=0;j<5;j++) {
                    for(int i=0;i<a;i++)chain.add(new Cell(x+=sx,0,z));
                    for(int i=0;i<b;i++)chain.add(new Cell(x,0,z+=sz));
                }
                connected(chain,plan(chain,state));
            }
    }
    @Test void closedLoopChecksBothEdgesAtTheSeam() {
        var chain=List.of(new Cell(0,0,0),new Cell(1,0,0),new Cell(2,0,0),new Cell(2,0,1),
            new Cell(2,0,2),new Cell(1,0,2),new Cell(0,0,2),new Cell(0,0,1));
        var closed=new ArrayList<>(chain);closed.add(chain.getFirst());
        connected(closed,plan(chain,2));
    }
    private static int components(Map<Cell,Tile> tiles,Kind kind) {
        Set<Cell> remaining=new HashSet<>();tiles.forEach((c,t)->{if(t.kind()==kind)remaining.add(c);});
        int count=0;
        while(!remaining.isEmpty()) {
            count++;Cell seed=remaining.iterator().next();remaining.remove(seed);
            ArrayDeque<Cell> queue=new ArrayDeque<>();queue.add(seed);
            while(!queue.isEmpty()) {
                Cell c=queue.remove();
                for(Facing f:ports(tiles.get(c)))for(int dy=-1;dy<=1;dy++) {
                    Cell next=new Cell(c.x()+f.dx,c.y()+dy,c.z()+f.dz);Tile t=tiles.get(next);
                    if(t!=null && t.kind()==kind && ports(t).contains(opposite(f)) && remaining.remove(next))queue.add(next);
                }
            }
        }
        return count;
    }
    @Test void generatedOffsetLinesAtEveryHeadingAndOnSlopesAreVisuallyConnected() {
        int[] data={1,2,1,1,3,1,1,4,1};var template=new LoftTemplate(9,1,1,data);
        for(int degrees=0;degrees<360;degrees+=5)for(int rise:new int[]{0,6,-6}) {
            double yaw=Math.toRadians(degrees),length=Math.sqrt(48*48+rise*rise);
            Point a=new Point(-40.5,-12.5,-71.5),b=new Point(a.x()+48*Math.sin(yaw),a.y()+rise,a.z()+48*Math.cos(yaw));
            var engine=new ConnectedLoft(template,100_000,Set.of(2,3,4));
            engine.segment(new Frame(0,a,yaw),new Frame(length,b,yaw));
            var tiles=select(engine.finish().voxels(),template,MARKERS,engine.heights(),true,engine.finish().lineRuns());
            for(Kind kind:List.of(Kind.WHITE,Kind.YELLOW,Kind.DOUBLE_YELLOW))
                assertEquals(1,components(tiles,kind),"Heading "+degrees+" rise "+rise+" "+kind);
        }
    }
    @Test void generatedSCurvesAndClosedCurvesConnectEveryLane() {
        int[] data={1,2,1,1,3,1,1,4,1};var template=new LoftTemplate(9,1,1,data);
        for(boolean loop:new boolean[]{false,true}) {
            var engine=new ConnectedLoft(template,100_000,Set.of(2,3,4));Frame previous=null;double station=0;
            for(int i=0;i<=512;i++) {
                double t=i/512.0;
                Point p=loop?new Point(.5-28*Math.cos(t*2*Math.PI),.5,.5+28*Math.sin(t*2*Math.PI))
                    :new Point(.5+15*Math.sin(t*2*Math.PI),.5+t*8,.5+t*100);
                double yaw=loop?t*2*Math.PI:Math.atan2(30*Math.PI*Math.cos(t*2*Math.PI),100);
                if(previous!=null) {Point q=previous.center();station+=Math.sqrt(Math.pow(p.x()-q.x(),2)+Math.pow(p.y()-q.y(),2)+Math.pow(p.z()-q.z(),2));}
                Frame next=new Frame(station,p,yaw);if(previous!=null)engine.segment(previous,next);previous=next;
            }
            var tiles=select(engine.finish().voxels(),template,MARKERS,engine.heights(),true,engine.finish().lineRuns());
            for(Kind kind:List.of(Kind.WHITE,Kind.YELLOW,Kind.DOUBLE_YELLOW))
                assertEquals(1,components(tiles,kind),"Loop "+loop+" "+kind);
        }
    }
    @Test void repairChecksBothSidesKeepsHalvesAndIsIdempotent() {
        var chain=List.of(new Cell(0,0,0),new Cell(1,0,0),new Cell(1,1,1),new Cell(1,1,2));
        Map<Cell,Tile> damaged=new HashMap<>();
        for(Cell c:chain)damaged.put(c,new Tile(Kind.YELLOW,true,Facing.SOUTH,c.y()==1));
        assertTrue(RoadConnections.repair(chain,false,damaged)>0);connected(chain,damaged);
        assertEquals(0,RoadConnections.repair(chain,false,damaged));
        for(Cell c:chain)assertEquals(c.y()==1,damaged.get(c).half());
    }
    @Test void sameColorLanesKeepTheirOwnPathsAndDoNotBridgeTemplateDashes() {
        int w=9,h=6,d=8;int[] data=new int[w*h*d];
        for(int z=0;z<d;z++)for(int x=0;x<w;x++)data[z*w*h+x]=(x==1||x==7||x==4&&z<3)?2:1;
        for(int y=1;y<h;y++)data[y*w]=9;
        var template=new LoftTemplate(w,h,d,data);
        var engine=new ConnectedLoft(template,100_000,Set.of(2),MARKERS.keySet());
        Point a=new Point(.5,.5,.5);double yaw=Math.toRadians(23);
        Point b=new Point(.5+64*Math.sin(yaw),.5,.5+64*Math.cos(yaw));
        for(int i=0;i<1024;i++)engine.segment(new Frame(i/16.0,a.lerp(b,i/1024.0),yaw),
            new Frame((i+1)/16.0,a.lerp(b,(i+1)/1024.0),yaw));
        var result=engine.finish();
        var tiles=select(result.voxels(),template,MARKERS,engine.heights(),false,result.lineRuns());
        assertEquals(11,result.lineRuns().size(),"Two continuous lanes and nine separate dashes");
        assertEquals(11,components(tiles,Kind.WHITE));
        for(var e:result.voxels().entrySet())if(e.getValue().state()==9)assertFalse(tiles.containsKey(e.getKey()));
    }
    @Test void materialConflictCannotSilentlyCommitASeveredLine() {
        Cell a=new Cell(0,0,0),b=new Cell(1,0,0),c=new Cell(2,0,0);
        Map<Cell,Voxel> voxels=new HashMap<>();
        voxels.put(a,new Voxel(2,0,1,0,0,0,0,0));
        voxels.put(b,new Voxel(9,0,1,0,1,1,0,0));
        voxels.put(c,new Voxel(2,0,1,0,2,2,0,0));
        var run=new LineRun(2,0,0,List.of(a,b,c));
        assertThrows(IllegalStateException.class,()->select(voxels,new LoftTemplate(1,1,1,new int[]{2}),
            MARKERS,new HeightProfile(),false,List.of(run)));
        assertEquals(9,voxels.get(b).state(),"Do not bulldoze a conflicting non-road object");
    }
}
