package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.*;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.nbt.*;
import java.util.*;

/** Extract the interval between two map nodes, keeping intermediate control points and curvature. */
final class RailMapSection {
    static RailMapDocument.State extract(CompoundTag route,RailPath path,double from,double to){
        return extract(route,path,from,to,List.of());
    }
    static RailMapDocument.State extract(CompoundTag route,RailPath path,double from,double to,List<Double> selected){
        var original=RailMapDocument.decode(route);
        var breaks=new TreeSet<Double>();breaks.add(from);breaks.add(to);
        for(double s:path.controlStations())if(s>from+1e-6&&s<to-1e-6)breaks.add(s);
        for(double s:selected)if(breaks.size()<16&&s>from+1e-6&&s<to-1e-6)breaks.add(s);
        var stations=new ArrayList<>(breaks);
        var points=new ArrayList<V>();
        var spans=new HashMap<Integer,RailCurveSpan>();
        boolean fixed=route.contains(RailLaneLevel.Y);
        V previous=null;
        for(int i=0;i<stations.size();i++){
            double s=stations.get(i);V p=path.at(s);
            var grid=RailMapDocument.grid(p.x(),p.y(),p.z());
            points.add(grid);
            V control=fixed?new V(grid.x(),p.y(),grid.z()):grid;
            if(i>0)spans.put(i-1,RailCurveSpan.capture(path,stations.get(i-1),s,previous,control));
            previous=control;
        }
        var spec=original.alignment();
        var alignment=new RailAlignment.Spec(3,List.of(),spec.radius(),0,0,false,List.of(),List.of(),spec.autoCant(),spec.cantRamp(),0,spans);
        return new RailMapDocument.State(points,alignment,0,original.cant(),false,original.snap());
    }

    static CompoundTag detached(CompoundTag route,RailMapDocument.State state){
        var out=route.copy();
        out.remove(RailProject.KEY);out.remove("RailExisting");out.remove("RailSpanGroup");out.put("RailAnchors",RailAnchors.NONE.save());
        var doc=new RailMapDocument(out);doc.change(state);
        return doc.encode(route.getString("RailDimension"));
    }
}
