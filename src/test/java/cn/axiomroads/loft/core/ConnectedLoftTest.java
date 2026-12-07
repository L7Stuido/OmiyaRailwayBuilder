package cn.axiomroads.loft.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
import cn.axiomroads.loft.core.GridLine.Cell;
import cn.axiomroads.loft.core.GridLine.Point;

class ConnectedLoftTest {
    private static ConnectedLoft.Result run(int w, int h, int d, int[] data, Point from, Point to) {
        var engine = new ConnectedLoft(new LoftTemplate(w,h,d,data), 200_000);
        double dx=to.x()-from.x(), dy=to.y()-from.y(), dz=to.z()-from.z();
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz), yaw=Math.atan2(dx,dz);
        engine.segment(new ConnectedLoft.Frame(0,from,yaw),new ConnectedLoft.Frame(length,to,yaw));
        return engine.finish();
    }
    private static Set<Cell> material(ConnectedLoft.Result result,int state) {
        Set<Cell> cells=new HashSet<>();
        result.voxels().forEach((c,v)->{if(v.state()==state)cells.add(c);});
        return cells;
    }
    private static List<Set<Cell>> components(Set<Cell> cells) {
        Set<Cell> remaining=new HashSet<>(cells); List<Set<Cell>> result=new ArrayList<>();
        while(!remaining.isEmpty()) {
            Cell seed=remaining.iterator().next(); remaining.remove(seed);
            Set<Cell> component=new HashSet<>(); ArrayDeque<Cell> queue=new ArrayDeque<>(); queue.add(seed);
            while(!queue.isEmpty()) {
                Cell c=queue.remove(); component.add(c);
                for(Cell n:List.of(new Cell(c.x()+1,c.y(),c.z()),new Cell(c.x()-1,c.y(),c.z()),
                    new Cell(c.x(),c.y()+1,c.z()),new Cell(c.x(),c.y()-1,c.z()),
                    new Cell(c.x(),c.y(),c.z()+1),new Cell(c.x(),c.y(),c.z()-1)))
                    if(remaining.remove(n))queue.add(n);
            }
            result.add(component);
        }
        return result;
    }
    @Test void cornerTraversalIsMinimalFaceConnectedAndReversible() {
        List<Cell> forward=new ArrayList<>(),reverse=new ArrayList<>();
        Point a=new Point(.5,.5,.5), b=new Point(12.5,.5,12.5);
        GridLine.trace(a,b,forward::add); GridLine.trace(b,a,reverse::add);
        assertEquals(25,forward.size()); assertEquals(forward,reverse);
        assertEquals(1,components(new HashSet<>(forward)).size());
    }
    @Test void traversalHandlesNegativeCoordinatesExactBoundariesAndZeroLengths() {
        Random random=new Random(92234);
        for(int n=0;n<300;n++) {
            Point a=new Point(random.nextInt(31)-15,random.nextInt(31)-15,random.nextInt(31)-15);
            Point b=n%10==0?a:new Point(random.nextInt(31)-15,random.nextInt(31)-15,random.nextInt(31)-15);
            List<Cell> cells=new ArrayList<>(),reverse=new ArrayList<>();
            GridLine.trace(a,b,cells::add); GridLine.trace(b,a,reverse::add);
            assertEquals(reverse,cells);
            int expected=(int)(Math.abs(a.x()-b.x())+Math.abs(a.y()-b.y())+Math.abs(a.z()-b.z()))+1;
            assertEquals(expected,cells.size()); assertEquals(1,components(new HashSet<>(cells)).size());
        }
    }
    @Test void whiteStripeStaysConnectedInsideBlackRoadAt45Degrees() {
        int[] data={1,1,1,1,2,1,1,1,1};
        var result=run(9,1,1,data,new Point(.5,.5,.5),new Point(12.5,.5,12.5));
        Set<Cell> white=material(result,2);
        assertEquals(25,white.size(),"No global supercover thickening");
        assertEquals(1,components(white).size(),"Background must not win the stripe's connector cells");
        assertEquals(1,components(result.voxels().keySet()).size());
    }
    @Test void solidRoadHasNoInteriorHoles() {
        int[] data=new int[17];Arrays.fill(data,1);
        var result=run(17,1,1,data,new Point(.5,.5,.5),new Point(24.5,.5,12.5));
        Map<Integer,Set<Integer>> rows=new HashMap<>();
        result.voxels().keySet().forEach(c->rows.computeIfAbsent(c.z(),z->new HashSet<>()).add(c.x()));
        rows.values().forEach(xs->assertEquals(Collections.max(xs)-Collections.min(xs)+1,xs.size()));
    }
    @Test void all17PeriodicPolesSurviveWithTheirEntireVerticalColumns() {
        int height=10;int[] data=new int[height*4];Arrays.fill(data,0,height,2);
        double delta=64/Math.sqrt(2);
        var result=run(1,height,4,data,new Point(.5,.5,.5),new Point(.5+delta,.5,.5+delta));
        var poles=components(material(result,2));assertEquals(17,poles.size());
        for(var pole:poles) {
            assertEquals(10,pole.stream().map(Cell::y).distinct().count());
            long columns=pole.stream().map(c->c.x()+","+c.z()).distinct().count();
            assertEquals(1,columns,"A one-slice pole must have exactly one XZ anchor");
            assertEquals(columns*height,pole.size());
        }
    }
    @Test void cardinalOneMetrePolesStayExactlyOneColumnWide() {
        int h=8;int[] data=new int[h*4];Arrays.fill(data,0,h,2);
        for(Point end:List.of(new Point(.5,.5,64.5),new Point(.5,.5,-63.5),
            new Point(64.5,.5,.5),new Point(-63.5,.5,.5))) {
            var poles=components(material(run(1,h,4,data,new Point(.5,.5,.5),end),2));
            assertEquals(17,poles.size());
            for(var pole:poles)assertEquals(h,pole.size(),"Cardinal pole unexpectedly widened");
        }
    }
    @Test void oneSliceLampsKeepOnePoleAndOneCrossSectionAtEveryHeading() {
        int w=5,h=8,d=8;int[] data=new int[w*h*d];
        for(int y=0;y<h-1;y++)data[y*w]=3;
        for(int x=0;x<w;x++)data[(h-1)*w+x]=4;
        Point start=new Point(-40.37,7.25,-81.63);
        for(int degrees=0;degrees<360;degrees+=5) {
            double yaw=Math.toRadians(degrees);
            Point end=new Point(start.x()+64*Math.sin(yaw),start.y(),start.z()+64*Math.cos(yaw));
            var result=run(w,h,d,data,start,end);
            var poles=components(material(result,3));
            assertEquals(9,poles.size(),"Heading "+degrees);
            for(var pole:poles) {
                assertEquals(h-1,pole.size(),"Duplicated pole at heading "+degrees);
                assertEquals(1,pole.stream().map(c->c.x()+","+c.z()).distinct().count());
            }
            Set<Cell> expectedHeads=new HashSet<>();
            for(int station=0;station<=64;station+=d) {
                var frame=new ConnectedLoft.Frame(station,start.lerp(end,station/64.0),yaw);
                GridLine.trace(frame.at(-2,h-1),frame.at(2,h-1),expectedHeads::add);
            }
            assertEquals(expectedHeads,material(result,4),"Lamp arm was swept along path at "+degrees);
        }
    }
    @Test void periodicLampArmsRemainAttachedToTheirPoles() {
        int w=5,h=8,d=8;int[] data=new int[w*h*d];
        for(int y=0;y<h;y++)data[y*w]=3;
        for(int x=0;x<w;x++)data[(h-1)*w+x]=3;
        double delta=64/Math.sqrt(2);
        var result=run(w,h,d,data,new Point(.5,.5,.5),new Point(.5+delta,.5,.5+delta));
        var lamps=components(material(result,3));assertEquals(9,lamps.size());
        for(var lamp:lamps) {
            assertEquals(h,lamp.stream().map(Cell::y).distinct().count());
            assertTrue(lamp.stream().filter(c->c.y()==h-1).count()>=w);
        }
    }
    @Test void ascendingAndDescendingThinRailsStayFaceConnected() {
        for(int rise:new int[]{8,-8}) {
            var result=run(1,1,1,new int[]{1},new Point(-8.5,16.5,-8.5),new Point(16.5,16.5+rise,16.5));
            assertEquals(1,components(result.voxels().keySet()).size());
            assertTrue(result.voxels().containsKey(new Cell(-9,16,-9)));
            assertTrue(result.voxels().containsKey(new Cell(16,16+rise,16)));
        }
    }
    @Test void splittingAPathDoesNotResetClipboardPhase() {
        int[] data={1,0,0,0};
        var template=new LoftTemplate(1,1,4,data);var engine=new ConnectedLoft(template,1000);
        Point a=new Point(.5,.5,.5), b=new Point(.5,.5,40.5);
        engine.segment(new ConnectedLoft.Frame(0,a,0),new ConnectedLoft.Frame(13.3,a.lerp(b,13.3/40),0));
        engine.segment(new ConnectedLoft.Frame(13.3,a.lerp(b,13.3/40),0),new ConnectedLoft.Frame(40,b,0));
        assertEquals(run(1,1,4,data,a,b).voxels().keySet(),engine.finish().voxels().keySet());
    }
    @Test void denseSamplingDoesNotChangePhaseOrAddAnExtraElbow() {
        var engine=new ConnectedLoft(new LoftTemplate(1,1,1,new int[]{1}),1000);
        Point a=new Point(.5,.5,.5),b=new Point(12.5,.5,12.5);
        double len=Math.sqrt(288);
        for(int i=0;i<1024;i++)engine.segment(new ConnectedLoft.Frame(len*i/1024,a.lerp(b,(double)i/1024),Math.PI/4),
            new ConnectedLoft.Frame(len*(i+1)/1024,a.lerp(b,(double)(i+1)/1024),Math.PI/4));
        assertEquals(25,engine.finish().voxels().size());
    }
    @Test void explicitClearRemainsDifferentFromAbsentAir() {
        var result=run(2,1,1,new int[]{0,-1},new Point(.5,.5,.5),new Point(.5,.5,8.5));
        assertFalse(result.voxels().isEmpty());assertTrue(result.voxels().values().stream().allMatch(v->v.state()==-1));
    }
    @Test void oversizedGenerationFailsInsteadOfReturningAPartialPlacement() {
        var engine=new ConnectedLoft(new LoftTemplate(1,1,1,new int[]{1}),2);
        assertThrows(IllegalStateException.class,()->engine.segment(new ConnectedLoft.Frame(0,new Point(.5,.5,.5),0),
            new ConnectedLoft.Frame(10,new Point(.5,.5,10.5),0)));
    }
    @Test void stripeIsConnectedAcrossObliqueAnglesAndNegativeWorldCoordinates() {
        int[] data={1,1,1,1,2,1,1,1,1};
        for(int degrees=0;degrees<360;degrees+=5) {
            double a=Math.toRadians(degrees);
            var result=run(9,1,1,data,new Point(-100.5,20.5,-101.5),
                new Point(-100.5+40*Math.sin(a),20.5,-101.5+40*Math.cos(a)));
            assertEquals(1,components(material(result,2)).size(),"Angle "+degrees);
        }
    }
    @Test void curvedRoadProtectsStripeAndKeepsDenseSurfaceFilled() {
        int[] data=new int[17];Arrays.fill(data,1);data[8]=2;
        var engine=new ConnectedLoft(new LoftTemplate(17,1,1,data),200_000);
        double radius=32;
        for(int i=0;i<128;i++) {
            double a=(Math.PI/2)*i/128,b=(Math.PI/2)*(i+1)/128;
            engine.segment(new ConnectedLoft.Frame(radius*a,new Point(.5+radius*(1-Math.cos(a)),.5,.5+radius*Math.sin(a)),a),
                new ConnectedLoft.Frame(radius*b,new Point(.5+radius*(1-Math.cos(b)),.5,.5+radius*Math.sin(b)),b));
        }
        var result=engine.finish();assertEquals(1,components(material(result,2)).size());
        // Every analytic interior point lies in the generated road.
        for(int x=-8;x<=40;x++)for(int z=0;z<=40;z++) {
            double dx=x-32,dz=z,dist=Math.sqrt(dx*dx+dz*dz);
            if(dx<=0&&dist>26&&dist<38)
                assertTrue(result.voxels().containsKey(new Cell(x,0,z)),"Hole at "+x+","+z);
        }
    }
    @Test void closedLoopStripeHasNoSeamGap() {
        int[] data={1,1,2,1,1};
        var engine=new ConnectedLoft(new LoftTemplate(5,1,1,data),200_000);
        double r=20;
        for(int i=0;i<256;i++) {
            double a=2*Math.PI*i/256,b=2*Math.PI*(i+1)/256;
            engine.segment(new ConnectedLoft.Frame(r*a,new Point(.5-r*Math.cos(a),.5,.5+r*Math.sin(a)),a),
                new ConnectedLoft.Frame(r*b,new Point(.5-r*Math.cos(b),.5,.5+r*Math.sin(b)),b));
        }
        assertEquals(1,components(material(engine.finish(),2)).size());
    }
    @Test void periodicMaterialRunAcrossTemplateSeamIsClassifiedCorrectly() {
        var template=new LoftTemplate(5,1,4,new int[]{1,1,1,1,1, 1,1,1,1,1, 0,0,0,0,0, 1,1,1,1,1});
        assertEquals(3,template.priority(2,0,0));
        assertEquals(3,template.priority(2,0,3));
        assertEquals(5,new LoftTemplate(5,1,1,new int[]{1,1,1,1,1}).priority(2,0,0));
    }
    @Test void sparseHugeEmptyBoundsDoNotAllocateClipboardVolume() {
        var cell=new Cell(1_000_000,300,0);
        var template=new LoftTemplate(2_000_001,5000,400,Map.of(cell,7),0);
        var loft=new ConnectedLoft(template,1000);
        loft.segment(new ConnectedLoft.Frame(0,new Point(.5,.5,.5),0),new ConnectedLoft.Frame(2,new Point(.5,.5,2.5),0));
        assertEquals(1,loft.finish().voxels().size());
        assertEquals(7,loft.finish().voxels().get(new Cell(0,300,0)).state());
    }
    @Test void giantImplicitAirMaskFailsBeforeIterationOrAllocation() {
        var loft=new ConnectedLoft(new LoftTemplate(Integer.MAX_VALUE,5000,1,Map.of(),-1),1000,true);
        assertThrows(IllegalStateException.class,()->loft.segment(new ConnectedLoft.Frame(0,new Point(.5,.5,.5),0),new ConnectedLoft.Frame(1,new Point(.5,.5,1.5),0)));
    }
    @Test void roadWithPolesAndArmsProducesAnInspectableFixture() throws Exception {
        int w=17,h=9,d=12;int[] data=new int[w*h*d];
        for(int z=0;z<d;z++) {
            for(int x=0;x<w;x++)data[(z*h)*w+x]=x==8?2:1;
            if(z<5)data[(z*h)*w+4]=4;
        }
        for(int y=1;y<h;y++)data[y*w+1]=3;
        for(int x=1;x<=4;x++)data[(h-1)*w+x]=3;
        long start=System.nanoTime();
        var result=run(w,h,d,data,new Point(.5,.5,.5),new Point(64.5,.5,64.5));
        long elapsed=(System.nanoTime()-start)/1_000_000;
        assertEquals(1,components(material(result,2)).size());
        assertEquals(8,components(material(result,3)).size());
        System.out.println("17x9x12 clipboard / 90.5m diagonal: "+result.voxels().size()+" blocks, "+elapsed+" ms");
        String output=System.getProperty("loft.fixtureDir");
        if(output!=null) {
            Path dir=Path.of(output);Files.createDirectories(dir);
            List<String> rows=new ArrayList<>();rows.add("x,y,z,state");
            result.voxels().entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<Cell,ConnectedLoft.Voxel> e)->e.getKey().y())
                .thenComparingInt(e->e.getKey().z()).thenComparingInt(e->e.getKey().x()))
                .forEach(e->rows.add(e.getKey().x()+","+e.getKey().y()+","+e.getKey().z()+","+e.getValue().state()));
            Files.write(dir.resolve("diagonal-road.csv"),rows);
        }
    }
}
