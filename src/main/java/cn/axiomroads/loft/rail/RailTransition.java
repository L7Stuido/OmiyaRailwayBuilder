package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.content.trains.track.ITrackBlock;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Each rail has its own displacement and derivative at the existing end.
 * Both corrections taper to zero at the first ordinary control point. */
final class RailTransition {
    private static final V ZERO=new V(0,0,0);
    private record Join(RailAnchors.Anchor anchor,V displacement,V slope,double length){
        V correction(double distance){
            if(distance>=length)return ZERO;
            double u=Math.max(0,distance)/length;
            return displacement.mul(1+2*u).add(slope.mul(distance)).mul((1-u)*(1-u));
        }
    }
    private record Lane(double lateral,Join start,Join end){}
    private final RailPath path;
    private final List<Lane> lanes=new ArrayList<>();
    private final Map<RailRequest.Seed,Lane> bySeed=new HashMap<>();

    static double x(RailRequest.Seed s){return s.x()+s.offsetX();}
    static double y(RailRequest.Seed s){return s.y()+s.offsetY()-.5;}
    static List<RailRequest.Seed> columns(RailTemplate base,int count){
        var columns=new LinkedHashMap<Long,RailRequest.Seed>();
        for(var s:base.seeds())if(s.state().getBlock() instanceof ITrackBlock)
            columns.putIfAbsent(((long)s.x()<<32)|(s.y()&0xffffffffL),s);
        require(columns.size()==count,"轨基模板有 "+columns.size()+" 股，所选末端有 "+count+" 股，请使用相同股数的模板");
        var result=columns.values().stream().sorted(Comparator.comparingDouble(RailTransition::x)).toList();
        for(int i=1;i<count;i++)require(x(result.get(i))>x(result.get(i-1)),"模板轨道标记需沿横向排列");
        return result;
    }
    static double height(RailTemplate base,int count){
        return columns(base,count).stream().mapToDouble(RailTransition::y).average().orElseThrow();
    }
    static RailTemplate centered(RailTemplate base,int count){
        double pivot=columns(base,count).stream().mapToDouble(RailTransition::x).average().orElseThrow();
        return pivot==base.pivot()?base:new RailTemplate(base.name(),base.seeds(),base.width(),base.depth(),
            base.struts(),base.pawData(),base.height(),pivot,base.referenceRailY());
    }
    static V baseline(List<RailAnchors.Anchor> row,double height){
        return RailAnchors.Group.center(row).sub(new V(0,height,0));
    }
    static RailPath path(RailRequest request){
        var group=request.anchors().group();
        require(request.alignment().mode()==3,"整体续建请使用轨道节点模式");
        double height=height(request.base(),group.starts().size());
        var points=new ArrayList<>(request.controls());
        points.set(0,baseline(group.starts(),height));
        V exit=null;
        if(!group.ends().isEmpty()){
            points.set(points.size()-1,baseline(group.ends(),height));
            exit=RailAnchors.Group.direction(group.ends()).mul(-1);
        }
        var entry=RailAnchors.Group.direction(group.starts());
        try{return new RailPath(points,false,0,request.alignment(),null,entry,exit);}
        catch(IllegalArgumentException failure){
            var chord=points.get(1).sub(points.getFirst());
            double side=Math.abs(chord.x()*entry.z()-chord.z()*entry.x())/entry.horizontal();
            int meters=(int)Math.ceil(Math.max(4,Math.max(Math.sqrt(192*side),Math.abs(chord.y())/.07)));
            if(chord.horizontal()<meters)throw new IllegalArgumentException("起始段建议至少 "+meters+" 米或放缓转向 · "+failure.getMessage(),failure);
            throw failure;
        }
    }

