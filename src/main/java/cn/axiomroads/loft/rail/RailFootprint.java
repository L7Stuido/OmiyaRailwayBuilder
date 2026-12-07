package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import java.util.*;

/** Bounds of the actual planned blocks in path coordinates, cached per preview. */
final class RailFootprint {
    record Bounds(double left,double right,double bottom,double top) {}
    private record Sample(double station,V point) {}
    private record Projection(double height,double lateral,double radius) {}
    /** Conservative template envelope, also usable before a complete plan exists. */
    static Bounds templates(RailRequest r,RailTerrain.Config config) {
        double left=-r.base().pivot()-.5,right=r.base().width()-r.base().pivot()-.5,bottom=-.5,top=r.base().height()+.5;
        var templates=new ArrayList<RailTemplate>();
        if(config!=null)for(var t:new RailTemplate[]{config.bridge(),config.tunnel(),config.earthworks(),config.portal(),config.pier()})if(t!=null)templates.add(t);
        for(var t:templates) {
            var a=RailTerrain.alignment(r.base(),t);
            double l=a.lateral()-t.pivot()-.5,h=a.lateral()+t.width()-t.pivot()-.5;
            left=Math.min(left,l);right=Math.max(right,h);
            if(t==config.earthworks()||t==config.portal()) {double center=RailTerrain.center(r.base());left=Math.min(left,2*center-h);right=Math.max(right,2*center-l);}
            bottom=Math.min(bottom,a.height()-.5);top=Math.max(top,a.height()+t.height()+.5);
        }
        if(r.pole()!=null) {var t=r.pole();left=Math.min(left,-t.pivot()-.5);right=Math.max(right,t.width()-t.pivot()-.5);bottom=Math.min(bottom,r.poleHeight()-.5);top=Math.max(top,r.poleHeight()+t.height()+.5);}
        if(r.placement().side()!=RailPlacement.Side.TEMPLATE){
            double axis=RailTerrain.center(r.base()),half=Math.max(axis-left,right-axis);
            left=axis-half;right=axis+half;
        }
        return new Bounds(left,right,bottom,top);
    }
    static Bounds bounds(RailPlan plan) {
        var path=plan.path;var stations=new ArrayList<Sample>();
        for(double s=0;s<path.length();s+=4)stations.add(new Sample(s,path.at(s)));stations.add(new Sample(path.length(),path.at(path.length())));
        var candidates=new HashMap<Long,List<Sample>>();
        var projections=new HashMap<Long,Projection>();
        double left=0,right=0,bottom=0,top=0;
        for(var e:plan.blocks.entrySet()) {
            if(e.getValue().isAir())continue;
            var p=e.getKey();
            // A whole pillar/wall shares one horizontal projection. Keep the same
            // stations and tie ordering as before, but evaluate each path sample
            // once per candidate set and each nearest projection once per X/Z.
            var projected=projections.computeIfAbsent(RailTerrainSurface.key(p.getX(),p.getZ()),ignored->{
                long key=net.minecraft.world.level.ChunkPos.asLong(p.getX()>>4,p.getZ()>>4);
                var near=candidates.computeIfAbsent(key,k->{
                    double x=(p.getX()>>4)*16+8,z=(p.getZ()>>4)*16+8;
                    double closest=Double.POSITIVE_INFINITY,best=0;
                    for(var sample:stations){var q=sample.point();double d=Math.hypot(q.x()-x,q.z()-z);if(d<closest){closest=d;best=sample.station();}}
                    var result=new ArrayList<Sample>();for(double s=Math.max(0,best-32);s<Math.min(path.length(),best+32);s+=1)result.add(new Sample(s,path.at(s)));
                    double end=Math.min(path.length(),best+32);result.add(new Sample(end,path.at(end)));return result;
                });
                var best=near.getFirst();double distance=Double.POSITIVE_INFINITY;
                for(var sample:near){var q=sample.point();double d=Math.hypot(q.x()-p.getX()-.5,q.z()-p.getZ()-.5);if(d<distance){distance=d;best=sample;}}
                var center=best.point();double s=best.station();var tangent=path.at(Math.min(path.length(),s+.1)).sub(path.at(Math.max(0,s-.1))).unit();
                double sx=tangent.z()/tangent.horizontal(),sz=-tangent.x()/tangent.horizontal();
                double lateral=(p.getX()+.5-center.x())*sx+(p.getZ()+.5-center.z())*sz;
                return new Projection(center.y(),lateral,(Math.abs(sx)+Math.abs(sz))*.5);
            });
            left=Math.min(left,projected.lateral()-projected.radius());right=Math.max(right,projected.lateral()+projected.radius());
            bottom=Math.min(bottom,p.getY()-projected.height());top=Math.max(top,p.getY()+1-projected.height());
        }
        return new Bounds(left,right,bottom,top);
    }
    static List<List<V>> lines(RailPlan plan) {
        return lines(plan.path,bounds(plan));
    }
    static List<List<V>> lines(RailPath path,Bounds b) {
        var result=new ArrayList<List<V>>();
        for(double x:new double[]{b.left(),b.right()})for(double y:new double[]{b.bottom(),b.top()}) {
            var line=new ArrayList<V>();int count=Math.max(1,(int)Math.ceil(path.length()*2));
            for(int i=0;i<=count;i++)line.add(path.offset(path.length()*i/count,x,y));result.add(List.copyOf(line));
        }
        return List.copyOf(result);
    }
}
