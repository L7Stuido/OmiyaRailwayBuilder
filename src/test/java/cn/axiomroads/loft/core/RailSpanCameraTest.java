package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RailSpanCameraTest {
    @Test void slopedSpanStaysCenteredAndBothEndsFitDuringOrbit(){
        var start=new V(-20_000_000.25,-58,20_000_000.5);
        var end=start.add(new V(-32,7,36));
        var initial=RailSpanCamera.frame(start,end,78);
        for(var camera:new RailSpanCamera[]{initial,initial.orbit(370,-200),initial.orbit(-190,500)}){
            assertEquals(start.lerp(end,.5),camera.target());
            double yaw=Math.toRadians(camera.yaw()),pitch=Math.toRadians(camera.pitch());
            var forward=new V(-Math.sin(yaw)*Math.cos(pitch),-Math.sin(pitch),Math.cos(yaw)*Math.cos(pitch));
            var right=new V(Math.cos(yaw),0,Math.sin(yaw));
            var up=forward.cross(right);
            for(double aspect:new double[]{.65,1,16d/9})for(double fov:new double[]{30,70,110}){
                var eye=camera.eye(fov,aspect);var axis=camera.target().sub(eye);
                assertEquals(1,axis.unit().dot(forward),1e-10);
                for(var endpoint:new V[]{start,end}){
                    var delta=endpoint.sub(eye);double depth=delta.dot(forward);
                    assertTrue(depth>0);
                    double halfHeight=depth*Math.tan(Math.toRadians(fov)/2);
                    assertTrue(Math.abs(delta.dot(right))<halfHeight*aspect);
                    assertTrue(Math.abs(delta.dot(up))<halfHeight);
                }
            }
        }
    }
    @Test void reverseDirectionKeepsTheSameBroadsideAndShortSpansRemainVisible(){
        var start=new V(.5,-60,.5);var end=new V(.5,-60,4.5);
        assertEquals(RailSpanCamera.frame(start,end,0),RailSpanCamera.frame(end,start,0));
        var vertical=RailSpanCamera.frame(start,start.add(new V(0,.5,0)),22);
        assertEquals(22,vertical.yaw());
        assertTrue(vertical.eye(70,1).distance(vertical.target())>4);
    }
}
