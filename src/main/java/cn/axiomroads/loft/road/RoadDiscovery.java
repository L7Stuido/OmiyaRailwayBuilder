package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import static cn.axiomroads.loft.road.RoadProject.*;
import static cn.axiomroads.loft.road.RoadSurvey.*;

/** Find contacts along new roads. Results belong to a preview, never to the pen's undo stack. */
public final class RoadDiscovery {
    private final Function<BlockPos,BlockState> world;
    private final List<RoadAxis> known=new ArrayList<>();
    private final List<RoadAxis> overlaps=new ArrayList<>();
    private final List<Route> routes;
    private final int searchHeight;
    private final Set<BlockPos> attempted=new HashSet<>();

    private RoadDiscovery(Design design,Function<BlockPos,BlockState> world){
        this.world=world;
        routes=new ArrayList<>(design.roads());
        searchHeight=(int)Math.ceil(Math.clamp(design.clearance()+2,8,32));
        for(Route route:routes)if(route.points().size()>1)known.add(new RoadAxis(route));
    }

    public static Design discover(Design design,Function<BlockPos,BlockState> world){
        var scan=new RoadDiscovery(design,world);
        for(var axis:List.copyOf(scan.known))if(!axis.route.existing())scan.follow(axis);
        if(scan.routes.size()==design.roads().size())return design;
        return new Design(scan.routes,design.options(),design.leftHand(),design.halves(),design.clearance());
    }

    private void follow(RoadAxis axis){
        overlaps.clear();
        attempted.clear();
        int count=(int)Math.ceil(axis.length);
        for(int i=0;i<=count;i++){
            if((i&255)==0&&Thread.currentThread().isInterrupted())throw new CancellationException();
            double s=axis.length*i/count;
            probe(axis,axis.at(s));
        }
        // An entering lane may stop at the curb without its centre ever touching asphalt.
        for(double end:new double[]{0,axis.length}){
            V tip=axis.at(end);
            V out=axis.dir(end).mul(end==0?-1:1);
            for(int i=1;i<=Math.ceil(axis.half()+2);i++){
                probe(axis,tip.add(out.mul(i)));
                probe(axis,tip.add(side(out).mul(i)));
                probe(axis,tip.add(side(out).mul(-i)));
            }
        }
    }

    private void probe(RoadAxis drawn,V point){
        var seed=read(world,point,searchHeight);
        if(seed==null)return;
        V hit=seed.point();
        var cell=BlockPos.containing(hit.x(),hit.y()-.5,hit.z());
        if(!attempted.add(cell))return;
        for(var previous:overlaps){
            var near=previous.nearest(hit);
            if(near.distance()<=previous.half()+.75&&Math.abs(near.position().y()-hit.y())<1)return;
        }
        for(var axis:known){
            if(!axis.route.existing())continue;
            var near=axis.nearest(hit);
            if(near.distance()<=axis.half()+.75&&Math.abs(near.position().y()-hit.y())<1)return;
        }
        var found=trace(new V(cell.getX()+.5,hit.y(),cell.getZ()+.5));
        if(found==null)return;
        var measured=new RoadAxis(found);
        // A previously built copy of the route can cover the entire new centre line.
        // Compare both direction and elevation before discarding parallel overlaps.
        for(var axis:known){
            var near=axis.nearest(hit);
            if(Math.abs(near.position().y()-hit.y())>=1||near.distance()>axis.half()+1)continue;
            var touch=measured.nearest(hit);
            if(Math.abs(axis.dir(near.s()).dot(measured.dir(touch.s())))<.95)continue;
            int shared=0;
            for(var p:found.points()){
                var match=axis.nearest(p);
                if(match.distance()<1.5&&Math.abs(match.position().y()-p.y())<1)shared++;
            }
            if(shared>=3){
                overlaps.add(measured);
                return;
            }
        }
        var links=new RoadJunctions(Design.empty(),List.of(drawn,measured)).links;
        if(links.isEmpty())return;
        var closest=measured.nearest(hit);
        if(links.stream().noneMatch(link->link.node().center().sub(closest.position()).horizontal()<found.profile().width()+6))return;
        routes.add(found);
        known.add(measured);
    }

