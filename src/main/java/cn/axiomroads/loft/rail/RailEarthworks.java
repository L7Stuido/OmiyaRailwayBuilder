package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import java.util.function.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** The same incremental slope tiler discovers survey columns and builds the saved plan. */
final class RailEarthworks {
    record Unit(boolean fill,List<RailRequest.Seed> seeds,int bottom,int top,int rise,int run,boolean fallback) {}
    private record Part(Unit unit,int side,int level,double from,double to) {}
    private record Tile(Part part,Map<GridLine.Cell,ConnectedLoft.Voxel> cells,List<BlockState> palette,
                        double height,List<RailTerrainSurface.Probe> probes) {}
    interface Sink {void put(BlockPos p,BlockState state,double sourceY);}
    final RailRequest request;final RailPath path;final RailTerrain.Selection selection;final RailTemplate template;
    final double sourceCenter,targetCenter,railY,heightShift;
    final ArrayDeque<Part> pending=new ArrayDeque<>();
    final Map<Long,Integer> clearFrom=new LinkedHashMap<>();
    Tile tile;long work;int layers;

    RailEarthworks(RailRequest r,RailPath path,RailTerrain.Selection selection) {
        request=r;this.path=path;this.selection=selection;template=selection.config().earthworks();
        sourceCenter=RailTerrain.center(template)+template.pivot();targetCenter=RailTerrain.center(r.base());
        railY=RailTerrain.railHeight(r.base());heightShift=RailTerrain.alignment(r.base(),template).height();
        for(boolean fill:new boolean[]{true,false}) {
            var unit=unit(template,fill);
            if(unit.seeds().isEmpty()) {
                for(var part:selection.segments())if(part.kind()==RailTerrain.Kind.CUT||part.kind()==RailTerrain.Kind.FILL)
                    for(double s=part.start()+.5;s<part.end();s++)for(int side:new int[]{-1,1}) {
                        double x=side<0?-r.base().pivot():r.base().width()-r.base().pivot()-1;
                        var p=BlockPos.containing(RailPlan.vec(path.offset(s,x,0)));var ground=selection.surface().at(p.getX(),p.getZ());
                        if(ground==null)continue;
                        int deck=(int)Math.floor(path.at(s).y()+railY-1);
                        boolean needed=fill?ground.top()<deck:ground.top()>deck;
                        require(!needed,String.format(Locale.ROOT,"里程 %.1fm %s侧需要%s，但护坡模板缺少%s单元",s,side<0?"左":"右",fill?"填方":"挖方",fill?"东侧轨道以下填方":"西侧轨道以上挖方"));
                    }
                continue;
            }
            for(int side:new int[]{-1,1})for(var part:selection.segments())if(part.kind()==RailTerrain.Kind.CUT||part.kind()==RailTerrain.Kind.FILL)
                pending.add(new Part(unit,side,0,part.start(),part.end()));
        }
    }
    static Unit unit(RailTemplate t,boolean fill) {
        double center=RailTerrain.center(t)+t.pivot(),rail=RailTerrain.railHeight(t);
        var seeds=t.seeds().stream().filter(RailTerrainWorks::structure).filter(s->!s.state().is(Blocks.STRUCTURE_VOID))
            .filter(s->fill?s.x()>=center&&s.y()<rail:s.x()<=center&&s.y()>=rail).toList();
        int bottom=seeds.stream().mapToInt(RailRequest.Seed::y).min().orElse(0),top=seeds.stream().mapToInt(RailRequest.Seed::y).max().orElse(0);
        int rise=Math.max(1,top-bottom+1);
        // Follow the exposed face: eastmost fill edge, innermost (eastmost) cut edge.
        // Extrapolate one row at the seam, so a diagonal unit joins its next copy.
        double first=seeds.stream().filter(s->s.y()==(fill?top:bottom)).mapToInt(RailRequest.Seed::x).max().orElse(0);
        double last=seeds.stream().filter(s->s.y()==(fill?bottom:top)).mapToInt(RailRequest.Seed::x).max().orElse(0);
        double delta=fill?last-first:first-last;
        int run=rise==1?0:Math.max(0,(int)Math.round(delta*rise/(rise-1)));
        // A vertical/one-row selection cannot specify a usable slope. Continue
        // it at 1:1, including each row inside the unit, instead of a sheer wall.
        return new Unit(fill,seeds,bottom,top,rise,run==0?rise:run,run==0);
    }
    private int ratio(Unit u){return selection.config().slopeRise()>0?selection.config().slopeRise():u.fallback()?1:0;}
    private int faceX(Unit u,int y){return u.seeds().stream().filter(s->s.y()==y).mapToInt(RailRequest.Seed::x).max().orElseThrow();}
    private int rowShift(Unit u,int level,int y) {
        int ratio=ratio(u),direction=u.fill()?1:-1;
        if(ratio==0)return direction*level*u.run();
        int firstY=u.fill()?u.top():u.bottom(),progress=u.fill()?u.top()-y:y-u.bottom();
        int nativeProgress=direction*(faceX(u,y)-faceX(u,firstY));
        return direction*((level*u.rise()+progress)/ratio-nativeProgress);
    }
    private double face(Unit u,int level) {
        int y=u.fill()?u.bottom():u.top();
        return Math.abs(faceX(u,y)+rowShift(u,level,y)-sourceCenter);
    }
    boolean done(){return tile==null&&pending.isEmpty();}
    private ConnectedLoft.Frame frame(double s,double lateral,double height) {
        var p=path.offset(s,lateral,height);var t=path.frame(s,0,0,false,0).tangent();
        return new ConnectedLoft.Frame(s,new GridLine.Point(p.x(),p.y(),p.z()),Math.atan2(t.x(),t.z()));
    }
    private void prepare() {
        if(tile!=null||pending.isEmpty())return;
        var part=pending.remove();var u=part.unit();
        require(part.level()<1024,"护坡续接未到达地面，请检查单元坡向或缩短施工区段");
        boolean mirror=u.fill()?part.side()<0:part.side()>0;
        long travel=(long)part.level()*u.rise();require(travel<=RailPlan.BLOCK_LIMIT,"护坡向外续接超过计算预算，请检查单元坡向");
        double shiftY=heightShift+(u.fill()?-1:1)*part.level()*u.rise();
        var data=new HashMap<GridLine.Cell,BlockState>();
        var rows=new HashMap<Long,List<RailRequest.Seed>>();
        for(var s:u.seeds())rows.computeIfAbsent(((long)s.z()<<32)|(s.y()&0xffffffffL),k->new ArrayList<>()).add(s);
        for(var row:rows.values()) {
            int dx=rowShift(u,part.level(),row.getFirst().y());
            for(var s:row){int x=s.x()+dx;data.put(new GridLine.Cell(mirror?template.width()-1-x:x,s.y(),s.z()),mirror?s.state().mirror(Mirror.FRONT_BACK):s.state());}
            var edge=row.stream().max(Comparator.comparingInt(RailRequest.Seed::x)).orElseThrow();
            if(!u.fill())for(int x=edge.x()+dx+1;x<=Math.floor(sourceCenter);x++) {
                require(data.size()<RailPlan.BLOCK_LIMIT,"护坡单层开挖范围过大，请缩小单元");
                data.put(new GridLine.Cell(mirror?template.width()-1-x:x,edge.y(),edge.z()),Blocks.AIR.defaultBlockState());
            }
            // Lower fill tiers retain a solid backing all the way to the rail centre.
            if(u.fill()) {
                var inner=row.stream().min(Comparator.comparingInt(RailRequest.Seed::x)).orElseThrow();
                for(int x=(int)Math.ceil(sourceCenter);x<inner.x()+dx;x++) {
                    require(data.size()<RailPlan.BLOCK_LIMIT,"护坡单层填方范围过大，请缩小单元");
                    data.put(new GridLine.Cell(mirror?template.width()-1-x:x,inner.y(),inner.z()),mirror?inner.state().mirror(Mirror.FRONT_BACK):inner.state());
                }
            }
        }
        require((work+=data.size())<=12_000_000,"护坡续接超过计算预算，请分段施工");
        // Expanded backing/clearance can extend beyond the saved selection. Rebase
        // the sparse cells instead of allocating the template's empty volume.
        int minX=data.keySet().stream().mapToInt(GridLine.Cell::x).min().orElse(0),maxX=data.keySet().stream().mapToInt(GridLine.Cell::x).max().orElse(0);
        int width=maxX-minX+1,pivot=(width-1)/2;
        var palette=new ArrayList<BlockState>();palette.add(Blocks.AIR.defaultBlockState());var indices=new HashMap<BlockState,Integer>();var ids=new HashMap<GridLine.Cell,Integer>();
        data.forEach((p,s)->ids.put(new GridLine.Cell(p.x()-minX,p.y(),p.z()),s.isAir()?-1:indices.computeIfAbsent(s,k->{palette.add(k);return palette.size()-1;})));
        double mirroredCenter=mirror?template.width()-1-sourceCenter:sourceCenter;
        double lateral=targetCenter-mirroredCenter+minX+pivot;
        var loft=new ConnectedLoft(new LoftTemplate(width,template.height(),template.depth(),ids,0),RailPlan.BLOCK_LIMIT,true);
        var last=frame(part.from(),lateral,shiftY);
        for(double s=part.from()+.25;s<part.to();s+=.25){var next=frame(s,lateral,shiftY);loft.segment(last,next);last=next;}
        loft.segment(last,frame(part.to(),lateral,shiftY));
        var cells=loft.finish().voxels();require((work+=cells.size())<=12_000_000,"护坡续接超过计算预算，请分段施工");
        var probes=new LinkedHashMap<Long,RailTerrainSurface.Probe>();
        for(var e:cells.entrySet()) {
            var p=e.getKey();long key=RailTerrainSurface.key(p.x(),p.z());var old=probes.get(key);
            int low=p.y()-2,high=p.y()+2;
            probes.put(key,new RailTerrainSurface.Probe(p.x(),p.z(),old==null?low:Math.min(low,old.low()),old==null?high:Math.max(high,old.high()),e.getValue().station()));
        }
        // Outer-edge decisions need continuous coverage too, including fractional
        // endpoints and a one-voxel raster halo supplied by the same probe builder.
        double edge=targetCenter+part.side()*face(u,part.level());
        int edgeY=(int)Math.floor(shiftY+(u.fill()?u.bottom():u.top()));
        for(double s=part.from();s<=part.to()+1e-8;s=Math.min(part.to(),s+.5)) {
            var p=BlockPos.containing(RailPlan.vec(path.offset(s,edge,edgeY)));long key=RailTerrainSurface.key(p.getX(),p.getZ());var old=probes.get(key);
            probes.put(key,new RailTerrainSurface.Probe(p.getX(),p.getZ(),old==null?p.getY()-2:Math.min(old.low(),p.getY()-2),old==null?p.getY()+2:Math.max(old.high(),p.getY()+2),s));
            if(s>=part.to())break;
        }
        tile=new Tile(part,cells,palette,shiftY,List.copyOf(probes.values()));
    }
    List<RailTerrainSurface.Probe> missing(Predicate<RailTerrainSurface.Probe> covered) {
        prepare();return tile==null?List.of():tile.probes().stream().filter(p->!covered.test(p)).toList();
    }
    void step(RailTerrainSurface surface,Sink sink) {
        prepare();if(tile==null)return;
        var part=tile.part();var unit=part.unit();
        if(sink!=null)for(var e:tile.cells().entrySet()) {
            var c=e.getKey();var v=e.getValue();var p=new BlockPos(c.x(),c.y(),c.z());var ground=surface.at(c.x(),c.z());
            require(ground!=null,"护坡续接落点缺少地形高度，请重新勘测："+p.toShortString());
            double deck=path.at(Math.clamp(v.station(),0,path.length())).y()+railY-1;
            if(unit.fill()?(ground.top()>=Math.floor(deck)||p.getY()<ground.top()||p.getY()>Math.floor(deck)):(ground.top()<=Math.floor(deck)||p.getY()>ground.top()))continue;
            var state=v.state()==-1?Blocks.AIR.defaultBlockState():tile.palette().get(v.state()).rotate(Rotation.values()[Math.floorMod((int)Math.round(-v.yaw()/(Math.PI/2)),4)]);
            sink.put(p,state,v.sourceY()+tile.height());
            clearFrom.merge(RailTerrainSurface.key(c.x(),c.z()),p.getY()+(state.isAir()?0:1),Math::min);
        }
        double edge=targetCenter+part.side()*face(unit,part.level());
        double edgeY=tile.height()+(unit.fill()?unit.bottom():unit.top());
        // Continue only those metre intervals whose current outer face has not
        // met the ground. A distant second hillside cannot restart a finished slope.
        double begin=-1;
        for(double a=part.from();a<part.to()-1e-8;) {
            double b=Math.min(part.to(),a+1);boolean more=false;
            for(double s:new double[]{a,(a+b)/2,b}) {
                var p=BlockPos.containing(RailPlan.vec(path.offset(s,edge,edgeY)));var ground=surface.at(p.getX(),p.getZ());
                require(ground!=null,"护坡续接边界未勘测："+p.toShortString());
                more|=unit.fill()?ground.top()==Integer.MIN_VALUE||ground.top()<p.getY():ground.top()>=p.getY()+1;
            }
            if(more&&begin<0)begin=a;
            if(!more&&begin>=0){pending.add(new Part(unit,part.side(),part.level()+1,begin,a));begin=-1;}
            a=b;
        }
        if(begin>=0)pending.add(new Part(unit,part.side(),part.level()+1,begin,part.to()));
        layers=Math.max(layers,part.level()+1);tile=null;
    }
}
