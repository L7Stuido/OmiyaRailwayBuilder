package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailAlignment.*;
import cn.axiomroads.loft.core.RailPath.V;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RailAlignmentTest {
    static final List<V> ORIGIN=List.of(new V(0,64,0),new V(0,64,10));
    static Spec extend(int h,List<Leg> legs,List<Grade> grades){return new Spec(2,List.of(),300,0,h,false,legs,grades,true,20);}
    static Leg straight(double l){return new Leg(false,l,300,0,0);}
    static Leg arc(double r,double a,double t){return new Leg(true,0,r,a,t);}
    @Test void exactCircularRadiiAcrossBothTurnsAndHeadings() {
        for(double r:new double[]{100,150,300,1000,3000})for(int h:new int[]{0,27,64,99,128,201,255})for(int sign:new int[]{-1,1}) {
            var a=new RailAlignment(ORIGIN,extend(h,List.of(arc(r,sign*30,0)),List.of()),0);
            double bearing=h*Math.PI/128;var d=RailAlignment.direction(bearing);
            var center=new V(sign*r*d.z(),64,-sign*r*d.x());
            assertEquals(r*Math.PI/6,a.length(),1e-8);
            for(int i=0;i<=20;i++){double s=a.length()*i/20;assertEquals(r,a.at(s).distance(center),1e-7);assertEquals(sign/r,a.curvature(s),1e-12);}
        }
    }
    @Test void everyRailXInitialDirectionIsAvailable() {
        for(int h=0;h<256;h++) {
            var a=new RailAlignment(ORIGIN,extend(h,List.of(straight(100)),List.of()),12);
            assertEquals(1.2,a.at(100).y()-64,1e-10);assertEquals(100,a.at(100).sub(a.at(0)).horizontal(),1e-8);
            assertEquals(0,RailAlignment.wrap(a.heading(30)-h*Math.PI/128),1e-12);
        }
    }
    @Test void sequentialArcEndHeadingsSnapWithoutChangingRadius() {
        for(int h=0;h<256;h++)for(int sign:new int[]{-1,1}) {
            var spec=new Spec(2,List.of(),300,0,h,true,List.of(arc(150,sign*31,24),straight(40)),List.of(),true,24);
            var a=new RailAlignment(ORIGIN,spec,0);
            double end=a.heading(a.length());assertEquals(Math.rint(end/(Math.PI/128)),end/(Math.PI/128),1e-10);
            assertEquals(sign/150.0,a.curvature(35),1e-12);
            assertEquals(0,RailAlignment.wrap(end-RailAlignment.snapped(h*Math.PI/128+Math.toRadians(sign*31))),1e-12);
        }
    }
    @Test void piUsesFixedRadiiAndReportsShortageWithoutShrinking() {
        var controls=List.of(new V(0,64,0),new V(0,64,300),new V(300,64,300));
        var spec=new Spec(1,List.of(150.0),300,0,0,false,List.of(),List.of(),true,20);
        var a=new RailAlignment(controls,spec,0);
        assertEquals(300+150*Math.PI/2,a.length(),1e-8);assertEquals(0,a.at(a.length()).distance(controls.getLast()),1e-8);
        assertEquals(1.0/150,a.curvature(200),1e-12);
        var bad=new Spec(1,List.of(1000.0),300,0,0,false,List.of(),List.of(),true,20);
        assertTrue(assertThrows(IllegalArgumentException.class,()->new RailAlignment(controls,bad,0)).getMessage().contains("切线不足"));
    }
    @Test void clothoidsAreCurvatureContinuousAndPiEndpointRemainsExact() {
        var spec=new Spec(1,List.of(150.0,300.0),300,30,0,false,List.of(),List.of(),true,20);
        var points=List.of(new V(0,64,0),new V(0,64,500),new V(500,64,500),new V(500,64,1000));
        var a=new RailAlignment(points,spec,0);
        assertEquals(0,a.at(a.length()).distance(points.getLast()),1e-7);
        for(var m:a.marks())if(m.station()>0&&m.station()<a.length()) {
            assertEquals(a.heading(m.station()-1e-5),a.heading(m.station()+1e-5),1e-6);
            assertEquals(a.curvature(m.station()-1e-5),a.curvature(m.station()+1e-5),1e-8);
        }
        for(double s=0;s<a.length();s+=.5)assertTrue(Math.abs(a.cant(s,6)-a.cant(s+.01,6))<.01);
    }
    @Test void verticalParabolasPreserveHeightAndGradeContinuity() {
        var gs=List.of(new Grade(0,10,0),new Grade(200,-20,80),new Grade(500,30,100));
        var a=new RailAlignment(ORIGIN,extend(0,List.of(straight(800)),gs),0);
        assertEquals(10,a.grade(159),1e-10);assertEquals(-5,a.grade(200),1e-10);assertEquals(-20,a.grade(241),1e-10);
        // A centred finite difference crossing a parabola boundary has O(h) truncation error.
        for(double s=1;s<799;s+=.3)assertEquals(a.grade(s)/1000,(a.height(s+.001)-a.height(s-.001))/.002,2e-7);
        assertEquals(69,a.height(800),1e-8);
    }
    @Test void autoCantRaisesOuterRailOnBothTurnsAndReversal() {
        for(int sign:new int[]{-1,1})for(int heading:new int[]{0,64,128,192}) {
            var p=new RailPath(ORIGIN,true,0,extend(heading,List.of(straight(50),arc(150,sign*60,30),straight(50)),List.of()));
            double s=120;var f=p.frame(s,0,0,false,6);var inward=RailAlignment.direction(p.alignment().heading(s)+sign*Math.PI/2);
            assertTrue(f.normal().dot(inward)>0,"normal should point inward");
            var side=f.normal().cross(f.tangent());assertTrue(sign*side.y()<0,"inner edge should be lower");
            assertEquals(0,p.cant(25,6));assertEquals(-sign*6,p.cant(s,6),1e-8);
        }
    }
    @Test void parallelTracksAreConcentricAndHaveIndependentLengthsAndGrades() {
        var p=new RailPath(ORIGIN,true,30,extend(0,List.of(arc(150,60,0)),List.of()));
        var a=p.alignment();assertEquals((150-4)*Math.PI/3,a.offsetLength(4),1e-8);assertEquals((150+4)*Math.PI/3,a.offsetLength(-4),1e-8);
        for(double s=1;s<p.length()-1;s+=2) {
            var f=p.frame(s,4,0,false,0);var c=p.offset(s,4,0);assertEquals(146,Math.hypot(c.x()-150,c.z()),1e-8);
            assertEquals(.03/(1-4.0/150),f.tangent().y()/f.tangent().horizontal(),1e-9);
        }
    }
    @Test void forcedStationsIncludeHorizontalAndVerticalJoins() {
        var p=new RailPath(ORIGIN,true,0,extend(0,List.of(straight(100),arc(300,45,30),straight(150)),List.of(new Grade(0,0,0),new Grade(60,20,20))));
        var stations=p.trackStations();for(var m:p.alignment().marks())assertTrue(stations.stream().anyMatch(s->Math.abs(s-m.station())<1e-8));
        for(int i=1;i<stations.size();i++)assertTrue(stations.get(i)-stations.get(i-1)<=32.000001);
    }
    @Test void rejectsInvalidRadiusProfileAndOverlongTransitions() {
        assertThrows(IllegalArgumentException.class,()->arc(99,30,0));assertThrows(IllegalArgumentException.class,()->arc(3001,30,0));
        assertThrows(IllegalArgumentException.class,()->new RailAlignment(ORIGIN,extend(0,List.of(arc(100,10,80)),List.of()),0));
        assertThrows(IllegalArgumentException.class,()->new RailAlignment(ORIGIN,extend(0,List.of(straight(300)),List.of(new Grade(0,0,0),new Grade(100,20,0))),0));
        assertThrows(IllegalArgumentException.class,()->new RailAlignment(ORIGIN,extend(0,List.of(straight(300)),List.of(new Grade(0,0,0),new Grade(100,20,100),new Grade(160,0,80))),0));
        assertThrows(IllegalArgumentException.class,()->new RailAlignment(ORIGIN,extend(0,List.of(straight(4000),straight(10)),List.of()),0));
    }
}
