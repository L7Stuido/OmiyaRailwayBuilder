package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.nbt.*;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** A visible handle on a specific lane. Automatic rail nodes have a station but no pen index. */
record RailMapPoint(int lane,int control,double station,V position,V baseline) {
    static List<RailMapPoint> handles(int lane,CompoundTag route,RailPath path,RailMapAxis axis){
        if(route.contains("RailExisting"))return List.of();
        var state=RailMapDocument.decode(route);
        var points=state.points();
        var controls=path==null?List.<Double>of():path.controlStations();
        var stations=new TreeMap<Double,RailMapPoint>();
        if(path!=null)for(double s:path.trackStations())stations.put(s,new RailMapPoint(lane,-1,s,axis.at(path,s),path.at(s)));
        var result=new ArrayList<RailMapPoint>();
        for(int i=0;i<points.size();i++){
            double s=Double.NaN;
            if(controls.size()==points.size())s=controls.get(i);
            else if(!controls.isEmpty()){
                if(i==0)s=0;
                else if(i==points.size()-1&&state.alignment().mode()!=2)s=path.length();
            }
            // The interpolating knot is the same handle as the coloured rail marker.
            var existing=stations.floorKey(s+1e-6);
            if(existing!=null&&Math.abs(existing-s)<1e-6)stations.remove(existing);
            var baseline=Double.isFinite(s)?path.at(s):points.get(i);
            var position=Double.isFinite(s)?axis.at(path,s):points.get(i);
            result.add(new RailMapPoint(lane,i,s,position,baseline));
        }
        result.addAll(stations.values());
        return result;
    }

    static V displacement(double dx,double dz,int baseK,boolean constrain){
        if(constrain){
            var axis=RailAlignment.direction(baseK*Math.PI/128);
            var normal=new V(axis.z(),0,-axis.x());
            var drag=new V(dx,0,dz);
            if(Math.abs(drag.dot(normal))>Math.abs(drag.dot(axis)))axis=normal;
            var projected=axis.mul(drag.dot(axis));
            dx=projected.x();dz=projected.z();
        }
        return new V(Math.round(dx),0,Math.round(dz));
    }

    static void translate(CompoundTag route,V delta){
        var anchors=RailAnchors.load(route.getCompound("RailAnchors"));
        require(!anchors.any(),"连接股道随父线定位，请移动父线");
        var spec=RailMapDocument.decode(route).alignment();
        double x=spec.shiftX()+delta.x(),z=spec.shiftZ()+delta.z();
        int dx=(int)Math.round(x),dz=(int)Math.round(z);
        for(var entry:route.getList("PathPoints",Tag.TAG_COMPOUND)){
            var point=(CompoundTag)entry;
            point.putInt("X",point.getInt("X")+dx);point.putInt("Z",point.getInt("Z")+dz);
        }
        route.put("RailAlignment",RailAlignmentIO.save(spec.shifted(x-dx,z-dz)));
    }

    /** Mutates a detached lane. Insert selected intermediate nodes in path order before translating. */
    static List<Integer> move(CompoundTag route,List<RailMapPoint> selection,V delta,RailPath path){
        var points=route.getList("PathPoints",Tag.TAG_COMPOUND);
        var anchors=RailAnchors.load(route.getCompound("RailAnchors"));
        var spec=RailMapDocument.decode(route).alignment();
        var inserted=selection.stream().filter(p->p.control<0).sorted(Comparator.comparingDouble(RailMapPoint::station)).toList();
        require(points.size()+inserted.size()<=16,"加入所选中间节点后超出每股 16 个控制点");
        require(inserted.isEmpty()||spec.mode()==3||spec.mode()==0&&points.size()==2,"此定线模式请拖动白色控制点");
        require(spec.mode()!=2||selection.stream().allMatch(p->p.control==0),"圆弧拼接线路请在平面页调整段长和转角");
        var indices=new LinkedHashMap<RailMapPoint,Integer>();
        for(var p:selection)if(p.control>=0){
            require(!(p.control==0&&anchors.start()!=null||p.control==points.size()-1&&anchors.end()!=null),"连接端随父线定位，请选择父线对应节点");
            indices.put(p,p.control);
        }
        if(!inserted.isEmpty()){
            var knots=path.controlStations();int added=0,mask=spec.straightMask();
            for(var p:inserted){
                int pos=0;while(pos<knots.size()&&knots.get(pos)<p.station)pos++;
                require(pos>0&&pos<knots.size(),"请选择线路内部节点");
                int index=pos+added++;
                var tag=new CompoundTag();
                tag.putInt("X",(int)Math.floor(p.baseline.x()-spec.shiftX()));tag.putInt("Y",(int)Math.floor(p.baseline.y()));tag.putInt("Z",(int)Math.floor(p.baseline.z()-spec.shiftZ()));
                points.add(index,tag);indices.replaceAll((key,i)->i>=index?i+1:i);indices.put(p,index);
                int low=(1<<index)-1;
                mask=(mask&low)|((mask&~low)<<1)|((mask&(1<<(index-1)))<<1);
            }
            var edited=spec.mode()==3?spec:RailAlignment.Spec.nodes(0).shifted(spec.shiftX(),spec.shiftZ());
            if(!spec.spans().isEmpty()){
                var breaks=new TreeSet<>(knots);
                inserted.forEach(p->breaks.add(p.station));
                var stops=List.copyOf(breaks);
                var spans=new HashMap<Integer,cn.axiomroads.loft.core.RailCurveSpan>();
                int source=0;
                for(int i=0;i+1<stops.size();i++){
                    double from=stops.get(i),to=stops.get(i+1);
                    while(source+1<knots.size()-1&&knots.get(source+1)<=from)source++;
                    var shape=spec.spans().get(source);if(shape==null)continue;
                    if(from==knots.get(source)&&to==knots.get(source+1)){spans.put(i,shape);continue;}
                    var shift=new V(spec.shiftX(),0,spec.shiftZ());
                    V first=penCenter(points.getCompound(i)).add(shift),last=penCenter(points.getCompound(i+1)).add(shift);
                    if(route.contains(RailLaneLevel.Y)){
                        first=new V(first.x(),path.at(from).y(),first.z());last=new V(last.x(),path.at(to).y(),last.z());
                    }
                    spans.put(i,cn.axiomroads.loft.core.RailCurveSpan.capture(path,from,to,first,last));
                }
                edited=edited.withSpans(spans);
            }
            var alignment=RailAlignmentIO.save(edited);
            alignment.putInt("StraightMask",mask);
            route.put("RailAlignment",alignment);
        }
        for(int i:indices.values()){
            var tag=points.getCompound(i);
            tag.putInt("X",tag.getInt("X")+(int)delta.x());tag.putInt("Z",tag.getInt("Z")+(int)delta.z());
        }
        return selection.stream().map(indices::get).toList();
    }
    private static V penCenter(CompoundTag tag){return new V(tag.getInt("X")+.5,tag.getInt("Y")+.5,tag.getInt("Z")+.5);}
}
