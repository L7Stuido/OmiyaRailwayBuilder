package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.GridLine;
import cn.axiomroads.loft.core.RailPath.V;
import com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock;
import com.lhwdev.minecraft.railx.flexiTrack.*;
import com.lhwdev.minecraft.railx.RailXConfig;
import com.lhwdev.minecraft.railx.common.BezierConnectionUtils;
import com.simibubi.create.content.trains.track.*;
import com.simibubi.create.AllBlocks;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Deterministic, read-only planning; this class never accesses a live world. */
public final class RailPlan {
    public static final int BLOCK_LIMIT=1_000_000;
    // Wide repair search for long-radius curves and their electrification envelope.
    // The search remains bounded so a bad template cannot turn preview into an
    // unbounded nearest-free-cell scan.
    static final int REPAIR_HORIZONTAL=8,REPAIR_VERTICAL=4;
    static final List<BlockPos> REPAIR_OFFSETS=repairOffsets();
    private static List<BlockPos> repairOffsets() {
        var cells=new ArrayList<BlockPos>();
        for(int dy=-REPAIR_VERTICAL;dy<=REPAIR_VERTICAL;dy++)for(int dx=-REPAIR_HORIZONTAL;dx<=REPAIR_HORIZONTAL;dx++)for(int dz=-REPAIR_HORIZONTAL;dz<=REPAIR_HORIZONTAL;dz++)cells.add(new BlockPos(dx,dy,dz));
        cells.sort(Comparator.comparingDouble((BlockPos p)->p.distSqr(BlockPos.ZERO)+Math.abs(p.getY())*4));
        return List.copyOf(cells);
    }
    public int repaired;
    int tunedFrames;
    int adjustedFrames,rotatedFrames,unsupportedFrames,shortSetbackFrames;
    final List<V> spanStations=new ArrayList<>();
    final List<Integer> sectionTracks=new ArrayList<>();
    final List<Double> sectionStations=new ArrayList<>();
    record Mast(int section,int lane,V foot,double station){}
    final List<Mast> masts=new ArrayList<>();
    final Set<BlockPos> stretchPreview=new LinkedHashSet<>();
    final List<String> stretchRows=new ArrayList<>();
    /** Covers deterministic geometry before host relocation. Ignore map iteration order. */
    long spanSignature(){
        long sum=1;
        for(var entry:blocks.entrySet()){
            long key=entry.getKey().asLong()^((long)Block.getId(entry.getValue())*0x9e3779b97f4a7c15L);
            key=(key^(key>>>30))*0xbf58476d1ce4e5b9L;
            sum+=key^(key>>>27);
        }
        return sum;
    }
    final Map<BlockPos,BlockState> coveredBlocks=new LinkedHashMap<>();
    private net.minecraft.world.level.Level deckWorld;
    boolean surveyDeck(){return deckWorld!=null&&request.separatePoles();}
    boolean sturdyDeck(BlockPos pos){
        var state=coveredBlocks.getOrDefault(pos,blocks.get(pos));
        if(state==null&&surveyDeck()&&deckWorld.hasChunkAt(pos))return deckWorld.getBlockState(pos).isFaceSturdy(deckWorld,pos,net.minecraft.core.Direction.UP);
        return state!=null&&ordinary(state)&&state.isFaceSturdy(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,pos,net.minecraft.core.Direction.UP);
    }
    final Map<BlockPos,RailPose> poses=new LinkedHashMap<>();
    final Map<BlockPos,Set<BlockPos>> posedCells=new HashMap<>();
    public record Node(BlockPos pos,BlockState state,V center,V tangent,V normal) {}
    public record Wire(BlockPos from,BlockPos to) {}
    public record TerminalWire(BlockPos from,int fromId,BlockPos to,int toId) {}
    public record Strut(BlockPos from,net.minecraft.core.Direction fromFacing,BlockPos to,net.minecraft.core.Direction toFacing) {}
    public record PWPort(Vec3 contact,Vec3 tension) {}
    public record PWNode(net.minecraft.nbt.CompoundTag config,List<PWPort> ports,boolean catenary) {}
    public record ContactSpan(V from,V to,double spacing,double deviation,double fromOffset,double toOffset,double startStation,double endStation){}
    public final List<ContactSpan> contactSpans=new ArrayList<>();
    final Map<Double,Double> footClearance=new HashMap<>();
    int worstSpan=-1;
    void addContactSpan(ContactSpan span){
        if(worstSpan<0||span.deviation()>contactSpans.get(worstSpan).deviation())worstSpan=contactSpans.size();
        contactSpans.add(span);
    }
    public record PWWire(BlockPos from,BlockPos to,int port,int toPort) {public PWWire(BlockPos from,BlockPos to,int port){this(from,to,port,port);}}
    public final Map<BlockPos,PWNode> pwNodes=new LinkedHashMap<>();
    public final List<PWWire> pwWires=new ArrayList<>();
    public final List<String> notices=new ArrayList<>();
    final Map<BlockPos,UUID> pwNodeIds=new HashMap<>();
    final Map<UUID,net.minecraft.nbt.CompoundTag> pwEdgeSnapshots=new LinkedHashMap<>();
    public record Conflict(BlockPos pos,BlockState existing,BlockState incoming,String reason) {}
    public final Map<BlockPos,BlockState> pavingMaterials=new LinkedHashMap<>();
    public final Map<BlockPos,BlockState> blocks=new LinkedHashMap<>();
    final Map<BlockPos,Double> baseSourceY=new HashMap<>();
    final Set<BlockPos> earthworkBlocks=new HashSet<>();
    final Map<BlockPos,Double> nodeSourceY=new HashMap<>();
    final Map<BezierConnection,Double> curveSourceY=new IdentityHashMap<>();
    public double trackLift;
    final Map<BlockPos,BlockState> vegetationBefore=new LinkedHashMap<>();
    boolean vegetationPrepared,vegetationFromSurvey;
    int vegetationTrees,vegetationSkipped;
    final UUID editId=UUID.randomUUID();
    final Map<String,RailSeam.Port> tailPorts=new LinkedHashMap<>();
    final Map<BlockPos,PWNode> externalPW=new HashMap<>();
    final Map<BlockPos,Map<Integer,Vec3>> externalCEE=new HashMap<>();
    final Map<BlockPos,UUID> inheritedPwIds=new HashMap<>();
    RailTemplate wireTemplate(){return request.pole()==null?request.base():request.pole();}
    boolean electrifiedTemplate(){return wireTemplate().seeds().stream().anyMatch(s->RailStructures.isElectrical(s.state())||RailStructures.isPWNode(s.state()));}
    double stationOffset(){return anchors().seam()==null?0:anchors().seam().station();}
    RailSeam receipt(){
        if(tailPorts.size()>128)return null;
        var ports=new ArrayList<RailSeam.Port>();
        for(var p:tailPorts.values()){
            var node=pwNodes.get(p.pos());
            ports.add(new RailSeam.Port(p.run(),p.pos(),p.state(),node==null?p.config():node.config().copy(),p.distance(),p.sequence(),node==null?p.pose():poses.get(p.pos())));
        }
        return new RailSeam(editId,stationOffset()+path.length(),ports);
    }
    PWNode pwNode(BlockPos pos){return pwNodes.getOrDefault(pos,externalPW.get(pos));}
    final List<BlockPos> terminals=new ArrayList<>();
    public final Map<BlockPos,Node> nodes=new LinkedHashMap<>();
    final Map<BlockPos,Map<BlockPos,BezierConnection>> preservedTracks=new LinkedHashMap<>();
    public final List<BezierConnection> curves=new ArrayList<>();
    public final List<Wire> wires=new ArrayList<>();
    public final List<TerminalWire> terminalWires=new ArrayList<>();
    public final Map<BlockPos,Map<Integer,Vec3>> electricalNodes=new LinkedHashMap<>();
    public final List<Strut> struts=new ArrayList<>();
    public final Set<BlockPos> strutNodes=new LinkedHashSet<>(),strutFootprint=new LinkedHashSet<>();
    public final Set<BlockPos> holders=new LinkedHashSet<>();
    public final Set<BlockPos> concretePoles=new LinkedHashSet<>();
    public final Set<BlockPos> fakeTracks=new LinkedHashSet<>();
    public final RailPath path;
    final RailTransition transition;
    // Map edits only need fitted rails. Avoid sweeping the full bridge and tunnel on every node change.
    static List<List<V>> previewRails(RailRequest request){
        var plan=new RailPlan(request,createPath(request));
        var lines=new ArrayList<List<V>>();
        for(var curve:plan.curves){
            var points=new ArrayList<V>();
            points.add(plan.nodes.get(curve.bePositions.getFirst()).center());
            int steps=Math.max(2,(int)Math.ceil(curve.getLength()));
            for(int i=0;i<=steps;i++)points.add(point(curve.getPosition((double)i/steps)));
            points.add(plan.nodes.get(curve.bePositions.getSecond()).center());
            lines.add(points);
        }
        return lines;
    }
    private RailPlan(RailRequest r,RailPath centerline){
        request=r;terrain=null;deckWorld=null;placement=r.placement();poleCount=0;
        path=centerline;transition=new RailTransition(path,r);
        buildTracks(RailTransition.columns(r.base(),r.anchors().group().starts().size()));
        require(overlappingTracks.isEmpty(),"过渡段轨道节点重叠，请拉长过渡曲线");
    }
    double totalLength;
    int routeCount=1;
    final List<BlockPos> batchRoots=new ArrayList<>();
    final Set<BlockPos> batchJunctions=new HashSet<>();
    final Set<BlockPos> sharedDevices=new HashSet<>();
    final Set<Wire> sharedWires=new HashSet<>();
    final Set<TerminalWire> sharedTerminalWires=new HashSet<>();
    boolean junctionBuild(){return !batchJunctions.isEmpty()||anchors().start()!=null&&anchors().start().junction()||anchors().end()!=null&&anchors().end().junction();}
    public final int poleCount;
    private final RailRequest request;
    final List<net.minecraft.nbt.CompoundTag> batchRoutes=new ArrayList<>();
    List<net.minecraft.nbt.CompoundTag> routeRecords(){
        return batchRoutes.isEmpty()?List.of(RailRouteHistory.entry(this,request,terrain!=null)):batchRoutes;
    }
    private final Map<BlockPos,Conflict> conflicts=new LinkedHashMap<>();
    private final Set<BlockPos> overlappingTracks=new HashSet<>();

