package cn.axiomroads.loft.rail;

import com.copycatsplus.copycats.foundation.copycat.ICopycatBlockEntity;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.ITrackBlock;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.world.level.Level;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** OmiyaPlus's canted roller profile, with a double-precision, winding-independent rasterizer. */
final class RailPaver {
    private record Fill(BlockPos pos,int layers,BlockState material,int priority) {}
    private record Span(BezierConnection curve,double sourceY) {}
    private record Cap(double top,BlockState material,int priority) {}
    private static BlockState layer() {
        require(net.neoforged.fml.ModList.get().isLoaded("copycats"),"坡道填隙需要安装 Copycats+（伪装猫）");
        var layer=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("copycats:copycat_layer")).defaultBlockState();
        require(!layer.isAir()&&layer.hasProperty(BlockStateProperties.LAYERS),"Copycats+ 伪装板接口不兼容");
        return layer.setValue(BlockStateProperties.FACING,Direction.UP);
    }
    private static List<Span> spans(RailPlan plan) {
        var spans=new ArrayList<Span>();
        for(var curve:plan.curves)spans.add(new Span(curve,plan.curveSourceY.get(curve)));
        // The native graph contains a one-metre straight through every track node.
        for(var node:plan.nodes.values())spans.add(new Span(new BezierConnection(Couple.create(node.pos(),node.pos().south()),
            Couple.create(RailPlan.vec(node.center().sub(node.tangent().mul(.5))),RailPlan.vec(node.center().add(node.tangent().mul(.5)))),
            Couple.create(RailPlan.vec(node.tangent()),RailPlan.vec(node.tangent().mul(-1))),Couple.create(RailPlan.vec(node.normal()),RailPlan.vec(node.normal())),true,false,((com.simibubi.create.content.trains.track.ITrackBlock)node.state().getBlock()).getMaterial()),plan.nodeSourceY.get(node.pos())));
        return spans;
    }
    private static BlockState material(RailPaving settings,int offset) {
        return offset==0?settings.center():offset<0?settings.left():settings.right();
    }
    /** Shape only ordinary solid template ballast which would protrude into the rails.
     * Keep the designed rail elevation instead of raising the entire route for one stair. */
    static void prepareBed(RailPlan plan,RailPaving settings) {
        var layer=layer();
        Map<Double,Map<Long,Cap>> caps=new HashMap<>();
        var spans=spans(plan);
        if(spans.stream().noneMatch(s->needsInfill(s.curve())))return;
        for(var span:spans) {
            var columns=caps.computeIfAbsent(span.sourceY(),k->new HashMap<>());
            double margin=.02;
            // Conservative envelope for the half-cell width and clearance probe.
            // Tiny grades need only a tiny allowance; cant needs more at the low edge.
            var local=RailPlan.localCurve(span.curve());
            for(int i=0;i<=16;i++) {
                var n=local.getNormal(i/16d).normalize();
                margin=Math.max(margin,.02+.65*(Math.abs(n.x)+Math.abs(n.z))/Math.max(.5,Math.abs(n.y)));
            }
            for(int offset=-settings.sideWidth();offset<=settings.sideWidth();offset++) {
                var material=material(settings,offset);
                for(var e:surface(span.curve(),offset).entrySet()) {
                    var cap=new Cap(Math.floor((e.getValue()+1-margin)*8+1e-7)/8,material,Math.abs(offset));
                    columns.merge(e.getKey(),cap,(a,b)->new Cap(Math.min(a.top(),b.top()),
                        a.priority()<=b.priority()?a.material():b.material(),Math.min(a.priority(),b.priority())));
                }
            }
        }
        for(var e:plan.baseSourceY.entrySet()) {
            var pos=e.getKey();var state=plan.blocks.get(pos);
            if(state==null||state.isAir()||state.hasBlockEntity()||!state.getFluidState().isEmpty()
                ||!state.isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,pos))continue;
            Cap chosen=null;
            for(var height:caps.entrySet())if(e.getValue()<height.getKey()-1e-6) {
                var cap=height.getValue().get(ChunkPos.asLong(pos.getX(),pos.getZ()));
                if(cap!=null&&(chosen==null||cap.top()<chosen.top()))chosen=cap;
            }
            if(chosen==null||pos.getY()+1<=chosen.top()+1e-7)continue;
            int layers=(int)Math.floor((chosen.top()-pos.getY())*8+1e-7);
            if(layers<=0)plan.blocks.put(pos,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            else {
                plan.blocks.put(pos,layer.setValue(BlockStateProperties.LAYERS,Math.min(8,layers)));
                plan.pavingMaterials.put(pos,chosen.material());
            }
        }
    }
    static void plan(RailPlan plan,RailPaving settings) {
        var layer=layer();
        Map<BlockPos,Fill> fills=new LinkedHashMap<>();
        // Once any graded/canted span requires a shaped bed, include horizontal
        // spans too: their fractional altitude can still leave a long empty gap.
        var spans=spans(plan);
        if(plan.trackLift<=1e-6&&spans.stream().noneMatch(s->needsInfill(s.curve())))return;
        for(var span:spans) {
            var curve=span.curve();
            for(int offset=-settings.sideWidth();offset<=settings.sideWidth();offset++) {
                collect(fills,surface(curve,offset),material(settings,offset),Math.abs(offset));
            }
        }
        // Clearance can lift the rails by more than one voxel. Join the entire gap to
        // the generated bed, without extending free-standing tracks down to terrain.
        Map<Long,NavigableSet<Integer>> bed=new HashMap<>();
        // Structural placement can relocate ordinary mast feet after the base sweep.
        // Provenance includes those old cells; only retained blocks support infill.
        for(var entry:plan.blocks.entrySet()) {
            var pos=entry.getKey();
            if(plan.baseSourceY.containsKey(pos)&&!entry.getValue().isAir())
                bed.computeIfAbsent(ChunkPos.asLong(pos.getX(),pos.getZ()),k->new TreeSet<>()).add(pos.getY());
        }
        for(var fill:List.copyOf(fills.values())) {
            var column=bed.get(ChunkPos.asLong(fill.pos().getX(),fill.pos().getZ()));
            Integer below=column==null?null:column.floor(fill.pos().getY());
            if(below!=null)for(int y=below+1;y<fill.pos().getY();y++)add(fills,new Fill(new BlockPos(fill.pos().getX(),y,fill.pos().getZ()),8,fill.material(),fill.priority()));
        }
        emit(plan,layer,fills);
    }
    private static void collect(Map<BlockPos,Fill> fills,Map<Long,Double> heights,BlockState material,int priority){
        for(var entry:heights.entrySet()){
            double height=entry.getValue();
            int y=(int)Math.floor(height);
            int layers=(int)Math.floor((height-y)*8+1e-6);
            var pos=new BlockPos(ChunkPos.getX(entry.getKey()),y,ChunkPos.getZ(entry.getKey()));
            add(fills,new Fill(pos,8,material,priority));
            if(layers>0)add(fills,new Fill(pos.above(),layers,material,priority));
        }
    }
    private static void emit(RailPlan plan,BlockState layer,Map<BlockPos,Fill> fills){
        for(var fill:fills.values()) {
            var existing=plan.blocks.get(fill.pos());
            // Native fake/middle tracks only replace replaceable blocks. A copycat
            // surface can occupy these invisible helper cells without losing the graph.
            if(plan.nodes.containsKey(fill.pos())||plan.strutFootprint.contains(fill.pos())||existing!=null&&!existing.isAir())continue;
            plan.blocks.put(fill.pos(),layer.setValue(BlockStateProperties.FACING,Direction.UP).setValue(BlockStateProperties.LAYERS,fill.layers()));
            plan.pavingMaterials.put(fill.pos(),fill.material());
        }
        require(plan.blocks.size()<=RailPlan.BLOCK_LIMIT,"填隙后超过 1000000 个方块，请缩小宽度或分段施工");
    }
    static void existingBed(RailPlan plan,RailPaving settings){
        var layer=layer();
        var fills=new LinkedHashMap<BlockPos,Fill>();
        var routes=new ArrayList<RailExistingRoute>();
        routes.add(plan.placement().route());
        routes.addAll(plan.placement().group().peers());
        var references=new HashSet<BlockPos>();
        for(var route:routes){
            route.referencePositions(references::add);
            for(var edge:route.edges()){
                // Ordinary straight references include all intermediate track cells.
                if(!edge.straight()&&edge.start().distance(edge.end())>1e-7)
                    sweep(fills,settings,edge.from(),edge.start(),edge.end(),edge.a(),edge.b(),edge.upA(),edge.upB(),edge.handle());
                if(edge.straight()){
                    V direction=edge.a();
                    V first=edge.entry().sub(direction.mul(.5)),last=edge.exit().add(direction.mul(.5));
                    sweep(fills,settings,edge.from(),first,last,direction,edge.b(),edge.upA(),edge.upB(),first.distance(last)/3);
                }else{
                    // Native curves stop half a metre short of each node centre.
                    node(fills,settings,edge.from(),edge.entry(),edge.a(),edge.upA());
                    node(fills,settings,edge.to(),edge.exit(),edge.b().mul(-1),edge.upB());
                }
                require(fills.size()<=RailPlan.BLOCK_LIMIT,"路基规模过大，请分段补铺");
            }
        }
        fills.keySet().removeAll(references);
        emit(plan,layer,fills);
    }
    private static void node(Map<BlockPos,Fill> fills,RailPaving settings,BlockPos pos,V center,V dir,V up){
        sweep(fills,settings,pos,center.sub(dir.mul(.5)),center.add(dir.mul(.5)),dir,dir.mul(-1),up,up,1d/3);
    }
    private static void sweep(Map<BlockPos,Fill> fills,RailPaving settings,BlockPos origin,V start,V end,
                              V axisA,V axisB,V upA,V upB,double handle){
        var base=Vec3.atLowerCornerOf(origin);
        var a=RailPlan.vec(start).subtract(base);
        var d=RailPlan.vec(end).subtract(base);
        var b=a.add(RailPlan.vec(axisA).scale(handle));
        var c=d.add(RailPlan.vec(axisB).scale(handle));
        var first=RailPlan.vec(upA);
        var last=RailPlan.vec(upB);
        for(int offset=-settings.sideWidth();offset<=settings.sideWidth();offset++){
            var heights=surface(origin,a,b,c,d,offset,(t,tangent)->{
                var up=first.equals(last)?first:net.createmod.catnip.math.VecHelper.slerp((float)t,first,last);
                return tangent.cross(up.cross(tangent)).normalize();
            });
            collect(fills,heights,material(settings,offset),Math.abs(offset));
        }
    }
    static void keepOpenCells(Level level,RailPlan plan){
        int before=plan.blocks.size();
        plan.blocks.keySet().removeIf(pos->{
            if(level.isClientSide()&&level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null)return false;
            var old=level.getBlockState(pos);
            return old.getBlock() instanceof ITrackBlock||com.simibubi.create.AllBlocks.FAKE_TRACK.has(old)
                ||!old.canBeReplaced()||!old.getFluidState().isEmpty()||level.getBlockEntity(pos)!=null;
        });
        plan.pavingMaterials.keySet().retainAll(plan.blocks.keySet());
        if(before!=plan.blocks.size())plan.notices.add("已跳过 "+(before-plan.blocks.size())+" 个占用位置");
        require(!plan.blocks.isEmpty(),"所选实轨下没有可补铺的空位");
    }
    static boolean needsInfill(BezierConnection curve) {
        // Gate wholly flat routes, not individual spans of a mixed profile. Native
        // geometry, rather than the UI's first grade, decides whether shaping is needed.
        return Math.abs(curve.starts.getFirst().y-curve.starts.getSecond().y)>1e-6
            ||Math.abs(curve.axes.getFirst().y)>1e-7||Math.abs(curve.axes.getSecond().y)>1e-7
            ||curve.normals.getFirst().subtract(new Vec3(0,1,0)).lengthSqr()>1e-12
            ||curve.normals.getSecond().subtract(new Vec3(0,1,0)).lengthSqr()>1e-12;
    }
    static Map<Long,Double> surface(BezierConnection curve,int offset) {
        var origin=curve.bePositions.getFirst();var base=Vec3.atLowerCornerOf(origin);
        var a=curve.starts.getFirst().subtract(base);var d=curve.starts.getSecond().subtract(base);
        var b=a.add(curve.axes.getFirst().scale(curve.getHandleLength()));var c=d.add(curve.axes.getSecond().scale(curve.getHandleLength()));
        var local=new BezierConnection(curve.bePositions,Couple.create(a,d),curve.axes,curve.normals,true,false,curve.getMaterial());
        return surface(origin,a,b,c,d,offset,(t,tangent)->local.getNormal(t).normalize());
    }
    private interface Normal { Vec3 at(double t,Vec3 tangent); }
    private static Map<Long,Double> surface(BlockPos origin,Vec3 a,Vec3 b,Vec3 c,Vec3 d,int offset,Normal normals){
        // A cubic's derivative is bounded by three times its longest control edge.
        int count=Math.max(16,(int)Math.ceil(48*Math.max(a.distanceTo(b),Math.max(b.distanceTo(c),c.distanceTo(d)))));
        Map<Long,Double> heights=new LinkedHashMap<>();Vec3[] prior=null;
        for(int i=0;i<=count;i++) {
            double t=(double)i/count,u=1-t;
            var p=a.scale(u*u*u).add(b.scale(3*u*u*t)).add(c.scale(3*u*t*t)).add(d.scale(t*t*t));
            var tangent=b.subtract(a).scale(3*u*u).add(c.subtract(b).scale(6*u*t)).add(d.subtract(c).scale(3*t*t)).normalize();
            var normal=normals.at(t,tangent);var side=normal.cross(tangent).normalize();
            var floor=p.add(0,.1875,0).add(normal.scale(-1.175));
            var next=new Vec3[]{floor.add(side.scale(offset+.575)),floor.add(side.scale(offset-.575))};
            if(prior!=null) {triangle(heights,prior[0],next[0],next[1],origin);triangle(heights,prior[0],next[1],prior[1],origin);}
            prior=next;
        }
        heights.replaceAll((key,height)->Math.floor((height+1e-9)*16)/16);
        return heights;
    }
    private static void triangle(Map<Long,Double> heights,Vec3 a,Vec3 b,Vec3 c,BlockPos origin) {
        double bx=b.x-a.x,bz=b.z-a.z,cx=c.x-a.x,cz=c.z-a.z,det=bx*cz-bz*cx;
        if(Math.abs(det)<1e-12)return;
        for(int x=(int)Math.floor(Math.min(a.x,Math.min(b.x,c.x)));x<=Math.floor(Math.max(a.x,Math.max(b.x,c.x)));x++)
            for(int z=(int)Math.floor(Math.min(a.z,Math.min(b.z,c.z)));z<=Math.floor(Math.max(a.z,Math.max(b.z,c.z)));z++) {
                double px=x+.5-a.x,pz=z+.5-a.z,wb=(px*cz-pz*cx)/det,wc=(bx*pz-bz*px)/det;
                if(wb>=-1e-8&&wc>=-1e-8&&wb+wc<=1+1e-8) {
                    double height=origin.getY()+a.y+wb*(b.y-a.y)+wc*(c.y-a.y);
                    heights.merge(ChunkPos.asLong(x+origin.getX(),z+origin.getZ()),height,Math::min);
                }
            }
    }
    private static void add(Map<BlockPos,Fill> fills,Fill value) {
        var old=fills.get(value.pos());
        if(old==null||value.priority()<old.priority()||value.priority()==old.priority()&&value.layers()<old.layers())fills.put(value.pos(),value);
    }
    static void apply(ServerLevel level,RailPlan plan) {
        for(var entry:plan.pavingMaterials.entrySet()) {
            require(level.getBlockEntity(entry.getKey()) instanceof ICopycatBlockEntity,"伪装板实体未生成");
            var be=(ICopycatBlockEntity)level.getBlockEntity(entry.getKey());
            be.setConsumedItem(new ItemStack(entry.getValue().getBlock()));be.setMaterial(entry.getValue());be.notifyUpdate();
        }
    }
    static void check(ServerLevel level,RailPlan plan) {
        for(var entry:plan.pavingMaterials.entrySet())require(level.getBlockEntity(entry.getKey()) instanceof ICopycatBlockEntity be&&be.getMaterial().equals(entry.getValue()),"坡道填隙材质已被修改："+entry.getKey().toShortString());
    }
}
