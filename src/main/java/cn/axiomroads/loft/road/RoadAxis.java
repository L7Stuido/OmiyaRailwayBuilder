package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;

/** Horizontal chainage. Curves pass through the control points. */
public final class RoadAxis {
    public record Segment(V a,V b,double start,double length,V direction,int control) {
        public double project(V point){return Math.clamp(direction.dot(point.sub(a)),0,length);}
        V at(double s){return a.lerp(b,s/length);}
    }
    public record Projection(double s,double distance,V position,int control){}
    final Route route;
    final ArrayList<Segment> segments=new ArrayList<>();
    double length;

    public RoadAxis(Route route) {
        this.route=route;
        List<V> points=route.points();
        for(int i=1;i<points.size();i++){
            V a=points.get(i-1), b=points.get(i);
            double span=b.sub(a).horizontal();
            if(!a.finite()||!b.finite()||span<.05)throw new IllegalArgumentException("道路 "+route.id()+" 有重合控制点");
            if(span>2_000_000)throw new IllegalArgumentException("道路跨度超过 Axiom 放样容量");
            if(!route.curve()||points.size()==2){
                add(a,b,i-1);
                continue;
            }
            V u=tangent(points,i-1,span);
            V v=tangent(points,i,span);
            int count=Math.max(2,(int)Math.ceil(span));
            V last=a;
            for(int k=1;k<=count;k++){
                V next=bezier(a,a.add(u),b.sub(v),b,(double)k/count);
                add(last,next,i-1);
                last=next;
            }
        }
    }

    private V tangent(List<V> points,int index,double span){
        V before=points.get(Math.max(0,index-1)), mid=points.get(index);
        V after=points.get(Math.min(index+1,points.size()-1));
        V delta=after.sub(before);
        if(delta.horizontal()<.01)throw new IllegalArgumentException("道路折返，请移动控制点");
        double slope=delta.y()/delta.horizontal();
        if((mid.y()-before.y())*(after.y()-mid.y())<=0 && index>0 && index<points.size()-1)slope=0;
        return atY(flat(delta).unit(),slope).mul(span/3);
    }

    private void add(V a,V b,int control){
        double distance=b.sub(a).horizontal();
        if(distance<1e-7)return;
        segments.add(new Segment(a,b,length,distance,flat(b.sub(a)).unit(),control));
        length+=distance;
    }
    Segment segment(double s){
        int lo=0,hi=segments.size()-1;
        while(lo<hi){
            int mid=(lo+hi+1)/2;
            if(segments.get(mid).start<=s)lo=mid;
            else hi=mid-1;
        }
        return segments.get(lo);
    }
    public V at(double s){
        var part=segment(s);
        return part.at(s-part.start);
    }
    V dir(double s){return segment(s).direction;}
    public Projection nearest(V point){
        Projection best=null;
        for(var part:segments){
            double local=part.project(point);
            V pos=part.at(local);
            double distance=pos.sub(point).horizontal();
            if(best==null||distance<best.distance)best=new Projection(part.start+local,distance,pos,part.control);
        }
        return best;
    }
    public double length(){return length;}
    public Route route(){return route;}
    private double boundary(int control){
        for(Segment part:segments)if(part.control==control)return part.start;
        return length;
    }
    double fraction(int control,double distance){
        double start=boundary(control);
        return (distance-start)/(boundary(control+1)-start);
    }
    V onSpan(int control,double fraction){
        double start=boundary(control);
        return at(start+(boundary(control+1)-start)*fraction);
    }
    public List<Segment> segments(){return Collections.unmodifiableList(segments);}
    double half(){return route.profile().half();}
    V offset(double s,double amount){return at(s).add(side(dir(s)).mul(amount));}
}
