package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.ArrayList;
import java.util.List;
import static cn.axiomroads.loft.core.RailPath.require;

/** A section of a designed line, expressed relative to its editable end controls. */
public record RailCurveSpan(V startOffset,V endOffset,double length,List<Knot> knots) {
    public record Knot(double station,V position,V tangent) {}
    public RailCurveSpan {
        knots=List.copyOf(knots);
        require(Double.isFinite(length)&&length>0&&length<=4000.01&&knots.size()>=2&&knots.size()<=1+(int)Math.ceil(length/4)*16,
            "复制区段长度无效");
        require(startOffset.finite()&&endOffset.finite()&&startOffset.length()<2&&endOffset.length()<2,"区段端点偏移无效");
        double previous=-1;
        for(var k:knots){
            require(k.station>previous&&k.station<=length&&k.position.finite()&&k.position.length()<=length+.01&&Math.abs(k.tangent.length()-1)<1e-5,"区段曲线数据无效");
            previous=k.station;
        }
        require(knots.getFirst().station==0&&knots.getLast().station==length,"区段里程无效");
    }
    public static RailCurveSpan capture(RailPath path,double from,double to,V startControl,V endControl){
        double length=to-from;
        int steps=(int)Math.ceil(length/4);
        var knots=new ArrayList<Knot>();
        var origin=path.at(from);
        knots.add(knot(path,from,origin,0));
        for(int i=1;i<=steps;i++){
            double s=i==steps?length:length*i/steps;
            refine(path,from,origin,knots,knot(path,from,origin,s),0);
        }
        return new RailCurveSpan(origin.sub(startControl),path.at(to).sub(endControl),length,knots);
    }
    private static Knot knot(RailPath path,double from,V origin,double station){
        double s=from+station;
        return new Knot(station,path.at(s).sub(origin),path.frame(s,0,0,false,0).tangent());
    }
    private static void refine(RailPath path,double from,V origin,List<Knot> knots,Knot b,int depth){
        var a=knots.getLast();
        if(depth<4)for(double t:new double[]{.25,.5,.75}){
            double s=a.station+(b.station-a.station)*t;
            if(interpolate(a,b,t).distance(path.at(from+s).sub(origin))<=.0001)continue;
            refine(path,from,origin,knots,knot(path,from,origin,(a.station+b.station)*.5),depth+1);
            refine(path,from,origin,knots,b,depth+1);
            return;
        }
        knots.add(b);
    }
    private static V interpolate(Knot a,Knot b,double t){
        double t2=t*t,t3=t*t2,h=b.station-a.station;
        return a.position.mul(2*t3-3*t2+1).add(a.tangent.mul(h*(t3-2*t2+t)))
            .add(b.position.mul(3*t2-2*t3)).add(b.tangent.mul(h*(t3-t2)));
    }
    public V at(V from,V to,double u){
        double s=u*length;
        int lo=0,hi=knots.size()-1;
        while(hi-lo>1){int mid=(lo+hi)/2;if(knots.get(mid).station<=s)lo=mid;else hi=mid;}
        var a=knots.get(lo);var b=knots.get(hi);
        var local=interpolate(a,b,(s-a.station)/(b.station-a.station));
        var delta=to.sub(from).sub(knots.getLast().position);
        return from.add(local).add(delta.mul(u*u*(3-2*u)));
    }
}