    public RailPlan(RailRequest r) {this(r,null,null);}
    final RailTerrain.Selection terrain;
    public RailPlan(RailRequest r,RailTerrain.Selection terrain) {
        this(r,terrain,null);
    }
    RailPlan(RailRequest input,RailTerrain.Selection terrain,net.minecraft.world.level.Level world){
        deckWorld=world;this.terrain=terrain;request=input;
        var place=input.placement();
        var tuning=place.bridge().forTemplate(terrain==null?wireTemplate():terrain.config().bridge());
        var r=tuning==place.bridge()?input:input.placement(new RailPlacement(place.route(),tuning,place.side(),place.group()));
        placement=r.placement();
        Map<String,RailRequest.Seed> rails=new LinkedHashMap<>();
        for(var seed:r.seeds()) {
            RailStructures.validateSeed(seed);
            var block=seed.state().getBlock();
            if(block instanceof ITrackBlock) {
                String key=seed.x()+":"+seed.y();
                var old=rails.putIfAbsent(key,seed);
                require(old==null||old.state().getBlock()==block&&old.offsetX()==seed.offsetX()&&old.offsetY()==seed.offsetY(),"同一轨道列包含不同材质或不同微调位置");
            }
        }
        require(!rails.isEmpty()&&rails.size()<=4,"模板需要 1～4 列 Create／RailX 轨道标记（沿本地 Z 方向）");
        require(!r.anchors().any()||r.anchors().group()!=null||r.alignment().mode()!=0&&rails.size()==1,"复线请 Ctrl 选择同侧所有末端，右键「整体续建」");
        require(r.placement().side()==RailPlacement.Side.TEMPLATE||rails.size()==1,"选择网架侧别需要单线模板");
        path=createPath(r);totalLength=path.length();
        transition=r.anchors().group()==null?null:new RailTransition(path,r);
        boolean existing=r.placement().route().active();
        require(!existing||terrain==null,"既有线施工不执行地形土建");
        if(r.pavingExisting()){
            poleCount=0;
            RailPaver.existingBed(this,r.paving());
            if(world!=null&&world.isClientSide())RailPaver.keepOpenCells(world,this);
            deckWorld=null;
            return;
        }
        var structures=new RailStructures(this,r,List.copyOf(rails.values()));
        if(!existing){
            structures.sweepBase();
            int baseRepairs=repaired;
            buildTracks(rails.values());
            if(r.paving().enabled())RailPaver.prepareBed(this,r.paving());
            trackLift=RailClearance.requiredLift(this,rails.values());
            require(!r.anchors().any()||trackLift==0,"轨基需抬高轨道 "+trackLift+" 格，与既有轨高程冲突；请降低模板轨基或提高模板轨道标记");
            if(trackLift>0) {terminals.clear();nodes.clear();curves.clear();nodeCache.clear();nodeSourceY.clear();curveSourceY.clear();overlappingTracks.clear();repaired=baseRepairs;buildTracks(rails.values());}
            for(var n:nodes.values())putBlock(n.pos,n.state);
            for(var pos:overlappingTracks)issue(pos,"两条轨道节点重叠，请增大线间距");
        }
        poleCount=structures.build();
        if(r.placement().bridge().enabled()&&tunedFrames==0&&(terrain==null||terrain.segments().stream().anyMatch(s->s.kind()==RailTerrain.Kind.BRIDGE)))issue(BlockPos.containing(vec(path.at(0))),r.placement().bridge().precise()
            ?"整架精调需要带有 P&W 柱脚及相连杆件的模板":"桥缘微调需要带有可承载桥面和固定柱脚的 P&W 横梁模板");
        terminalWires.removeIf(w->{
            boolean missing=terminalPosition(w.from(),w.fromId())==null||terminalPosition(w.to(),w.toId())==null;
            if(missing){issue(w.from(),"CEE 电线端口因模板重叠而丢失");issue(w.to(),"CEE 电线端口因模板重叠而丢失");}
            return missing;
        });
        if(!pwNodes.isEmpty()||blocks.values().stream().anyMatch(RailPWConfig::isBracket))RailPW.finish(this);
        if(!struts.isEmpty())RailStruts.planFootprint(this);
        require(blocks.size()<=BLOCK_LIMIT&&holders.size()<=8192,"放置规模超限，请缩短线路或简化模板");
        for(var c:curves) c.rasterise().forEach((xz,y)->fakeTracks.add(new BlockPos(xz.getFirst(),(int)Math.floor(y),xz.getSecond()).offset(c.bePositions.getFirst()).above()));
        require(fakeTracks.size()<=131072,"辅助轨规模超限，请分段建设");
        if(r.paving().enabled())RailPaver.plan(this,r.paving());
        if(!coveredBlocks.isEmpty())RailPWHosts.resolve(this,null);
        if(!bridgeSummary().isEmpty())notices.addFirst(bridgeSummary());
        deckWorld=null;
        baseSourceY.clear();
    }
    /** Geometry is also available when a later civil/electrical planning stage fails. */
    static RailPath createPath(RailRequest r) {
        if(r.anchors().group()!=null)return RailTransition.path(r);
        if(r.placement().route().active())return r.placement().route().geometry();
        var controls=new ArrayList<>(r.controls());Double initialHeading=null;
        if(r.alignment().mode()==3&&r.anchors().any()){
            var seed=r.seeds().stream().filter(s->s.state().getBlock() instanceof ITrackBlock).findFirst().orElseThrow();
            V entry=null,exit=null;
            for(boolean start:new boolean[]{true,false}){
                var anchor=start?r.anchors().start():r.anchors().end();
                if(anchor==null)continue;
                var tangent=start?anchor.tangent():anchor.tangent().mul(-1);
                if(start)entry=tangent;else exit=tangent;
                var side=new V(tangent.z(),0,-tangent.x()).unit();
                controls.set(start?0:controls.size()-1,anchor.center().sub(side.mul(seed.x()+seed.offsetX()-r.base().pivot())).sub(new V(0,seed.y()+seed.offsetY()-.5,0)));
            }
            return new RailPath(controls,false,0,r.alignment(),null,entry,exit);
        }
        if(r.anchors().start()!=null&&r.alignment().mode()==2) {
            var anchor=r.anchors().start();var seed=r.seeds().stream().filter(s->s.state().getBlock() instanceof ITrackBlock).findFirst().orElseThrow(()->new IllegalArgumentException("模板缺少轨道标记"));
            double lateral=seed.x()+seed.offsetX()-r.base().pivot(),height=seed.y()+seed.offsetY()-.5;
            var t=anchor.tangent();var side=new V(t.z()/t.horizontal(),0,-t.x()/t.horizontal());
            controls.set(0,anchor.center().sub(side.mul(lateral)).sub(new V(0,height,0)));initialHeading=cn.axiomroads.loft.core.RailAlignment.bearing(t);
        }
        return new RailPath(controls,r.overrideGrade(),r.grade(),r.alignment(),initialHeading);
    }
    private void buildTracks(Collection<RailRequest.Seed> rails) {
        for(var seed:rails) {
            Block converted=FlexiTrackMaterial.INSTANCE.maybeFlexible(seed.state().getBlock());
            require(converted instanceof FlexiTrackBlock,"该轨道材质没有 RailX 柔性轨道映射");
            FlexiTrackBlock block=(FlexiTrackBlock)converted;
            TreeMap<Double,Node> line=new TreeMap<>();
            var stations=new ArrayList<>(path.trackStations());
            if(request.anchors().any()) {
                double ramp=Math.min(path.length()/2,request.alignment().cantRamp());
                if(ramp>=2&&path.length()-ramp>=2) {if(request.anchors().start()!=null)addStation(stations,ramp);if(request.anchors().end()!=null)addStation(stations,path.length()-ramp);}
                stations.sort(Double::compare);
            }
            int firstCurve=curves.size();
            try{
                for(int i=1;i<stations.size();i++)fit(seed,block,line,stations.get(i-1),stations.get(i),0);
            }catch(RadiusFailure failed){
                if(transition!=null||request.alignment().mode()!=3||request.controls().size()!=2||anchors().start()==null||anchors().end()==null||path.length()>128
                    ||request.cant()!=0||anchors().start().normal().y()<.999999||anchors().end().normal().y()<.999999)throw failed;
                // Half-block rail ends shorten each native curve. Extra subdivision can tighten a crossover.
                var partial=curves.subList(firstCurve,curves.size());partial.forEach(curveSourceY::remove);partial.clear();line.clear();
                if(!fitCrossover(seed,block,line))throw failed;
            }
            terminals.add(line.lastEntry().getValue().pos());
            for(var entry:line.entrySet()) {
                var n=entry.getValue();nodeStations.put(n.pos(),entry.getKey());
                if(nodes.putIfAbsent(n.pos,n)!=null)overlappingTracks.add(n.pos);
                nodeSourceY.put(n.pos,seed.y()+seed.offsetY());
            }
        }
        require(nodes.size()<=4096,"轨道节点超过 4096 个，请分段建设");
    }
    boolean putBlock(BlockPos p,BlockState s) {
        if(!s.isAir()&&!functional(s)&&!(ordinary(s)&&blocks.containsKey(p)&&RailPWConfig.isPW(blocks.get(p))))p=resolvePosition(p,s,q->true);
        boolean fresh=!blocks.containsKey(p)||blocks.get(p).isAir()||RailPWConfig.isPW(s)&&ordinary(blocks.get(p));
        mergeBlock(blocks,p,s);
        require(blocks.size()<=BLOCK_LIMIT,"放置方块超过 1000000 个，请缩短线路或简化模板");
        return fresh;
    }
    String bridgeSummary(){
        var notes=new ArrayList<String>();
        if(adjustedFrames>0)notes.add("整架纠正 "+adjustedFrames+" 组"+(rotatedFrames>0?"（含微转 "+rotatedFrames+" 组）":""));
        if(unsupportedFrames>0)notes.add("限界内仍有柱脚悬出 "+unsupportedFrames+" 组");
        if(shortSetbackFrames>0)notes.add("已落座、退距不足 "+shortSetbackFrames+" 组");
        return String.join("，",notes);
    }
    private static void addStation(List<Double> stations,double s){if(stations.stream().allMatch(x->Math.abs(x-s)>=2))stations.add(s);}
    void putRigidBlock(BlockPos p,BlockState s) {mergeBlock(blocks,p,s);require(blocks.size()<=BLOCK_LIMIT,"放置方块超过 1000000 个");}
    BlockPos rigidModuleShift(Map<BlockPos,BlockState> module) {
        return rigidModuleShift(module,delta->true);
    }
    BlockPos rigidModuleShift(Map<BlockPos,BlockState> module,java.util.function.Predicate<BlockPos> allowed) {
        if(!request.repair())return BlockPos.ZERO;
        for(var delta:REPAIR_OFFSETS)if(allowed.test(delta)&&module.entrySet().stream().allMatch(e->{var old=blocks.get(e.getKey().offset(delta));return old==null||old.isAir()||old.equals(e.getValue())&&!functional(old)&&!old.hasBlockEntity();})) {
            if(!delta.equals(BlockPos.ZERO))repaired++;
            return delta;
        }
        return BlockPos.ZERO;
    }
    static boolean ordinary(BlockState s){return s!=null&&!s.isAir()&&!RailPWConfig.isPW(s)&&!functional(s)&&!RailStructures.isPole(s)&&!s.hasBlockEntity()&&!AllBlocks.FAKE_TRACK.has(s);}
    private static boolean functional(BlockState s) {return s.getBlock() instanceof ITrackBlock||RailStructures.isElectrical(s)||RailStructures.isPWNode(s)||RailTemplate.isStrut(s.getBlock());}
    BlockPos resolvePosition(BlockPos pos,BlockState state,java.util.function.Predicate<BlockPos> allowed) {
        var old=blocks.get(pos);
        if((old==null||old.isAir()||old.equals(state)&&!functional(state)&&!state.hasBlockEntity())&&allowed.test(pos)||!request.repair())return pos;
        for(var delta:REPAIR_OFFSETS) {
            if(delta.equals(BlockPos.ZERO))continue;
            var candidate=pos.offset(delta);var occupied=blocks.get(candidate);
            if((occupied==null||occupied.isAir())&&allowed.test(candidate)){repaired++;return candidate;}
        }
        return pos;
    }
    private void mergeBlock(Map<BlockPos,BlockState> target,BlockPos pos,BlockState state) {
        if(state.isAir()){target.putIfAbsent(pos,state);return;}
        if(target.containsKey(pos)&&target.get(pos).isAir())target.remove(pos);
        var old=target.putIfAbsent(pos,state);
        if(old==null)return;
        if(RailPWConfig.isPW(state)&&ordinary(old)){coveredBlocks.put(pos,old);target.put(pos,state);return;}
        if(RailPWConfig.isPW(old)&&ordinary(state)){
            var prior=coveredBlocks.putIfAbsent(pos,state);
            if(prior==null||prior.equals(state))return;
        }
        // Ordinary identical seams share one block. Functional nodes must stay distinct,
        // even if their block states match, because their connection data can differ.
        boolean track=old.getBlock() instanceof ITrackBlock||state.getBlock() instanceof ITrackBlock;
        boolean holder=RailStructures.isElectrical(old)||RailStructures.isElectrical(state)||RailStructures.isPWNode(old)||RailStructures.isPWNode(state);
        if(old.equals(state)&&!old.hasBlockEntity()&&!track&&!holder)return;
        String reason=track?"轨道节点与模板或另一轨道重叠":holder?"接线节点与模板或另一节点重叠":"不同方块状态重叠";
        conflicts.putIfAbsent(pos,new Conflict(pos,old,state,reason));
        // Keep the first state for an invalid preview; validation prevents world writes.
    }
    void issue(BlockPos pos,String reason) {
        var state=blocks.getOrDefault(pos,Blocks.AIR.defaultBlockState());
        conflicts.putIfAbsent(pos,new Conflict(pos,state,state,reason));
    }
    public boolean clearsTarget(BlockPos pos) { return blocks.containsKey(pos); }
    private final RailPlacement placement;
    RailPlacement placement(){return placement;}
    RailAnchors anchors(){return request.anchors();}
    Map<BlockPos,RailAnchors.Anchor> plannedJunctions(){
        if(!request.base().singleTrack()||routeCount!=1)return Map.of();
        var previous=new HashMap<BlockPos,BlockPos>();var next=new HashMap<BlockPos,BlockPos>();
        for(var curve:curves){
            var a=curve.bePositions.getFirst();var b=curve.bePositions.getSecond();
            previous.put(b,a);next.put(a,b);
        }
        var result=new HashMap<BlockPos,RailAnchors.Anchor>();
        for(var n:nodes.values()){
            if(!previous.containsKey(n.pos())||!next.containsKey(n.pos()))continue;
            var t=n.tangent();if(Math.abs(n.normal().dot(new V(t.z(),0,-t.x()).unit()))>=1e-4)continue;
            result.put(n.pos(),new RailAnchors.Anchor(n.pos(),n.state(),n.center(),t,n.normal(),previous.get(n.pos()),next.get(n.pos())));
        }
        return result;
    }
    final Map<BlockPos,Double> nodeStations=new HashMap<>();
    RailRequest designRequest(){return request;}
    String bedSummary(){return "已补铺伪装猫路基 "+pavingMaterials.size()+" 格，可用铁路撤销。";}
    Map<BlockPos,RailAnchors.Anchor> designNodes(){
        var all=new HashMap<>(plannedJunctions());
        if(curves.isEmpty())return all;
        for(boolean start:new boolean[]{true,false}){
            var c=start?curves.getFirst():curves.getLast();var n=nodes.get(start?c.bePositions.getFirst():c.bePositions.getSecond());
            all.put(n.pos(),new RailAnchors.Anchor(n.pos(),n.state(),n.center(),start?n.tangent().mul(-1):n.tangent(),n.normal()));
        }
        return all;
    }
    RailVegetation.Options vegetation(){return request.vegetation();}
    public Vec3 pwPosition(BlockPos pos,int index,boolean tension) {
        var node=pwNode(pos);if(node==null||index<0||index>=node.ports().size())return null;
        var port=node.ports().get(index);var point=tension?port.tension():port.contact();
        return point==null?null:Vec3.atLowerCornerOf(pos).add(point);
    }
    public Vec3 terminalPosition(BlockPos pos,int id) {
        var ports=electricalNodes.getOrDefault(pos,externalCEE.get(pos));var offset=ports==null?null:ports.get(id);
        return offset==null?null:Vec3.atLowerCornerOf(pos).add(offset);
    }
    public Collection<Conflict> conflicts() { return Collections.unmodifiableCollection(conflicts.values()); }
    public boolean hasConflicts() { return !conflicts.isEmpty(); }
    public String conflictMessage() {
        if(conflicts.isEmpty())return null;
        var first=conflicts.values().iterator().next();
        String detail=first.existing.equals(first.incoming)?"":"（"+first.existing.getBlock().getName().getString()+" / "+first.incoming.getBlock().getName().getString()+"）";
        return "发现 "+conflicts.size()+" 处问题；首处 "+first.pos.toShortString()+"："+first.reason+detail;
    }
    public void validatePlacement() { require(!hasConflicts(),conflictMessage()); }
    private record NodeKey(RailRequest.Seed seed,double station) {}
    private final Map<NodeKey,Node> nodeCache=new HashMap<>();
    private Node node(RailRequest.Seed seed,FlexiTrackBlock block,double s) {
        var key=new NodeKey(seed,s);if(nodeCache.containsKey(key))return nodeCache.get(key);
        var f=transition==null?path.frame(s,seed.x()+seed.offsetX()-request.base().pivot(),seed.y()+seed.offsetY()-.5+trackLift,request.snap(),request.cant())
            :transition.frame(seed,s,request.cant());
        V p=f.center();
        V normal=normal(seed,s,f);
        // With paving enabled keep invisible anchors in the cell above the surface;
        // RailX's negative sub-block height retains the exact same rail geometry.
        BlockPos pos=new BlockPos((int)Math.floor(p.x()),request.paving().enabled()?(int)Math.ceil(p.y()-1e-8):(int)Math.floor(p.y()+.5),(int)Math.floor(p.z()));
        var endpoint=s<1e-7?anchor(seed,true):s>path.length()-1e-7?anchor(seed,false):null;
        if(endpoint!=null) {
            var desired=s<1e-7?endpoint.tangent():endpoint.tangent().mul(-1);
            require(p.distance(endpoint.center())<1e-5,String.format(Locale.ROOT,"接线端点位置不符，距离 %.4f 米；请调整段长／转角／坡段",p.distance(endpoint.center())));
            require(f.tangent().dot(desired)>1-1e-9,"接线端点方向或坡度不符，请调整定线参数");
            pos=endpoint.pos();
        }
        // Repair anchor cells against other tracks, without bending the actual curve or
        // displacing the trackbed before its clearance has been measured.
        if(endpoint==null&&request.repair()&&nodes.containsKey(pos)) {
            BlockPos repairedPos=null;
            search:for(int dy:new int[]{0,1,-1})for(int radius=1;radius<=2;radius++)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
                if(Math.abs(dx)+Math.abs(dz)!=radius&&!(radius==1&&dx==0&&dz==0&&dy!=0))continue;
                var q=pos.offset(dx,dy,dz);
                if(!nodes.containsKey(q)&&Math.abs(p.x()-q.getX()-.5)<=1&&Math.abs(p.z()-q.getZ()-.5)<=1&&Math.abs(p.y()-q.getY())<=1){repairedPos=q;break search;}
            }
            if(repairedPos!=null){pos=repairedPos;repaired++;}
        }
        if(endpoint!=null&&transition==null)require(endpoint.state().getBlock()==block,"接线端点与模板轨道材质不同");
        var result=new Node(pos,endpoint==null?block.defaultBlockState():endpoint.state(),p,f.tangent(),normal);nodeCache.put(key,result);return result;
    }
    private RailAnchors.Anchor anchor(RailRequest.Seed seed,boolean start){
        if(transition!=null)return transition.anchor(seed,start);
        return start?anchors().start():anchors().end();
    }
    private V normal(RailRequest.Seed seed,double s,RailPath.Frame f) {
        V normal=f.normal();
        for(boolean start:new boolean[]{true,false}) {
            var anchor=anchor(seed,start);double distance=start?s:path.length()-s;
            double ramp=Math.min(path.length()/2,request.alignment().cantRamp());
            if(transition!=null)ramp=Math.min(transition.ramp(seed,start),ramp);
            if(anchor!=null&&distance<1e-7)return anchor.normal();
            if(anchor!=null&&distance<=ramp){double u=distance/ramp;u=u*u*(3-2*u);normal=anchor.normal().lerp(normal,u);normal=normal.sub(f.tangent().mul(normal.dot(f.tangent()))).unit();}
        }
        return normal;
    }
    private void fit(RailRequest.Seed seed,FlexiTrackBlock block,TreeMap<Double,Node> line,double a,double b,int depth) {
        require(curves.size()<4096,"曲线分段超过 4096 个");
        Node from=node(seed,block,a),to=node(seed,block,b);
        require(!from.pos.equals(to.pos),"曲线节点距离过近");
        BezierConnection curve=connection(block,from,to);
        boolean valid=validCurve(curve,seed,a,b);
        if(!valid) {
            if(b-a<4||depth>=8){
                String detail=fitFailure+String.format(Locale.ROOT,"（里程 %.2f～%.2f 米）",a,b);
                if(transition!=null)detail=transition.suggestion(seed,(a+b)/2)+detail;
                if(radiusProblem(curve)!=null)throw new RadiusFailure(detail);
                throw new IllegalArgumentException("原生轨道无法拟合，请放缓曲线或调整过渡长度 · "+detail);
            }
            double mid=(a+b)/2; fit(seed,block,line,a,mid,depth+1);fit(seed,block,line,mid,b,depth+1);return;
        }
        line.putIfAbsent(a,from);line.putIfAbsent(b,to);curves.add(curve);curveSourceY.put(curve,seed.y()+seed.offsetY());
    }
    private static final class RadiusFailure extends IllegalArgumentException {RadiusFailure(String detail){super(detail);}}
    private static BezierConnection connection(FlexiTrackBlock block,Node from,Node to){
        return new BezierConnection(Couple.create(from.pos,to.pos),
            Couple.create(vec(from.center.add(from.tangent.mul(.5))),vec(to.center.sub(to.tangent.mul(.5)))),
            Couple.create(vec(from.tangent),vec(to.tangent.mul(-1))),Couple.create(vec(from.normal),vec(to.normal)),true,false,block.getMaterial());
    }
    private boolean fitCrossover(RailRequest.Seed seed,FlexiTrackBlock block,TreeMap<Double,Node> line){
        double end=path.length();
        var start=node(seed,block,0);var finish=node(seed,block,end);
        for(double split:new double[]{0,.5,.45,.55,.4,.6,.35,.65}){
            double s=end*split;var middle=s==0?start:node(seed,block,s);
            if(s!=0&&(middle.pos.equals(start.pos)||middle.pos.equals(finish.pos)))continue;
            var last=connection(block,middle,finish);
            if(!validCurve(last,seed,s,end))continue;
            if(s!=0){
                var first=connection(block,start,middle);
                if(!validCurve(first,seed,0,s))continue;
                line.put(s,middle);curves.add(first);curveSourceY.put(first,seed.y()+seed.offsetY());
            }
            line.put(0.0,start);line.put(end,finish);curves.add(last);curveSourceY.put(last,seed.y()+seed.offsetY());return true;
        }
        return false;
    }
    private String fitFailure="";
    static String radiusProblem(BezierConnection curve){
        int minimum=FlexiPlacementInfo.Companion.multiplyByRadiusFactor(curve.getMaterial(),RailXConfig.Server.Value.getFlexiTrak().getMinRadius().getAsInt());
        double actual=BezierConnectionUtils.minRadius(curve);
        return actual>=minimum?null:String.format(Locale.ROOT,"RailX 半径 %.3f 格，要求 %d 格，轨段 %s → %s",actual,minimum,
            curve.bePositions.getFirst().toShortString(),curve.bePositions.getSecond().toShortString());
    }
    private boolean validCurve(BezierConnection c,RailRequest.Seed seed,double a,double b) {
        String radius=radiusProblem(c);
        if(radius!=null){fitFailure=radius;return false;}
        List<V> nativePoints=new ArrayList<>(),target=new ArrayList<>();
        int samples=Math.max(16,(int)Math.ceil((b-a)*8));
        double lateral=seed.x()+seed.offsetX()-request.base().pivot();
        double start=a+.5,end=b-.5;
        if(path.alignment()!=null) {
            // Native curves start half a metre along each node's unit tangent.
            // Offset lines have their own speed per centre-line station.
            start=a+.5/stationSpeed(a,lateral);end=b-.5/stationSpeed(b,lateral);
        }
        // Catnip's normal derivative uses float Bernstein weights on absolute positions.
        // Evaluate the same native curve near zero to avoid cancellation at distant world coordinates.
        var origin=c.starts.getFirst();
        var local=new BezierConnection(c.bePositions,Couple.create(Vec3.ZERO,c.starts.getSecond().subtract(origin)),c.axes,c.normals,true,false,c.getMaterial());
        for(int i=0;i<=samples;i++) {
            V p=point(c.getPosition((double)i/samples));
            if(!p.finite())return false;
            nativePoints.add(p);
            double station=start+(end-start)*i/samples;
            target.add(transition==null?path.offset(station,lateral,seed.y()+seed.offsetY()-.5+trackLift):transition.point(seed,station));
            if(path.alignment()!=null) {
                double u=(double)i/samples;
                var expected=normal(seed,a+(b-a)*u,path.frame(a+(b-a)*u,lateral,0,false,request.cant()));
                double angle=Math.toDegrees(Math.acos(Math.clamp(point(local.getNormal(u)).unit().dot(expected),-1,1)));
                if(angle>.35){fitFailure=String.format(Locale.ROOT,"超高误差 %.3f°",angle);return false;}
            }
        }
        // Bidirectional distance avoids assuming native and Axiom parameterizations coincide.
        double tolerance=path.alignment()==null?.25:.025;
        for(var p:nativePoints)if(distanceToPolyline(p,target)>tolerance){fitFailure="原生曲线偏离定线 "+distanceToPolyline(p,target);return false;}
        for(var p:target)if(distanceToPolyline(p,nativePoints)>tolerance){fitFailure="定线偏离原生曲线 "+distanceToPolyline(p,nativePoints);return false;}
        for(int i=1;i<nativePoints.size();i++) {
            V d=nativePoints.get(i).sub(nativePoints.get(i-1));
            if(d.horizontal()<1e-7||Math.abs(d.y())/d.horizontal()>.0701){fitFailure="原生轨道坡度超限";return false;}
        }
        return Double.isFinite(c.getLength())&&c.getLength()<=128;
    }
    private double stationSpeed(double station,double lateral) {
        var a=path.alignment();return Math.hypot(1-lateral*a.curvature(station),a.grade(station)/1000);
    }
    private static double distanceToPolyline(V p,List<V> line) {
        double d=Double.POSITIVE_INFINITY;
        for(int i=1;i<line.size();i++)d=Math.min(d,RailPath.distanceToSegment(p,line.get(i-1),line.get(i)));
        return d;
    }
    public static Vec3 vec(V v) { return new Vec3(v.x(),v.y(),v.z()); }
    static BezierConnection localCurve(BezierConnection curve) {
        var origin=curve.starts.getFirst();
        return new BezierConnection(curve.bePositions,Couple.create(Vec3.ZERO,curve.starts.getSecond().subtract(origin)),
            curve.axes,curve.normals,true,false,curve.getMaterial());
    }
    public static V point(Vec3 v) { return new V(v.x,v.y,v.z); }
}
