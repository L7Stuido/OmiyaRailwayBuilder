package cn.axiomroads.loft.core;
import org.junit.jupiter.api.Test;
import cn.axiomroads.loft.core.RailPath.V;
import static org.junit.jupiter.api.Assertions.*;

class FarPreviewTest {
    @Test void fourKilometresAndDistantCoordinatesKeepScreenRayInsideFarPlane() {
        var camera=new V(-20_000_000,120,20_000_000);
        for(double distance:new double[]{50,256,1024,4000,4608})for(double x:new double[]{-20,0,20}) {
            var delta=new V(x,15,distance);var projected=FarPreview.project(camera.add(delta),camera,16);
            assertTrue(projected.length()<=16.000001);
            assertEquals(delta.x()/delta.z(),projected.x()/projected.z(),1e-9);
            assertEquals(delta.y()/delta.z(),projected.y()/projected.z(),1e-9);
        }
    }
    @Test void nearAndBehindCameraPointsRemainFiniteWithoutMirroring() {
        var c=new V(10,30,-40);
        assertEquals(new V(0,0,0),FarPreview.project(c,c,16));
        assertEquals(new V(1,2,-3),FarPreview.project(c.add(new V(1,2,-3)),c,16));
        assertTrue(FarPreview.project(c.add(new V(0,0,-4000)),c,16).z()<0);
    }
}
