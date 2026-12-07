package cn.axiomroads.loft.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
import static cn.axiomroads.loft.core.RoadPlan.*;
import cn.axiomroads.loft.core.GridLine.*;
import cn.axiomroads.loft.core.ConnectedLoft.*;

class RoadPlanTest {
    private static final Map<Integer,Kind> MARKERS=Map.of(1,Kind.ASPHALT,2,Kind.WHITE,3,Kind.YELLOW,4,Kind.DOUBLE_YELLOW);
    private record Fixture(LoftTemplate template,ConnectedLoft engine) {
        Map<Cell,Tile> roads(boolean halves) {var result=engine.finish();return select(result.voxels(),template,MARKERS,engine.heights(),halves,result.lineRuns());}
    }
    private static Fixture line(int w,int h,int d,int[] data,Point a,Point b) {
        LoftTemplate template=new LoftTemplate(w,h,d,data);
        var engine=new ConnectedLoft(template,200_000,Set.of(2,3,4),MARKERS.keySet());
        double dx=b.x()-a.x(),dy=b.y()-a.y(),dz=b.z()-a.z();
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz),yaw=Math.atan2(dx,dz);
        for(int i=0;i<256;i++)engine.segment(new Frame(length*i/256,a.lerp(b,i/256.0),yaw),
            new Frame(length*(i+1)/256,a.lerp(b,(i+1)/256.0),yaw));
        return new Fixture(template,engine);
    }
    @Test void allEightPairedTurnsMatchUserSuppliedFacings() {
        String[][] cases={{"NORTH","EAST","WEST","EAST"},{"EAST","NORTH","EAST","WEST"},
            {"EAST","SOUTH","NORTH","SOUTH"},{"SOUTH","EAST","SOUTH","NORTH"},
            {"NORTH","WEST","NORTH","SOUTH"},{"WEST","SOUTH","WEST","EAST"},
            {"WEST","NORTH","SOUTH","NORTH"},{"SOUTH","WEST","EAST","WEST"}};
        for(String[] c:cases)assertEquals(new Pair(Facing.valueOf(c[2]),Facing.valueOf(c[3])),corner(Facing.valueOf(c[0]),Facing.valueOf(c[1])));
        assertNull(corner(Facing.NORTH,Facing.NORTH));assertNull(corner(Facing.EAST,Facing.WEST));
    }
    @Test void diagonalUsesAlternatingCornerPairsInsteadOfFacingOnlyStraightBlocks() {
        var f=line(1,1,1,new int[]{2},new Point(.5,.5,.5),new Point(12.5,.5,12.5));
        var roads=f.roads(true);assertEquals(25,roads.size());
        assertEquals(23,roads.values().stream().filter(Tile::corner).count());
        for(int i=0;i<12;i++) {
            assertEquals(new Tile(Kind.WHITE,true,Facing.NORTH,false),roads.get(new Cell(i+1,0,i)));
            if(i<11)assertEquals(new Tile(Kind.WHITE,true,Facing.SOUTH,false),roads.get(new Cell(i+1,0,i+1)));
        }
        assertEquals(new Tile(Kind.WHITE,false,Facing.NORTH,false),roads.get(new Cell(12,0,12)));
    }
    @Test void selectionIsStableWhenDrawingDirectionIsReversedAtAllHeadings() {
        Point a=new Point(-40.5,-8.5,-71.5);
        for(int degrees=0;degrees<360;degrees+=5) {
            double yaw=Math.toRadians(degrees);Point b=new Point(a.x()+32*Math.sin(yaw),a.y(),a.z()+32*Math.cos(yaw));
            var forward=line(1,1,1,new int[]{3},a,b).roads(true);
            var reverse=line(1,1,1,new int[]{3},b,a).roads(true);
            assertEquals(forward,reverse,"Heading "+degrees);
        }
    }
    @Test void conversionPreservesGapsOtherMaterialsAndSeparatesNearbyLanes() {
        int w=7,d=8;int[] data=new int[w*d];
        for(int z=0;z<d;z++)for(int x=0;x<w;x++)data[z*w+x]=x==0?9:x==2?2:x==4&&z<3?2:1;
        var f=line(w,1,d,data,new Point(.5,.5,.5),new Point(20.5,.5,40.5));
        var source=f.engine.finish().voxels();var before=Map.copyOf(source);var roads=f.roads(false);
        assertEquals(before,source,"Conversion must not mutate sampler results");
        for(var e:source.entrySet()) {
            Tile tile=roads.get(e.getKey());
            if(e.getValue().state()==9)assertNull(tile);
            else assertEquals(MARKERS.get(e.getValue().state()),tile.kind(),"Air/dash must not become a line");
        }
        assertEquals(source.values().stream().filter(v->v.state()!=9).count(),roads.size());
    }
    @Test void asphaltAndAllLineTypesShareSlopeHalfBoundariesInBothDirections() {
        int[] data={1,2,1,3,1,4,1};
        for(int rise:new int[]{8,-8}) {
            var f=line(7,1,1,data,new Point(.5,-16.5,.5),new Point(.5,-16.5+rise,64.5));
            var roads=f.roads(true);
            assertTrue(roads.values().stream().anyMatch(Tile::half));
            assertTrue(roads.values().stream().anyMatch(t->!t.half()));
            for(var e:roads.entrySet()) {
                Cell c=e.getKey();
                Tile reference=roads.get(new Cell(0,c.y(),c.z()));
                assertNotNull(reference);
                assertEquals(reference.half(),e.getValue().half(),"Mismatched boundary "+c);
                Tile above=roads.get(new Cell(c.x(),c.y()+1,c.z()));
                if(above!=null) {assertEquals(Kind.ASPHALT,e.getValue().kind());assertFalse(e.getValue().half());}
            }
            assertTrue(f.roads(false).values().stream().noneMatch(Tile::half));
        }
    }
    @Test void buriedMarkersBecomeFullFoundationAndLampBlocksStayUntouched() {
        int[] data={2,1,3, 2,1,3, 9,0,0};
        var f=line(3,3,1,data,new Point(.5,.5,.5),new Point(.5,4.5,32.5));
        var roads=f.roads(true);
        for(var e:f.engine.finish().voxels().entrySet()) {
            if(e.getValue().state()==9)assertFalse(roads.containsKey(e.getKey()));
            else if(e.getValue().sourceY()==0) {
                assertEquals(Kind.ASPHALT,roads.get(e.getKey()).kind());assertFalse(roads.get(e.getKey()).half());
            }
        }
    }
    @Test void closedCurveHasNoUnconvertedSeamOrOddCornerCount() {
        var t=new LoftTemplate(1,1,1,new int[]{2});var engine=new ConnectedLoft(t,200_000,Set.of(2,3,4));
        double r=20;
        for(int i=0;i<256;i++) {
            double a=2*Math.PI*i/256,b=2*Math.PI*(i+1)/256;
            engine.segment(new Frame(r*a,new Point(.5-r*Math.cos(a),.5,.5+r*Math.sin(a)),a),
                new Frame(r*b,new Point(.5-r*Math.cos(b),.5,.5+r*Math.sin(b)),b));
        }
        var roads=select(engine.finish().voxels(),t,MARKERS,engine.heights(),true,engine.finish().lineRuns());
        assertEquals(engine.finish().voxels().keySet(),roads.keySet());
        assertEquals(0,roads.values().stream().filter(Tile::corner).count()%2);
        assertTrue(roads.values().stream().allMatch(tile->tile.kind()==Kind.WHITE&&!tile.half()));
    }
    @Test void exportsConvertedSlopeWithExactBlockIdsAndFacings() throws Exception {
        int[] data={1,2,1,1,3,1,1,4,1};
        var f=line(9,1,1,data,new Point(.5,8.5,.5),new Point(32.5,16.5,64.5));
        var roads=f.roads(true);
        String output=System.getProperty("loft.fixtureDir");if(output==null)return;
        Path dir=Path.of(output);Files.createDirectories(dir);
        List<String> rows=new ArrayList<>();rows.add("x,y,z,block,facing,kind,half");
        roads.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<Cell,Tile> e)->e.getKey().z())
            .thenComparingInt(e->e.getKey().x()).thenComparingInt(e->e.getKey().y())).forEach(e->{
                Cell c=e.getKey();Tile t=e.getValue();rows.add(c.x()+","+c.y()+","+c.z()+","+t.blockId()+","+t.facing().property()+","+t.kind()+","+t.half());
            });
        Files.write(dir.resolve("converted-slope.csv"),rows);
    }
}
