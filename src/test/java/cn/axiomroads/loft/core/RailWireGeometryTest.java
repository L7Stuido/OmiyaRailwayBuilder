package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RailWireGeometryTest {
    @Test void longitudinalMountRoundingDoesNotBecomeLateralError() {
        var path=new RailPath(List.of(new V(0,80,0),new V(0,80,40)),false,0);
        assertEquals(.25,RailWireGeometry.deviation(path,0,0,40,new V(.25,87,1),new V(-.25,87,41)),1e-7);
        assertEquals(1,RailWireGeometry.deviation(path,0,0,40,new V(1,87,1),new V(1,87,41)),1e-7);
        assertEquals(Double.POSITIVE_INFINITY,RailWireGeometry.deviation(path,0,0,40,new V(0,87,41),new V(0,87,1)));
    }
    @Test void circularSpanErrorMatchesSagittaAndFallsWhenSubdivided() {
        for(int sign:new int[]{-1,1})for(int heading:new int[]{0,21,87}) {
            var spec=RailAlignmentTest.extend(heading,List.of(RailAlignmentTest.arc(200,sign*40,0)),List.of());
            var path=new RailPath(RailAlignmentTest.ORIGIN,false,0,spec);
            for(double lateral:new double[]{-12,0,12})for(double span:new double[]{20,40}) {
                double error=RailWireGeometry.deviation(path,lateral,0,span,path.offset(0,lateral,6),path.offset(span,lateral,6));
                assertEquals((200-sign*lateral)*(1-Math.cos(span/400)),error,1e-5);
                assertEquals(span==20,error<=.75);
            }
        }
    }
    @Test void largeWorldCoordinatesAndGradesRetainHorizontalTolerance() {
        var path=new RailPath(List.of(new V(-20_000_000,80,20_000_000),new V(-20_000_000,80,20_000_040)),true,30);
        assertEquals(.5,RailWireGeometry.deviation(path,0,0,path.length(),new V(-19_999_999.5,90,20_000_001),new V(-19_999_999.5,91,20_000_041)),1e-6);
    }
}