    // Across a road the shortest chord approximates its width. Re-centre the
    // section and use neighbouring centres to remove the angular quantization.
    private Route trace(V seed){
        Row best=null;
        V normal=null;
        for(int k=0;k<16;k++){
            double angle=k*Math.PI/16;
            V direction=new V(Math.cos(angle),0,Math.sin(angle));
            var test=row(world,seed,direction);
            if(test!=null&&(best==null||test.width()<best.width())){
                best=test;
                normal=direction;
            }
        }
        if(best==null||best.width()<2||best.width()>96)return null;
        V center=best.center();
        V along=side(normal);
        for(int i=0;i<2;i++){
            double distance=Math.max(6,best.width());
            var a=row(world,center.sub(along.mul(distance)),side(along));
            var b=row(world,center.add(along.mul(distance)),side(along));
            if(a==null&&b==null)return null;
            V delta=flat((b==null?center:midpoint(b)).sub(a==null?center:midpoint(a)));
            if(delta.horizontal()<2)return null;
            along=delta.unit();
            best=row(world,center,side(along));
            if(best==null)return null;
            center=midpoint(best);
        }
        if((Math.abs(along.x())>Math.abs(along.z())?along.x():along.z())<0)along=along.mul(-1);
        normal=side(along);
        best=row(world,center,normal);
        if(best==null)return null;
        var rows=new ArrayList<Row>();
        rows.add(best);
        for(int sign:new int[]{-1,1}){
            V last=best.center(),dir=along;
            for(int step=1;step<=18;step++){
                var next=row(world,last.add(dir.mul(4*sign)),side(dir));
                if(next==null||Math.abs(next.width()-best.width())>2)break;
                V advance=flat(next.center().sub(last)).mul(sign);
                if(advance.dot(dir)<2||Math.abs(advance.dot(side(dir)))>2)break;
                if(sign<0)rows.addFirst(next);else rows.add(next);
                last=next.center();
                dir=dir.lerp(advance.unit(),.5).unit();
            }
        }
        int width=rows.stream().mapToInt(Row::width).sorted().skip(rows.size()/2).findFirst().orElseThrow();
        if(width<2||rows.size()<4||(rows.size()-1)*4<width*1.25)return null;
        var points=rows.stream().map(Row::center).toList();
        int left=walk(rows,-1),right=walk(rows,1);
        return new Route(routes.size()+1,points,profile(rows,width,left,right),Flow.BOTH,false,false,true,0);
    }

    private static V midpoint(Row row){
        var first=row.cells().getFirst().point();
        var last=row.cells().getLast().point();
        return new V((grid(first.x())+grid(last.x())+1)*.5,row.center().y(),(grid(first.z())+grid(last.z())+1)*.5);
    }

    private int walk(List<Row> rows,int sign){
        var widths=new ArrayList<Integer>();
        for(int i=1;i+1<rows.size();i++){
            V forward=flat(rows.get(i+1).center().sub(rows.get(i-1).center())).unit();
            V direction=side(forward).mul(sign);
            var row=rows.get(i);
            int width=0;
            for(int n=1;n<=12;n++){
                V p=row.center().add(direction.mul((row.width()-1)*.5+n));
                var pos=BlockPos.containing(p.x(),p.y()-.5,p.z());
                var state=world.apply(pos);
                if(!pavement(state)&&!(world.apply(pos.above()).getBlock() instanceof SlabBlock))break;
                width++;
            }
            widths.add(width);
        }
        Collections.sort(widths);
        return widths.get(widths.size()/2);
    }

    static boolean pavement(BlockState state){
        return state.is(Blocks.SMOOTH_STONE)||state.is(Blocks.STONE_BRICKS)
            ||state.is(Blocks.POLISHED_ANDESITE)||state.getBlock() instanceof SlabBlock;
    }
}
