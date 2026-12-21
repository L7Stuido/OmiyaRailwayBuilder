package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailMapGeometry.*;
import cn.axiomroads.loft.core.RailPath.V;
import org.junit.jupiter.api.Test;
import java.util.*;
import static cn.axiomroads.loft.core.RailMapGeometry.dragStraightMask;
import static org.junit.jupiter.api.Assertions.*;

class RailMapGeometryTest {
    @Test void transverseDragReleasesOnlyTheBentPartsOfALockedRun(){
        var points=List.of(new V(0,64,0),new V(0,64,96),new V(0,64,192),new V(0,64,288),new V(0,64,384));
        var east=new V(1,0,0);
        assertEquals(0b1001,dragStraightMask(points,15,Set.of(2),east));
        assertEquals(0b1010,dragStraightMask(points,15,Set.of(1,2),east));
        assertEquals(0b1110,dragStraightMask(points,15,Set.of(0),east));
        assertEquals(15,dragStraightMask(points,15,Set.of(1),new V(0,0,3)));
        assertEquals(15,dragStraightMask(points,15,Set.of(0,1,2,3,4),east));
        assertEquals(1,dragStraightMask(points,1,Set.of(1),east));
    }
    @Test void axisComesFromRunEndsEvenWithARoundedInteriorPoint(){
        var points=List.of(new V(0,64,0),new V(49,64,96),new V(96,64,192));
        assertEquals(3,dragStraightMask(points,3,Set.of(1),new V(1,0,2)));
        assertEquals(0,dragStraightMask(points,3,Set.of(1),new V(.25,0,0)));
        var eastWest=List.of(new V(0,64,0),new V(96,64,0),new V(192,64,0));
        assertEquals(0,dragStraightMask(eastWest,3,Set.of(1),new V(0,0,1)));
        assertEquals(3,dragStraightMask(eastWest,3,Set.of(1),new V(-4,0,0)));
    }
    @Test void projectionAndCursorAnchoredZoomWorkAcrossNegativeCoordinates() {
        for(double scale:new double[]{.02,.1,1,4,16}) {
            var v=new View(-8921.25,1301.75,scale);var w=v.world(31,217,780,420);var p=v.screen(w.x(),w.z(),780,420);
            assertEquals(31,p.x(),1e-8);assertEquals(217,p.z(),1e-8);
            var after=v.zoom(2,31,217,780,420).world(31,217,780,420);
            assertEquals(w.x(),after.x(),1e-8);assertEquals(w.z(),after.z(),1e-8);
            var moved=v.pan(8,-6).screen(w.x(),w.z(),780,420);assertEquals(39,moved.x(),1e-8);assertEquals(211,moved.z(),1e-8);
        }
    }
    @Test void visibleTilesCoverViewportWithBoundedWorkAtAllScales() {
        for(double scale:new double[]{.02,.05,.125,.5,1,2,8,16}) {
            var v=new View(-12,-63,scale);var tiles=v.visible(900,600);assertTrue(tiles.size()<=64);
            for(var p:List.of(v.world(0,0,900,600),v.world(899,599,900,600),new Point(v.x(),v.z())))assertTrue(tiles.stream().anyMatch(k->p.x()>=k.originX()&&p.x()<=k.originX()+k.span()&&p.z()>=k.originZ()&&p.z()<=k.originZ()+k.span()));
        }
        assertThrows(IllegalArgumentException.class,()->new View(Double.NaN,0,1));
        assertThrows(IllegalArgumentException.class,()->new Key(Integer.MAX_VALUE,0,64));
        assertThrows(IllegalArgumentException.class,()->new Key(0,0,3));
        for(int sign:new int[]{-1,1})for(double scale:new double[]{.02,1,16}) {
            var edge=new View(sign*30_000_000,sign*30_000_000,scale).pan(-sign*1e8,-sign*1e8);
            assertEquals(sign*30_000_000,edge.x());
            var tiles=edge.visible(900,600);assertFalse(tiles.isEmpty());assertTrue(tiles.size()<=64);
            assertTrue(tiles.stream().anyMatch(k->edge.x()>=k.originX()&&edge.x()<=k.originX()+k.span()&&edge.z()>=k.originZ()&&edge.z()<=k.originZ()+k.span()));
        }
    }
    @Test void planarContoursHaveCorrectElevationAndMeetAtTileEdges() {
        short[] west=new short[1089],east=new short[1089];
        for(int z=0;z<33;z++)for(int x=0;x<33;x++){west[z*33+x]=(short)(x*4+z*4-80);east[z*33+x]=(short)((x+32)*4+z*4-80);}
        var a=RailMapGeometry.contours(west,4,10);var b=RailMapGeometry.contours(east,4,10);assertFalse(a.isEmpty());
        for(var l:a){assertEquals(l.height(),l.x1()+l.z1()-80,1e-9);assertEquals(l.height(),l.x2()+l.z2()-80,1e-9);}
        Set<String> ends=new TreeSet<>(),starts=new TreeSet<>();
        for(var l:a){if(l.x1()==128)ends.add(l.height()+":"+l.z1());if(l.x2()==128)ends.add(l.height()+":"+l.z2());}
        for(var l:b){if(l.x1()==0)starts.add(l.height()+":"+l.z1());if(l.x2()==0)starts.add(l.height()+":"+l.z2());}
        assertEquals(ends,starts);assertFalse(ends.isEmpty());
    }
    @Test void unknownCellsDoNotInventContoursAndFlatPlateausStayEmpty() {
        short[] heights=new short[1089];Arrays.fill(heights,(short)64);assertTrue(RailMapGeometry.contours(heights,1,2).isEmpty());
        Arrays.fill(heights,RailMapGeometry.UNKNOWN);heights[0]=0;heights[1]=100;heights[33]=0;
        assertTrue(RailMapGeometry.contours(heights,1,5).isEmpty());
    }
    @Test void saddlePairsStayInsideTheirCellAndExtremeReliefIsBounded() {
        short[] h=new short[1089];Arrays.fill(h,RailMapGeometry.UNKNOWN);h[0]=10;h[1]=0;h[34]=10;h[33]=0;
        var ls=RailMapGeometry.contours(h,1,5).stream().filter(l->l.height()==5).toList();assertEquals(2,ls.size());
        for(var l:ls){assertTrue(l.x1()>=0&&l.x1()<=1&&l.z1()>=0&&l.z1()<=1);assertEquals(.5,Math.hypot(l.x1()-l.x2(),l.z1()-l.z2())/Math.sqrt(2),1e-9);}
        for(int i=0;i<h.length;i++)h[i]=(short)(i%2==0?-64:320);assertTrue(RailMapGeometry.contours(h,64,1).size()<=32768);
    }
}