    RailTransition(RailPath path,RailRequest request){
        this.path=path;
        var group=request.anchors().group();
        var columns=columns(request.base(),group.starts().size());
        var stations=path.controlStations();
        for(int i=0;i<columns.size();i++){
            var seed=columns.get(i);
            double lateral=x(seed)-request.base().pivot();
            var start=join(group.starts().get(i),lateral,y(seed),true,stations.get(1));
            var end=group.ends().isEmpty()?null:join(group.ends().get(i),lateral,y(seed),false,path.length()-stations.get(stations.size()-2));
            var lane=new Lane(lateral,start,end);
            lanes.add(lane);bySeed.put(seed,lane);
        }
        for(double s=0;s<path.length();s+=.5){
            var t=path.frame(s,0,0,false,0).tangent();
            var side=new V(t.z(),0,-t.x()).unit();
            double previous=Double.NEGATIVE_INFINITY;
            for(var lane:lanes){
                double offset=lane.lateral+correction(lane,s).dot(side);
                require(offset>previous,"过渡段股道交叉，请拉长首尾曲线或调整方向");
                previous=offset;
            }
        }
    }
    private Join join(RailAnchors.Anchor anchor,double lateral,double height,boolean start,double length){
        double s=start?0:path.length();
        var center=path.offset(s,lateral,height);
        var delta=anchor.center().sub(center);
        var direction=path.frame(s,0,0,false,0).tangent().mul(start?1:-1);
        var slope=anchor.tangent().sub(direction);
        double shift=delta.sub(direction.mul(delta.dot(direction))).horizontal();
        double suggested=Math.max(Math.sqrt(6*32*shift),Math.max(Math.abs(delta.y())*1.5/.07,delta.dot(direction)*1.5+2));
        require(delta.length()<length&&delta.dot(direction)*1.5<length,
            (start?"起始":"末尾")+"段不足以衔接错开的端点，建议至少 "+(int)Math.ceil(Math.max(suggested,delta.length()+2))+" 米");
        return new Join(anchor,delta,slope,length);
    }
    private V correction(Lane lane,double s){
        var delta=lane.start.correction(s);
        return lane.end==null?delta:delta.add(lane.end.correction(path.length()-s));
    }
    // Interpolate inside the track bed. Preserve wall thickness and shoulder width outside the outer rails.
    V shift(double s,double lateral){
        if(lateral<=lanes.getFirst().lateral)return correction(lanes.getFirst(),s);
        for(int i=1;i<lanes.size();i++){
            var left=lanes.get(i-1);var right=lanes.get(i);
            if(lateral<=right.lateral)return correction(left,s).lerp(correction(right,s),(lateral-left.lateral)/(right.lateral-left.lateral));
        }
        return correction(lanes.getLast(),s);
    }
    private Join join(RailRequest.Seed seed,boolean start){
        var lane=bySeed.get(seed);
        return start?lane.start:lane.end;
    }
    RailAnchors.Anchor anchor(RailRequest.Seed seed,boolean start){
        var join=join(seed,start);
        return join==null?null:join.anchor;
    }
    double ramp(RailRequest.Seed seed,boolean start){
        var join=join(seed,start);
        return join==null?0:join.length;
    }
    V point(RailRequest.Seed seed,double s){
        var lane=bySeed.get(seed);
        return path.offset(s,lane.lateral,y(seed)).add(correction(lane,s));
    }
    RailPath.Frame frame(RailRequest.Seed seed,double s,double cant){
        var lane=bySeed.get(seed);
        var base=path.frame(s,lane.lateral,y(seed),false,cant);
        V tangent;
        if(s<1e-7)tangent=lane.start.anchor.tangent();
        else if(path.length()-s<1e-7&&lane.end!=null)tangent=lane.end.anchor.tangent().mul(-1);
        else if(s>=lane.start.length&&(lane.end==null||path.length()-s>=lane.end.length))return base;
        else tangent=point(seed,Math.min(path.length(),s+.1)).sub(point(seed,Math.max(0,s-.1))).unit();
        require(tangent.dot(base.tangent())>0,"过渡段发生回折，请延长首尾曲线");
        var normal=base.normal().sub(tangent.mul(tangent.dot(base.normal()))).unit();
        return new RailPath.Frame(point(seed,s),tangent,normal);
    }
    String suggestion(RailRequest.Seed seed,double station){
        var lane=bySeed.get(seed);
        boolean start=station<lane.start.length;
        var join=start?lane.start:lane.end;
        if(join==null||!start&&path.length()-station>join.length)return "";
        var delta=join.displacement;
        double length=Math.max(join.length*1.25,Math.max(Math.sqrt(192*delta.horizontal()),Math.abs(delta.y())*1.5/.07));
        return "第 "+(lanes.indexOf(lane)+1)+" 股"+(start?"起始":"末尾")+"段，建议拉长至约 "+(int)Math.ceil(length)+" 米或放缓转向 · ";
    }
}
