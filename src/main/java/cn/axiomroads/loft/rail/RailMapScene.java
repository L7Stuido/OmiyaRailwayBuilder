package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import net.minecraft.world.phys.Vec3;

/** Map geometry shared by the fullscreen inspection and the Axiom viewport. */
public final class RailMapScene {
    public record Line(Vec3 from,Vec3 to){}
    private final Map<Integer,List<Line>> layers=new LinkedHashMap<>();
    private static final int[] COLORS={0xffffca72,0xff79c5ff,0xffee9bb9,0xffa6db83,0xffafafff,0xff58d7c9,0xffe7b482,0xffdfb4ff};
    static int color(int lane){return COLORS[Math.floorMod(lane,COLORS.length)];}
    Map<Integer,List<Line>> layers(){return Collections.unmodifiableMap(layers);}
    private void add(int color,Vec3 a,Vec3 b){
        if(a!=null&&b!=null&&a.distanceToSqr(b)>1e-10)layers.computeIfAbsent(color,k->new ArrayList<>()).add(new Line(a,b));
    }
    void addRail(int id,List<V> line){
        for(int i=1;i<line.size();i++){
            var a=RailPlan.vec(line.get(i-1));var b=RailPlan.vec(line.get(i));
            var side=new Vec3(b.z-a.z,0,a.x-b.x).normalize().scale(.65);
            add(color(id),a.add(side),b.add(side));add(color(id),a.subtract(side),b.subtract(side));
        }
    }
    RailMapScene(Map<Integer,List<V>> routes,RailPlan overhead){
        routes.forEach(this::addRail);
        if(overhead==null)return;
        for(var at:overhead.blocks.keySet()){
            if(overhead.blocks.get(at).isAir())continue;
            var pose=overhead.poses.get(at);int color=overhead.stretchPreview.contains(at)?0xff68ef9b:0xff83cfee;
            double height=overhead.pavingMaterials.containsKey(at)?overhead.blocks.get(at)
                .getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS)/8d:1;
            for(int i=0;i<8;i++)for(int bit:new int[]{1,2,4})if((i&bit)==0)
                add(color,corner(at,pose,i,height),corner(at,pose,i|bit,height));
        }
        for(var w:overhead.wires)add(0xffffce4a,w.from().getBottomCenter(),w.to().getBottomCenter());
        for(var w:overhead.terminalWires)add(0xff91dca8,overhead.terminalPosition(w.from(),w.fromId()),overhead.terminalPosition(w.to(),w.toId()));
        for(var w:overhead.pwWires)for(boolean tension:new boolean[]{false,true})
            add(tension?0xffdad8bc:0xffffce4a,overhead.pwPosition(w.from(),w.port(),tension),overhead.pwPosition(w.to(),w.toPort(),tension));
        for(var s:overhead.struts)add(0xff83cfee,s.from().getCenter(),s.to().getCenter());
    }
    void highlight(RailPlan.ContactSpan span){
        int color=0xffff7045;
        layers.remove(color);
        var start=RailPlan.vec(span.from());var end=RailPlan.vec(span.to());
        add(color,start.add(0,.08,0),end.add(0,.08,0));
        for(var v:List.of(start,end))add(color,v.add(0,-.5,0),v.add(0,.5,0));
    }
    private static Vec3 corner(net.minecraft.core.BlockPos at,RailPose pose,int i,double height){
        var v=new Vec3((i&1)==0?.06:.94,((i&2)==0?.06:.94)*height,(i&4)==0?.06:.94);
        return Vec3.atLowerCornerOf(at).add(pose==null?v:pose.point(v));
    }
}
