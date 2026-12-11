package cn.axiomroads.loft.core;

import org.junit.jupiter.api.Test;
import java.util.List;
import cn.axiomroads.loft.core.RailPath.V;
import static org.junit.jupiter.api.Assertions.*;

class RailPathTest {
    @Test void distantStraightKeepsItsAxisAtTheBridgeBoundary(){
        var start=new V(14583130.5,110.5,11781613.5);
        var end=start.add(new V(0,0,96));
        for(int i=0;i<=768;i++)
            assertEquals(start.x(),start.lerp(end,i/768d).x(),"constant rail axis drifted");
        var path=new RailPath(List.of(start,end),false,0);
        assertEquals(start.add(new V(0,0,32)),path.at(32));
    }
    @Test void shortParallelCrossoverUsesAvailableRadiusInBothDirections(){
        var a=new V(0,64,0);var b=new V(8,64,32);var heading=new V(0,0,1);
        var forward=new RailPath(List.of(a,b),false,0,RailAlignment.Spec.nodes(0),null,heading,heading);
        var back=new RailPath(List.of(b,a),false,0,RailAlignment.Spec.nodes(0),null,heading.mul(-1),heading.mul(-1));
        // Each arc has R=(32²+8²)/(4*8)=34. The default cubic falls below R32 at the ends.
        for(int i=0;i<=32;i++)assertTrue(forward.at(forward.length()*i/32).distance(back.at(back.length()*(32-i)/32))<1e-6);
        var captured=RailCurveSpan.capture(forward,0,forward.length(),a,b);
        var offset=new V(37,0,-19);
        var placed=new RailPath(List.of(a.add(offset),b.add(offset)),false,0,RailAlignment.Spec.nodes(0).withSpans(java.util.Map.of(0,captured)));
        for(int i=0;i<=128;i++)assertTrue(placed.at(placed.length()*i/128).distance(forward.at(forward.length()*i/128).add(offset))<.001);
        assertThrows(IllegalArgumentException.class,()->new RailPath(List.of(a,new V(8,64,24)),false,0,RailAlignment.Spec.nodes(0),null,heading,heading));
    }
    private static RailAlignment.Spec automatic(double ramp) {
        return new RailAlignment.Spec(0,List.of(),300,0,0,false,List.of(),List.of(),true,ramp);
    }
    @Test void drawnNodesStayOnTheRailAndLockedSegmentsRemainStraight() {
        var nodes=List.of(new V(0,64,0),new V(0,64,80),new V(12,64,160));
        var path=new RailPath(nodes,false,0,RailAlignment.Spec.nodes(1));
        assertTrue(path.trackStations().stream().anyMatch(s->path.at(s).distance(nodes.get(1))<1e-8));
        for(int s=0;s<=80;s++)assertEquals(0,path.at(s).x(),1e-8);
        assertEquals(nodes.getLast(),path.at(path.length()));
    }
    @Test void crossoverFollowsBothEndpointTangents() {
        var direction=new V(0,0,1);
        var path=new RailPath(List.of(new V(0,64,0),new V(6,64,96)),false,0,RailAlignment.Spec.nodes(0),null,direction,direction);
        assertEquals(direction,path.frame(0,0,0,false,0).tangent());
        assertEquals(direction,path.frame(path.length(),0,0,false,0).tangent());
        assertEquals(3,path.at(path.length()/2).x(),1e-5);
    }
    @Test void automaticBezierCantUsesRequestedAngleAtEveryRadius() {
        for(double radius:new double[]{100,200,300,1000,3000})for(int sign:new int[]{-1,1})for(double grade:new double[]{-35,0,35}) {
            // Cubic approximation of a 45-degree circle, independent of the path sampler.
            double a=Math.PI/4,k=4.0/3*Math.tan(a/4),x=radius*(1-Math.cos(a)),z=radius*Math.sin(a);
            var points=List.of(new V(0,80,0),new V(0,80,k*radius),new V(sign*(x-k*radius*Math.sin(a)),80,z-k*radius*Math.cos(a)),new V(sign*x,80,z));
            var p=new RailPath(points,true,grade,automatic(24));
            for(double fraction:new double[]{.1,.5,.9})for(boolean snap:new boolean[]{false,true}) {
                var f=p.frame(p.length()*fraction,0,0,snap,15);
                var up=new V(0,1,0).sub(f.tangent().mul(f.tangent().y())).unit();
                double actual=Math.toDegrees(Math.atan2(f.tangent().dot(up.cross(f.normal())),up.dot(f.normal())));
                assertEquals(-sign*15,actual,1e-7,"radius "+radius+", grade "+grade);
            }
        }
    }
    @Test void automaticBezierCantReturnsThroughZeroAtReverseCurve() {
        var points=List.of(new V(0,80,0),new V(0,80,150),new V(100,80,150),new V(100,80,300));
        var p=new RailPath(points,true,0,automatic(24));
        double mid=p.length()/2;
        assertEquals(0,p.cant(mid,15),.01);
        assertEquals(-15,p.cant(mid-30,15),1e-8);assertEquals(15,p.cant(mid+30,15),1e-8);
        for(double s=mid-26;s<mid+26;s+=.05)assertTrue(Math.abs(p.cant(s+.05,15)-p.cant(s,15))<.06,"abrupt reversal at "+s);
        var straight=new RailPath(List.of(new V(0,80,0),new V(0,80,300)),true,0,automatic(24));
        assertEquals(0,straight.cant(150,15));
        var manual=new RailPath(points,true,0);
        assertEquals(-15,manual.cant(mid,-15));assertEquals(15,manual.cant(mid,15));
    }
    @Test void preservesBernsteinEndpointsAndArcLengthOnStraight() {
        var path=new RailPath(List.of(new V(.5,64.5,.5),new V(.5,64.5,64.5)),false,0);
        assertEquals(64,path.length(),1e-8);
        assertEquals(new V(.5,64.5,32.5),path.at(32));
        assertEquals(new V(4.5,64.5,32.5),path.offset(32,4,0));
    }
    @Test void gradeUsesHorizontalMetresAndCantStaysOrthogonal() {
        var path=new RailPath(List.of(new V(0,70,0),new V(0,100,100)),true,35);
        assertEquals(73.5,path.at(path.length()).y(),1e-8);
        var f=path.frame(30,0,0,false,6);
        assertEquals(.035,f.tangent().y()/f.tangent().horizontal(),1e-8);
        assertEquals(0,f.tangent().dot(f.normal()),1e-9);
        assertEquals(1,f.normal().length(),1e-9);
        assertTrue(f.normal().x()<0);
    }
    @Test void preservesReverseDirectionWhenQuantizingFullTurn() {
        var p=new RailPath(List.of(new V(0,64,64),new V(.8,64,0)),false,0);
        var f=p.frame(20,0,0,true,0);
        double theta=Math.atan2(-f.tangent().z(),f.tangent().x())/(Math.PI/128);
        assertEquals(Math.rint(theta),theta,1e-9);
        assertTrue(f.tangent().z()<0);
    }
    @Test void curvedPathAndParallelTrackHaveConsistentForwardTangents() {
        var p=new RailPath(List.of(new V(0,64,0),new V(0,64,40),new V(40,64,80)),false,0);
        var f=p.frame(p.length()*.5,4,0,false,-4);
        assertTrue(f.tangent().x()>0&&f.tangent().z()>0);
        assertEquals(4,f.center().distance(p.at(p.length()*.5)),1e-7);
        assertEquals(0,f.normal().dot(f.tangent()),1e-9);
    }
    @Test void acceptsExactlyFourKilometresIncludingFourControlBezier() {
        var path=new RailPath(List.of(new V(0,64,0),new V(0,64,1000),new V(0,64,3000),new V(0,64,4000)),false,0);
        assertEquals(4000,path.length(),1e-6);assertEquals(4000,path.at(path.length()).z(),1e-6);
    }
    @Test void rejectsDegenerateTooLongSteepAndTightPaths() {
        assertThrows(IllegalArgumentException.class,()->new RailPath(List.of(new V(0,0,0),new V(0,0,0)),false,0));
        assertThrows(IllegalArgumentException.class,()->new RailPath(List.of(new V(0,0,0),new V(0,0,4001)),false,0));
        assertThrows(IllegalArgumentException.class,()->new RailPath(List.of(new V(0,0,0),new V(0,8,100)),false,0));
        assertThrows(IllegalArgumentException.class,()->new RailPath(List.of(new V(0,0,0),new V(0,0,5),new V(5,0,5)),false,0));
        assertThrows(IllegalArgumentException.class,()->new RailPath(List.of(new V(Double.NaN,0,0),new V(0,0,10)),false,0));
    }
}
