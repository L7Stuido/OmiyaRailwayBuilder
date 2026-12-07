package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.*;
import com.simibubi.create.content.trains.track.ITrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Earthworks and discrete civil structures, using only the authoritative survey. */
final class RailTerrainWorks {
    private final RailPlan plan;
    private final RailRequest request;
    private final RailTerrain.Config config;
    private final RailTerrainSurface surface;
    private long work;
    RailTerrainWorks(RailPlan p,RailRequest r){plan=p;request=r;config=p.terrain.config();surface=p.terrain.surface();}
    static boolean structure(RailRequest.Seed s){return !(s.state().getBlock() instanceof ITrackBlock)&&!s.state().is(Blocks.STRUCTURE_VOID);}
    static void validate(RailTemplate t) {
        for(var s:t.seeds())if(structure(s))require(!RailStructures.isElectrical(s.state())&&!RailPWConfig.isPW(s.state())&&!RailTemplate.isStrut(s.state().getBlock()),
            "辅助模板「"+t.name()+"」用于土建结构；接触网请保存在普通路基、桥梁或隧道模板中");
    }
    void build() {
        if(config.earthworks()!=null)earthworks(config.earthworks());
        if(config.pier()!=null)piers(config.pier());
        if(config.portal()!=null)portals(config.portal());
        require(plan.blocks.size()<=RailPlan.BLOCK_LIMIT,"土建与线路合计超过 1000000 方块，请分段施工");
    }
    private record Raster(Map<GridLine.Cell,ConnectedLoft.Voxel> cells,List<BlockState> palette,double shiftY) {}
    private Raster raster(RailTemplate t,Map<GridLine.Cell,BlockState> source,int empty,double lateral,double vertical,double from,double to,double phase) {
        var palette=new ArrayList<BlockState>();palette.add(Blocks.AIR.defaultBlockState());var ids=new HashMap<BlockState,Integer>();var data=new HashMap<GridLine.Cell,Integer>();
        for(var e:source.entrySet()){var state=e.getValue();data.put(e.getKey(),state.isAir()?-1:state.is(Blocks.STRUCTURE_VOID)?0:ids.computeIfAbsent(state,k->{palette.add(k);return palette.size()-1;}));}
        var loft=new ConnectedLoft(new LoftTemplate(t.width(),t.height(),t.depth(),data,empty),RailPlan.BLOCK_LIMIT,true);
        var last=frame(from,phase,lateral,vertical);
        for(double s=from+.25;s<to;s+=.25){var next=frame(s,phase,lateral,vertical);loft.segment(last,next);last=next;}
        loft.segment(last,frame(to,phase,lateral,vertical));
        return new Raster(loft.finish().voxels(),palette,vertical);
    }
    private ConnectedLoft.Frame frame(double s,double phase,double lateral,double vertical) {
        var p=plan.path.offset(s,lateral,vertical);var t=plan.path.frame(s,0,0,false,0).tangent();
        return new ConnectedLoft.Frame(s-phase,new GridLine.Point(p.x(),p.y(),p.z()),Math.atan2(t.x(),t.z()));
    }
    private static Rotation rotation(double yaw){return Rotation.values()[Math.floorMod((int)Math.round(-yaw/(Math.PI/2)),4)];}
    private static BlockPos pos(GridLine.Cell p){return new BlockPos(p.x(),p.y(),p.z());}
    private RailTerrainSurface.Column ground(BlockPos p) {
        var column=surface.at(p.getX(),p.getZ());
        require(column!=null,"土建落点缺少地形高度，请重新勘测："+p.toShortString());return column;
    }
    private void put(BlockPos p,BlockState state,double sourceY,boolean overlay) {
        require(++work<=12_000_000,"土建生成超过计算预算，请分段施工");
        if(overlay||!plan.blocks.containsKey(p)||plan.blocks.get(p).isAir()) {
            plan.blocks.put(p,state);
            if(!state.isAir())plan.baseSourceY.put(p,sourceY);
        }
        require(plan.blocks.size()<=RailPlan.BLOCK_LIMIT,"土建与线路合计超过 1000000 方块，请分段施工");
    }
    private void earthworks(RailTemplate t) {
        var tiler=new RailEarthworks(request,plan.path,plan.terrain);
        while(!tiler.done()) {
            var missing=tiler.missing(p->surface.at(p.x(),p.z())!=null);
            require(missing.isEmpty(),"护坡续接范围缺少地形高度，请重新勘测");
            tiler.step(surface,(p,state,sourceY)->{
                put(p,state,sourceY,false);
                if(!state.isAir()&&state.equals(plan.blocks.get(p)))plan.earthworkBlocks.add(p);
            });
        }
        var clearFrom=tiler.clearFrom;
        plan.notices.add("挖填方护坡：按地形续接，最多 "+tiler.layers+" 层单元");
        // The rail corridor must also be open when a fill profile is below an
        // already supported bed and contributes no solid at the centre.
        var corridor=new RailTemplate("挖填方净空",List.of(new RailRequest.Seed(0,0,0,Blocks.STONE.defaultBlockState())),request.base().width(),1,List.of());
        var air=new HashMap<GridLine.Cell,BlockState>();
        require(corridor.width()<=RailPlan.BLOCK_LIMIT,"挖填方净空超过施工预算，请缩小模板");
        for(int x=0;x<corridor.width();x++)air.put(new GridLine.Cell(x,0,0),Blocks.AIR.defaultBlockState());
        for(var section:plan.terrain.segments())if(section.kind()==RailTerrain.Kind.FILL||section.kind()==RailTerrain.Kind.CUT) {
            var raster=raster(corridor,air,0,0,RailTerrain.railHeight(request.base()),section.start(),section.end(),0);
            for(var cell:raster.cells().keySet())clearFrom.merge(RailTerrainSurface.key(cell.x(),cell.z()),cell.y(),Math::min);
        }
        // Clear to the server-sampled highest column, including distant overhead
        // blocks. Never erase this plan's bed/walls; later electrical passes may
        // replace the mask with their own supported nodes.
        for(var entry:clearFrom.entrySet()) {
            int x=(int)(entry.getKey()>>32),z=(int)(long)entry.getKey();
            var column=ground(new BlockPos(x,entry.getValue(),z));
            for(int y=entry.getValue();y<=column.high();y++)put(new BlockPos(x,y,z),Blocks.AIR.defaultBlockState(),0,false);
        }
    }
    private Map<GridLine.Cell,BlockState> structureSource(RailTemplate t,boolean reverse,boolean air) {
        var source=new HashMap<GridLine.Cell,BlockState>();
        for(var s:t.seeds()) {
            var state=s.state();
            if(state.getBlock() instanceof ITrackBlock)state=Blocks.STRUCTURE_VOID.defaultBlockState();
            else if(reverse)state=state.rotate(Rotation.CLOCKWISE_180);
            source.put(new GridLine.Cell(reverse?t.width()-1-s.x():s.x(),s.y(),reverse?t.depth()-1-s.z():s.z()),state);
        }
        return source;
    }
    private void portals(RailTemplate t) {
        var shift=RailTerrain.alignment(request.base(),t);double center=RailTerrain.center(t),target=RailTerrain.center(request.base());
        for(var part:plan.terrain.segments())if(part.kind()==RailTerrain.Kind.TUNNEL) {
            require(part.end()-part.start()>=2*(t.depth()-1),"隧道区段不足以放置两端洞门，请缩短洞门模板");
            for(boolean reverse:new boolean[]{false,true}) {
                double from=reverse?part.end()-(t.depth()-1):part.start(),to=reverse?part.end():part.start()+t.depth()-1;
                double lateral=reverse?target+center-(t.width()-1-2*t.pivot()):shift.lateral();
                var raster=raster(t,structureSource(t,reverse,true),-1,lateral,shift.height(),from,to,from);
                for(var e:raster.cells().entrySet()) {
                    var v=e.getValue();put(pos(e.getKey()),v.state()==-1?Blocks.AIR.defaultBlockState():raster.palette().get(v.state()).rotate(rotation(v.yaw())),v.sourceY()+shift.height(),true);
                }
                plan.notices.add("隧道口："+Math.round(reverse?part.end():part.start())+"m（"+(reverse?"反向":"正向")+"）");
            }
        }
    }
    private void piers(RailTemplate t) {
        require(!surface.columns().isEmpty(),"桥柱缺少高度勘测，请重新勘测");
        var shift=RailTerrain.alignment(request.base(),t);int bottom=t.seeds().stream().filter(RailTerrainWorks::structure).filter(s->!s.state().is(Blocks.STRUCTURE_VOID)).mapToInt(RailRequest.Seed::y).min().orElseThrow(()->new IllegalArgumentException("桥柱模板没有结构方块"));
        int placed=0,skipped=0;double half=(t.depth()-1)/2.0;
        for(var part:plan.terrain.segments())if(part.kind()==RailTerrain.Kind.BRIDGE) {
            double first=part.start()+Math.min(config.pierSpacing()/2.0,(part.end()-part.start())/2);
            for(double s=first;s<part.end();s+=config.pierSpacing()) {
                if(s-half<part.start()||s+half>part.end()){skipped++;continue;}
                var raster=raster(t,structureSource(t,false,false),0,shift.lateral(),shift.height(),s-half,s+half,s-half);
                var feet=new LinkedHashMap<BlockPos,BlockState>();boolean valid=true;
                double deck=plan.path.at(s).y()+RailTerrain.railHeight(request.base())-1;
                for(var e:raster.cells().entrySet())if(e.getValue().sourceY()==bottom&&e.getValue().state()>0) {
                    var p=pos(e.getKey());var column=ground(p);double height=Math.floor(deck)-column.top();
                    if(column.top()==Integer.MIN_VALUE||height<config.pierMin()||height>config.pierMax()){valid=false;break;}
                    feet.put(p,raster.palette().get(e.getValue().state()).rotate(rotation(e.getValue().yaw())));
                }
                if(!valid||feet.isEmpty()){skipped++;continue;}
                for(var e:raster.cells().entrySet())if(e.getValue().state()>0) {
                    var p=pos(e.getKey());var c=ground(p);if(c.top()!=Integer.MIN_VALUE&&p.getY()<c.top()-config.embed()+1)continue;
                    var v=e.getValue();put(p,raster.palette().get(v.state()).rotate(rotation(v.yaw())),v.sourceY()+shift.height(),false);
                }
                for(var e:feet.entrySet()) {
                    var p=e.getKey();int until=ground(p).top()-config.embed()+1;
                    for(int y=p.getY()-1;y>=until;y--)put(new BlockPos(p.getX(),y,p.getZ()),e.getValue(),bottom+shift.height()-(p.getY()-y),false);
                }
                placed++;
            }
        }
        plan.notices.add("桥柱："+placed+" 组；"+skipped+" 组因高度范围、地面未检出或区段边界跳过");
    }
}
