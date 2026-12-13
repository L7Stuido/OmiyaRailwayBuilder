package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.*;
import cn.axiomroads.loft.core.RailPath.V;
import com.george_vi.electroenergetics.content.connector.*;
import com.george_vi.electroenergetics.content.pole.ConcretePoleBlock;
import com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.track.ITrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Template-period base sweep and independently aligned, rigid pole modules. */
final class RailStructures {
    private record Port(RailRequest.Seed seed,int index,double x,double y) {}
    private record Binding(double x,double y) {}
    private record Run(String group,int x,int y,Block kind) {
        String key(){return group+"/"+x+"/"+y+"/"+BuiltInRegistries.BLOCK.getKey(kind);}
    }
    private final Map<String,RailSeam.Port> incoming=new HashMap<>();
    private final Map<BlockPos,Double> seamLaterals=new HashMap<>();
    private final RailPlan plan;
    private final RailRequest request;
    private final List<RailRequest.Seed> rails;
    private final Map<Run,BlockPos> previous=new HashMap<>();
    private final Map<Run,Double> previousStation=new HashMap<>();
    private final Map<Run,Integer> pwSequence=new HashMap<>();
    private final Set<Double> poleStations=new HashSet<>();
    private final Map<RailTemplate,RailTerrain.Alignment> terrainAlignments=new IdentityHashMap<>();
    private final RailCatenaryRepair catenaryRepair=new RailCatenaryRepair();
    private final RailTerrainWires terrainWires=new RailTerrainWires();
    private final Map<RailTemplate,RailPWFrame> frames=new IdentityHashMap<>();
    private final Map<RailTemplate,RailMastSide.Layout> layouts=new IdentityHashMap<>();
    private RailMastSide.Layout layout(RailTemplate template){
        return layouts.computeIfAbsent(template,t->RailMastSide.orient(t,request.placement().side(),t==request.pole()));
    }
    private boolean precise(RailTemplate template){
        var b=request.placement().bridge();
        return b.enabled()&&b.precise()&&net.neoforged.fml.ModList.get().isLoaded("pantographsandwires")&&(plan.terrain==null||plan.terrain.config().bridge()!=null&&template==layout(plan.terrain.config().bridge()).template());
    }
    private RailPWFrame pwFrame(RailTemplate t){return frames.computeIfAbsent(t,RailPWFrame::new);}
    private int terrainSection=-1;
    RailStructures(RailPlan plan,RailRequest request,List<RailRequest.Seed> rails) {this.plan=plan;this.request=request;this.rails=rails;
        if(request.anchors().seam()!=null)for(var p:request.anchors().seam().ports())incoming.put(p.run(),p);
    }
    private void resume(Run run){
        if(previous.containsKey(run))return;
        var port=incoming.get(run.key());if(port==null)return;
        previous.put(run,port.pos());previousStation.put(run,-port.distance());pwSequence.put(run,port.sequence());
        if(port.config()==null){var device=(ElectricalDeviceBlock<?>)port.state().getBlock();plan.externalCEE.put(port.pos(),Map.copyOf(device.getNodePositions(null,port.pos(),port.state())));}
        else {
            var nativePorts=RailPW.ports(port.state(),port.config());
            plan.externalPW.put(port.pos(),new RailPlan.PWNode(port.config(),port.pose()==null?nativePorts:port.pose().ports(nativePorts),RailPWConfig.isCantilever(port.state())));
        }
    }
    private void remember(Run run,BlockPos pos,BlockState state,double station){
        if(terrainSection>=0||rails.size()!=1)return;
        plan.tailPorts.put(run.key(),new RailSeam.Port(run.key(),pos,state,null,Math.max(0,plan.path.length()-station),pwSequence.getOrDefault(run,0)%2));
    }
    static boolean isElectrical(BlockState s) {
        var b=s.getBlock();
        return b instanceof CatenaryHolderBlock||b instanceof ConnectorBlock||b instanceof DoubleConnectorBlock||b instanceof TripleConnectorBlock||b instanceof QuadConnectorBlock||b instanceof InsulatorBlock;
    }
    static boolean isPWNode(BlockState s) {return RailPWConfig.isPW(s)&&RailPW.connector(s);}
    static boolean isPole(BlockState s) {return s!=null&&s.getBlock() instanceof ConcretePoleBlock;}
    static void validateSeed(RailRequest.Seed seed) {
        var state=seed.state();var block=state.getBlock();
        String detail="："+block.getName().getString()+"（"+BuiltInRegistries.BLOCK.getKey(block)+"），模板位置 "+seed.pos().toShortString();
        require(!AllBlocks.FAKE_TRACK.has(state),"模板含曲线辅助轨，请只复制直轨标记"+detail);
        require(!RailPWConfig.isPW(state)||RailPW.supported(state),"暂不支持此 P&W 方块；当前支持腕臂、I/U/V 绝缘子和普通杆件"+detail);
        require(!state.hasBlockEntity()||block instanceof ITrackBlock||isElectrical(state)||isPWNode(state)||RailTemplate.isStrut(block),"模板暂不支持该方块实体"+detail);
        // Compatibility mods can add the CEE interface to native P&W connectors.
        // Their design and wiring still belong to the supported P&W adapter.
        require(!(block instanceof ElectricalDeviceBlock<?>)||isElectrical(state)||isPole(state)||isPWNode(state),"模板暂不支持此电气设备"+detail);
        require(!RailTemplate.isStrutProxy(block),"请连同 pole strut 两端复制横梁，不要单独复制横梁辅助块"+detail);
        require(block instanceof ITrackBlock||seed.offsetX()==0&&seed.offsetY()==0,"微调位置只适用于轨道标记"+detail);
    }
    int build() {
        if(plan.terrain==null) {
            if(!request.placement().route().active())repeatBaseNodes(request.base(),0,plan.path.length(),"base");
            if(request.separatePoles())repeatPoles();
        } else {
            for(var section:plan.terrain.segments()) {
                terrainSection++;
                repeatBaseNodes(plan.terrain.template(request.base(),section.start()),section.start(),section.end(),"terrain"+terrainSection);
            }
            if(request.wires())terrainWires.connect(plan,catenaryRepair);
        }
        collectPoleNodes();
        catenaryRepair.finish(plan,request.repair(),request.wires());
        for(var wire:plan.wires)if(plan.externalCEE.containsKey(wire.from())){
            var port=incoming.values().stream().filter(p->p.pos().equals(wire.from())).findFirst().orElseThrow();
            double hint=Math.sqrt(wire.from().distSqr(wire.to()))-port.distance();
            if(RailWireGeometry.deviation(plan.path,seamLaterals.get(wire.from()),-port.distance(),hint,RailPlan.point(wire.from().getBottomCenter()),RailPlan.point(wire.to().getBottomCenter()))>.75)
                plan.issue(wire.to(),"跨接缝的 CEE 接触线偏离轨道超过 0.75 格，请缩短杆距或调整模板");
        }
        if(plan.terrain==null&&request.pole()==null&&plan.electrifiedTemplate())for(var port:incoming.values()){
            double distance=port.distance()+plan.path.length();
            if(port.run().startsWith("base/")&&distance<=4000&&!plan.tailPorts.containsKey(port.run()))
                plan.tailPorts.put(port.run(),new RailSeam.Port(port.run(),port.pos(),port.state(),port.config(),distance,port.sequence(),port.pose()));
        }
        require(plan.electricalNodes.size()-plan.concretePoles.size()<=8192,"CEE 接线节点方块超过 8192 个，请分段建设");
        require(plan.terminalWires.size()<=32768&&plan.struts.size()<=8192,"接线或 pole strut 数量超限，请分段建设");
        return poleStations.size();
    }
    private void collectPoleNodes() {
        // CEE poles are structural blocks with their own electrical endpoint data.
        // They participate in history, but must not become automatic longitudinal wires.
        var poles=plan.blocks.entrySet().stream().filter(e->isPole(e.getValue())).map(Map.Entry::getKey)
            .sorted(Comparator.comparingInt(BlockPos::getY)).toList();
        for(var pos:poles) {
            var below=plan.blocks.get(pos.below());var above=plan.blocks.get(pos.above());
            var state=plan.blocks.get(pos).setValue(ConcretePoleBlock.BOTTOM,!isPole(below)).setValue(ConcretePoleBlock.TOP,!isPole(above));
            if(isPole(below))state=state.setValue(ConcretePoleBlock.AXIS,below.getValue(ConcretePoleBlock.AXIS));
            plan.blocks.put(pos,state);plan.concretePoles.add(pos);
            plan.electricalNodes.put(pos,Map.copyOf(((ElectricalDeviceBlock<?>)state.getBlock()).getNodePositions(null,pos,state)));
        }
    }
    void sweepBase() {
        if(plan.terrain==null) {sweep(request.base(),0,plan.path.length(),request.tunnel());return;}
        plan.terrain.config().validate(request);plan.terrain.validate();
        // Adaptive construction always clears the chosen template's footprint.
        // It does not depend on the separate full-route tunnel checkbox.
        for(var section:plan.terrain.segments())sweep(plan.terrain.template(request.base(),section.start()),section.start(),section.end(),true);
        if(plan.terrain.config().extras())new RailTerrainWorks(plan,request).build();
    }
    private void sweep(RailTemplate original,double from,double to,boolean excavate) {
        var oriented=layout(original);var template=oriented.template();
        var shift=templateShift(original);
        int height=template.height();
        if(plan.terrain!=null&&plan.terrain.at((from+to)/2)!=RailTerrain.Kind.TUNNEL)
            height=Math.max(height,(int)Math.ceil(RailTerrain.railHeight(template)+plan.terrain.config().clearance()));
        Map<GridLine.Cell,Integer> data=new HashMap<>();
        List<BlockState> palette=new ArrayList<>();palette.add(Blocks.AIR.defaultBlockState());
        Map<BlockState,Integer> indices=new HashMap<>();
        var sweepSeeds=template.seeds();
        if(!oriented.covered().isEmpty()){
            sweepSeeds=new ArrayList<>(sweepSeeds);sweepSeeds.addAll(oriented.covered());
        }
        for(var seed:sweepSeeds) {
            var s=seed.state();
            var cell=new GridLine.Cell(seed.x(),seed.y(),seed.z());data.put(cell,excavate?-1:0);
            if(s.is(Blocks.STRUCTURE_VOID)){data.put(cell,0);continue;}
            if(s.getBlock() instanceof ITrackBlock||isElectrical(s)||RailPWConfig.isPW(s)||RailTemplate.isStrut(s.getBlock())||s.is(Blocks.STRUCTURE_VOID))continue;
            int index=indices.computeIfAbsent(s,key->{palette.add(key);return palette.size()-1;});
            data.put(cell,index);
        }
        if(palette.size()==1&&!excavate)return;
        ConnectedLoft.CrossSection section=ConnectedLoft.Frame::at;
        if(plan.transition!=null){
            double pivotShift=(template.width()-1)/2-template.pivot();
            section=(frame,x,y)->{
                double lateral=x+pivotShift;
                var p=frame.at(lateral,y);
                var delta=plan.transition.shift(frame.s()-plan.stationOffset(),lateral+shift.lateral());
                return new GridLine.Point(p.x()+delta.x(),p.y()+delta.y(),p.z()+delta.z());
            };
        }
        var loft=new ConnectedLoft(new LoftTemplate(template.width(),height,template.depth(),data,excavate?-1:0,oriented.padding()),RailPlan.BLOCK_LIMIT,excavate,section);
        try {
            var last=frame(from,shift);
            for(double s=from+.25;s<to;s+=.25){var next=frame(s,shift);loft.segment(last,next);last=next;}
            loft.segment(last,frame(to,shift));
            for(var e:loft.finish().voxels().entrySet()) {
                var p=e.getKey();var v=e.getValue();
                if(plan.terrain!=null&&plan.terrain.template(request.base(),v.station()-plan.stationOffset())!=original)continue;
                var pos=new BlockPos(p.x(),p.y(),p.z());
                plan.putBlock(pos,v.state()==-1?Blocks.AIR.defaultBlockState():palette.get(v.state()).rotate(rotation(v.yaw())));
                // Clearance must compare all structures in the base rail datum,
                // not the unrelated bottom of each saved clipboard selection.
                if(v.state()!=-1)plan.baseSourceY.put(pos,v.sourceY()+shift.height());
            }
            if(excavate) {
                // Solid/air interfaces are intentionally not bridged by the
                // material rasterizer. Sweep a connected air envelope as well
                // to clear diagonal elbows and functional-node placeholder rows.
                var mask=new HashMap<GridLine.Cell,Integer>();
                for(var seed:template.seeds())if(seed.state().is(Blocks.STRUCTURE_VOID))mask.put(new GridLine.Cell(seed.x(),seed.y(),seed.z()),0);
                var clear=new ConnectedLoft(new LoftTemplate(template.width(),height,template.depth(),mask,-1,oriented.padding()),RailPlan.BLOCK_LIMIT,true,section);
                last=frame(from,shift);
                for(double station=from+.25;station<to;station+=.25){var next=frame(station,shift);clear.segment(last,next);last=next;}
                clear.segment(last,frame(to,shift));
                for(var entry:clear.finish().voxels().entrySet()) {
                    if(plan.terrain!=null&&plan.terrain.template(request.base(),entry.getValue().station()-plan.stationOffset())!=original)continue;
                    var p=entry.getKey();plan.putBlock(new BlockPos(p.x(),p.y(),p.z()),Blocks.AIR.defaultBlockState());
                }
            }
        } catch(IllegalStateException ex){throw new IllegalArgumentException(ex.getMessage(),ex);}
    }
    private ConnectedLoft.Frame frame(double station) {return frame(station,RailTerrain.Alignment.NONE);}
    private ConnectedLoft.Frame frame(double station,RailTerrain.Alignment shift) {
        var p=plan.path.at(station);var t=plan.path.frame(station,0,0,false,0).tangent();
        double yaw=Math.atan2(t.x(),t.z());
        return new ConnectedLoft.Frame(station+plan.stationOffset(),new GridLine.Point(p.x()+Math.cos(yaw)*shift.lateral(),p.y()+shift.height(),p.z()-Math.sin(yaw)*shift.lateral()),yaw);
    }
    private static Rotation rotation(double yaw) {return Rotation.values()[Math.floorMod((int)Math.round(-yaw/(Math.PI/2)),4)];}
    private Rotation rotationAt(double station) {var t=plan.path.frame(station,0,0,false,0).tangent();return rotation(Math.atan2(t.x(),t.z()));}
    private RailTerrain.Alignment templateShift(RailTemplate template) {
        return template==request.base()?RailTerrain.Alignment.NONE:terrainAlignments.computeIfAbsent(template,t->RailTerrain.alignment(request.base(),t));
    }
    private V basePoint(RailTemplate template,RailRequest.Seed seed,double cycle) {
        var shift=templateShift(template);
        return plan.path.offset(cycle+seed.z(),seed.x()-template.pivot()+shift.lateral(),seed.y()+shift.height());
    }
    private boolean inSection(double s,double from,double to) {
        if(Math.abs(s)<1e-8&&incoming.keySet().stream().anyMatch(k->k.startsWith("base/")))return false;
        return s>=from-1e-8&&(s<to-1e-8||to>=plan.path.length()-1e-8&&s<=to+1e-8);
    }
    private record BasePass(double cycle,double station,Set<BlockPos> members,boolean utilities){}
    private List<BasePass> basePasses(RailTemplate template,double from,double to){
        double period=template.depth(),first=Math.floor((from+plan.stationOffset())/period)*period-plan.stationOffset();
        var regular=new ArrayList<BasePass>();
        for(double cycle=first;cycle<=to+1e-8;cycle+=period)regular.add(new BasePass(cycle,cycle,null,true));
        var arms=template.seeds().stream().filter(s->RailPWConfig.isCantilever(s.state())).toList();
        if(!request.wires()||arms.isEmpty())return regular;
        var groups=pwFrame(template).stationGroups();
        var passes=new ArrayList<BasePass>();boolean added=false;
        for(var group:groups.entrySet()){
            var members=group.getValue();int row=group.getKey();
            var local=arms.stream().filter(s->members.contains(s.pos())).toList();
            double span=period;
            for(var arm:local)for(var other:arms){
                if(other.x()!=arm.x()||other.y()!=arm.y()||other.state().getBlock()!=arm.state().getBlock()||members.contains(other.pos()))continue;
                int gap=Math.floorMod(other.z()-arm.z(),template.depth());
                if(gap!=0)span=Math.min(span,gap);
            }
            var offsets=new ArrayList<Double>();
            for(var arm:local)for(var port:RailPW.ports(arm.state(),RailPW.config(template,arm)))
                offsets.add(arm.x()+port.contact().x-.5-template.pivot()+templateShift(template).lateral());
            for(double cycle=first-period;cycle<=to+1e-8;cycle+=period){
                double a=cycle+row,b=a+span;
                if(cycle>=first)passes.add(new BasePass(cycle,a,members,false));
                if(offsets.isEmpty()||b<=from||a>=to||b>to+1e-8||a<from&&incoming.isEmpty())continue;
                added|=splitBaseSpan(a,b,row,members,offsets,from,to,passes);
            }
        }
        if(!added)return regular;
        for(var pass:regular)passes.add(new BasePass(pass.cycle,pass.station,Set.of(),true));
        passes.sort(Comparator.comparingDouble(BasePass::station));return passes;
    }
    private boolean splitBaseSpan(double a,double b,int row,Set<BlockPos> group,List<Double> offsets,double from,double to,List<BasePass> passes){
        double start=Math.max(a,from),end=Math.min(b,to);
        if(end-start<8)return false;
        // Leave the alternating +/-0.25 m contact stagger and width quantization
        // inside the final 0.75 m native-wire tolerance.
        boolean split=offsets.stream().anyMatch(x->RailWireGeometry.deviation(plan.path,x,start,end,
            plan.path.offset(start,x,0),plan.path.offset(end,x,0))>.47);
        if(!split)return false;
        double mid=(start+end)/2;
        passes.add(new BasePass(mid-row,mid,group,false));
        require(passes.size()<=16384,"组合网架加密超过施工上限，请分段建设");
        splitBaseSpan(start,mid,row,group,offsets,from,to,passes);
        splitBaseSpan(mid,end,row,group,offsets,from,to,passes);
        return true;
    }
    private void repeatBaseNodes(RailTemplate original,double from,double to,String group) {
        var template=layout(original).template();
        var electrical=template.seeds().stream().filter(s->isElectrical(s.state())||RailPWConfig.isPW(s.state())).sorted(Comparator.comparingInt((RailRequest.Seed s)->isPWNode(s.state())?1:0).thenComparingInt(RailRequest.Seed::z)).toList();
        if(plan.terrain==null&&request.separatePoles())require(electrical.isEmpty()&&template.struts().isEmpty(),"独立网架模式的轨基模板请只保留轨道和路基，网架与接线端子放入网架模板");
        var source=new HashMap<BlockPos,RailRequest.Seed>();for(var s:template.seeds())source.put(s.pos(),s);
        for(var pass:basePasses(template,from,to)) {
            final double cycle=pass.cycle(),cycleOffset=cycle;
            java.util.function.Predicate<RailRequest.Seed> included=item->(pass.members()==null||pass.members().contains(item.pos()))&&inSection(cycle+item.z(),from,to);
            java.util.function.Function<RailRequest.Seed,BlockPos> rawPosition=item->BlockPos.containing(RailPlan.vec(basePoint(template,item,cycleOffset)));
            // Quantizing each part independently can collapse two distinct insulators
            // onto one native beam cell on a bend. Keep the complete support chain
            // on its source lattice for the automatically densified frame stations.
            boolean rigid=precise(template)||!request.placement().bridge().enabled()&&pass.members()!=null&&!pass.members().isEmpty()
                &&pwFrame(template).canPose(pass.members());
            var fine=rigid?pwFrame(template).layout(plan,true,request.placement().bridge(),
                item->basePoint(template,item,cycleOffset),item->frame(cycleOffset+item.z()).yaw(),included):Map.<BlockPos,RailPWFrame.Part>of();
            var beamPositions=new HashMap<>(!rigid&&RailPWConfig.hasBrackets(template)?RailPW.brackets(plan,template,item->frame(cycleOffset+item.z()).yaw(),rawPosition,included,plan.terrain==null||original==plan.terrain.config().bridge()):Map.<BlockPos,BlockPos>of());
            if(!rigid&&electrical.stream().anyMatch(s->RailPWConfig.isPW(s.state())))RailPWBrackets.trimUnmappedSupports(plan,template,rawPosition,beamPositions,included);
            java.util.function.Function<RailRequest.Seed,BlockPos> position=item->beamPositions.containsKey(item.pos())?beamPositions.get(item.pos()):rawPosition.apply(item);
            for(var seed:electrical) {
                if(RailPWConfig.isPW(seed.state())?!included.test(seed):!pass.utilities())continue;
                if(!rigid&&RailPWConfig.isBracket(seed.state()))continue;
                double station=cycle+seed.z();if(!inSection(station,from,to))continue;
                if(beamPositions.containsKey(seed.pos())&&beamPositions.get(seed.pos())==null)continue;
                if(RailPWConfig.isPW(seed.state())) {
                    if(beamPositions.containsKey(seed.pos())&&!isPWNode(seed.state()))continue;
                    if(rigid&&!fine.containsKey(seed.pos()))continue;
                    placePW(template,seed,station,group,position,null,fine.get(seed.pos()));poleStations.add(station);continue;
                }
                var pos=rawPosition.apply(seed);var state=seed.state().rotate(rotationAt(station));
                var run=frameRun(group,seed,state.getBlock());
                placeElectrical(run,pos,state,station,basePoint(template,seed,cycle));
                poleStations.add(station);
            }
            if(pass.utilities())for(var edge:template.struts()) {
                if(!inSection(cycle+edge.from().getZ(),from,to)||!inSection(cycle+edge.to().getZ(),from,to))continue;
                var a=source.get(edge.from());var b=source.get(edge.to());
                addStrut(rawPosition.apply(a),a.state().rotate(rotationAt(cycle+a.z())),rawPosition.apply(b),b.state().rotate(rotationAt(cycle+b.z())));
            }
        }
    }
    private double poleHeight(){
        var datum=request.pole().referenceRailY();
        if(datum==null)return request.poleHeight();
        // Design paths run through voxel centres; a surveyed path runs on the rail surface.
        double trackOffset=request.placement().route().active()?.5:plan.trackLift;
        return request.poleHeight()+trackOffset-datum;
    }
    private void repeatPoles() {
        var pole=layout(request.pole()).template();
        for(var s:pole.seeds()){validateSeed(s);require(!(s.state().getBlock() instanceof ITrackBlock),"网架模板不应包含轨道；请把轨道保存在轨基模板中");}
        List<Port> ports=new ArrayList<>();
        for(var seed:pole.seeds()) {
            if(seed.state().getBlock() instanceof CatenaryHolderBlock)ports.add(new Port(seed,0,seed.x(),seed.y()));
            else if(RailPWConfig.isCantilever(seed.state())){var list=RailPW.ports(seed.state(),RailPW.config(pole,seed));for(int i=0;i<list.size();i++){var port=list.get(i);ports.add(new Port(seed,i,seed.x()+port.contact().x-.5,seed.y()+port.contact().y));}}
        }
        ports.sort(Comparator.comparingDouble(Port::x));
        require(!ports.isEmpty(),"独立网架模板需要至少一个 CEE 接触网端子或 P&W 腕臂接点，用于对齐轨道");
        var lanes=rails.stream().sorted(Comparator.comparingDouble(s->s.x()+s.offsetX())).toList();
        if(!request.placement().group().equals(RailSpanGroup.EMPTY)){
            groupPoles(pole,ports);return;
        }
        require(ports.size()==1||ports.size()==lanes.size(),"网架端子应为一个（逐线复制），或与轨道条数一致");
        List<Binding> bindings=new ArrayList<>();
        if(ports.size()==1)for(var lane:lanes)bindings.add(new Binding(lane.x()+lane.offsetX()-request.base().pivot()-ports.getFirst().x(),lane.y()+lane.offsetY()+poleHeight()));
        else {
            var first=lanes.getFirst();var port=ports.getFirst();
            var binding=new Binding(first.x()+first.offsetX()-request.base().pivot()-port.x(),first.y()+first.offsetY()+poleHeight());
            for(int i=1;i<lanes.size();i++) {
                var lane=lanes.get(i);var p=ports.get(i);
                require(Math.abs(p.x()+binding.x-(lane.x()+lane.offsetX()-request.base().pivot()))<.001,"门架端子间距与轨道线间距不符，请修改网架模板");
                require(Math.abs((p.y()-port.y())-(lane.y()+lane.offsetY()-first.y()-first.offsetY()))<.001,"门架端子高差与轨道高差不符");
            }
            bindings.add(binding);
        }
        int group=0;
        for(var binding:bindings) {
            sampledFrames.clear();
            List<Double> stations=new ArrayList<>();stations.add(0.0);
            // Exact spacing from the slider; only the last span may be shorter.
            for(double a=0;a<plan.path.length()-1e-8;a+=request.span())fitPoleSpan(pole,binding,ports,a,Math.min(plan.path.length(),a+request.span()),stations,0);
            require(!request.tunnel()||(double)pole.width()*pole.height()*pole.depth()*stations.size()<=20_000_000,"独立网架空气选区过大，请缩小复制选区");
            require(stations.size()<=2048,"独立网架超过 2048 组，请分段建设");
            String groupKey="pole"+group+"/";
            boolean reuse=incoming.keySet().stream().anyMatch(k->k.startsWith(groupKey));
            for(double station:stations){if(station==0&&reuse)continue;placePole(pole,binding,station,"pole"+group);poleStations.add(station);}
            group++;
        }
    }
    private List<RailPath> groupPaths=List.of();
    private double frameShift;
    private Map<BlockPos,RailPortalSpan.Socket> frameSockets=Map.of();
    private final Map<Run,Integer> contactLanes=new HashMap<>();
    private final Map<Integer,List<Integer>> sharedLanes=new HashMap<>();
    private List<Run> wireRuns(Run run){
        var lane=contactLanes.get(run);
        if(lane==null||!sharedLanes.containsKey(lane))return List.of(run);
        var runs=new ArrayList<Run>();runs.add(run);
        for(int other:sharedLanes.get(lane)){
            var alias=new Run("track/"+other,run.x(),run.y(),run.kind());
            contactLanes.put(alias,other);runs.add(alias);
        }
        return runs;
    }

    private Run frameRun(String group,RailRequest.Seed seed,Block block){
        var socket=frameSockets.get(seed.pos());
        if(socket==null)return new Run(group,seed.x(),seed.y(),block);
        var run=new Run((socket.lane()>=0?"track":group)+"/"+socket.lane(),socket.lane()<0?socket.sourceX():0,seed.y(),block);
        if(socket.lane()>=0)contactLanes.put(run,socket.lane());
        return run;
    }
    private double peerStation(RailPath path,double station){
        var at=plan.path.at(station);var t=plan.path.frame(station,0,0,false,0).tangent();
        double s=station*path.length()/plan.path.length();
        for(int i=0;i<10;i++){
            var p=path.at(s);var d=path.frame(s,0,0,false,0).tangent();
            double dot=d.x()*t.x()+d.z()*t.z();
            require(dot>.4,"跨架股道方向不一致，请按同一行进方向选线");
            double distance=((p.x()-at.x())*t.x()+(p.z()-at.z())*t.z())/dot;
            double next=Math.clamp(s-distance,0,path.length());
            if(Math.abs(next-s)<.001)break;s=next;
        }
        return s;
    }
    private void groupPoles(RailTemplate pole,List<Port> ports){
        var paths=new ArrayList<RailPath>();paths.add(plan.path);var direction=plan.path.at(plan.path.length()).sub(plan.path.at(0));
        for(var peer:request.placement().group().peers()){
            var chord=peer.edges().getLast().exit().sub(peer.edges().getFirst().entry());
            paths.add(peer.geometry(chord.dot(direction)<0));
        }
        groupPaths=List.copyOf(paths);
        var references=new ArrayList<RailExistingRoute>();references.add(request.placement().route());references.addAll(request.placement().group().peers());
        var joints=new HashMap<BlockPos,Set<Integer>>();
        for(int lane=0;lane<references.size();lane++)for(var edge:references.get(lane).edges()){
            joints.computeIfAbsent(edge.from(),p->new HashSet<>()).add(lane);
            joints.computeIfAbsent(edge.to(),p->new HashSet<>()).add(lane);
        }
        var neighbours=new HashMap<Integer,Set<Integer>>();
        for(var incident:joints.values())if(incident.size()>1)for(int lane:incident)
            neighbours.computeIfAbsent(lane,k->new HashSet<>()).addAll(incident);
        var group=request.placement().group();var rows=RailPortalSpan.rows(pole);
        var seeds=ports.stream().map(Port::seed).toList();var xs=ports.stream().map(Port::x).toList();
        require(seeds.stream().distinct().count()==ports.size(),"跨股门架需要每个腕臂各有一个独立挂点");
        // Mast-mounted native cantilevers need their own support if their mount is outside the stretchable row.
        boolean separateMount=ports.size()==1&&RailPWConfig.isCantilever(seeds.getFirst().state())&&
            rows.stream().noneMatch(r->r.parts().stream().anyMatch(b->b.pos().equals(seeds.getFirst().pos().offset(RailPW.supportOffset(seeds.getFirst().state())))));
        boolean split=group.split()||rows.isEmpty()||separateMount;
        if(split)require(ports.size()==1,"逐股拆架需使用单挂点模板");
        int row=Math.max(0,group.row());require(split||row<rows.size(),"模板的伸缩行已改变，请重新选择");
        var stations=new TreeSet<Double>();stations.add(0.0);stations.add(plan.path.length());
        for(double s=request.span();s<=plan.path.length()-2;s+=request.span())stations.add(s);
        if(paths.size()==1&&ports.size()==1){
            var binding=new Binding(-xs.getFirst(),poleHeight());var extra=new ArrayList<Double>();
            double from=0;
            for(double to:stations)if(to>from){fitPoleSpan(pole,binding,ports,from,to,extra,0);from=to;}
            stations.addAll(extra);
        }
        // Reserve sections for track ends first. A regular spacing tick just beside one
        // must not hide the final socket of a shorter platform or turnout.
        var ends=new TreeSet<Double>(List.of(0.0,plan.path.length()));
        for(var p:paths.subList(1,paths.size()))for(double end:new double[]{0,p.length()}){
            var q=p.at(end);double best=Double.POSITIVE_INFINITY,nearest=0;
            for(double s=0;s<=plan.path.length();s+=1){double d=q.sub(plan.path.at(s)).horizontal();if(d<best){best=d;nearest=s;}}
            if(q.sub(plan.path.at(plan.path.length())).horizontal()<best)nearest=plan.path.length();
            double offset=q.sub(plan.path.at(nearest)).dot(plan.path.frame(nearest,0,0,false,0).tangent());
            final double station=Math.clamp(nearest+offset,0,plan.path.length());
            require(Math.abs(q.sub(plan.path.at(station)).dot(plan.path.frame(station,0,0,false,0).tangent()))<=1,
                "股道端点超出共架范围，请分组勘测："+BlockPos.containing(RailPlan.vec(q)).toShortString());
            if(ends.stream().noneMatch(s->Math.abs(s-station)<=1))ends.add(station);
        }
        stations.removeIf(s->!ends.contains(s)&&ends.stream().anyMatch(e->Math.abs(s-e)<2));
        stations.addAll(ends);
        for(var candidate:rows)plan.stretchRows.add("Y"+candidate.y()+" Z"+candidate.z()+" · "+candidate.parts().size()+" 格");
        var lastSplit=new HashMap<Integer,Double>();
        double previous=-2;
        for(double original:stations){
            int section=plan.spanStations.size();
            var sectionEdit=group.frames().get(section);
            double station=original+(sectionEdit==null?0:sectionEdit.along());
            require(station>=0&&station<=plan.path.length()&&station>=previous+(sectionEdit==null?1:2),"拖动越过区间或相邻门架");
            previous=station;
            var at=plan.path.at(station);
            plan.sectionStations.add(station);
            var forward=plan.path.frame(station,0,0,false,0).tangent();
            var lanes=new ArrayList<RailPortalSpan.Lane>();
            for(int i=0;i<paths.size();i++){
                var path=paths.get(i);double s=peerStation(path,station);var p=path.at(s);
                if(Math.abs((p.x()-at.x())*forward.x()+(p.z()-at.z())*forward.z())>1)continue;
                lanes.add(new RailPortalSpan.Lane(i,lateral(station,p),p.y()-at.y(),s));
            }
            lanes.sort(Comparator.comparingDouble(RailPortalSpan.Lane::lateral));
            plan.spanStations.add(at);
            plan.sectionTracks.add(lanes.size());
            // At a turnout both contact runs can use the same physical socket before they diverge.
            sharedLanes.clear();
            for(int i=0;i<lanes.size();i++){
                var a=lanes.get(i);
                for(int j=i+1;j<lanes.size();){
                    var b=lanes.get(j);
                    if(b.lateral()-a.lateral()>.5)break;
                    if(Math.abs(b.height()-a.height())>.25||!neighbours.getOrDefault(a.id(),Set.of()).contains(b.id())
                        ||group.frames().containsKey(RailSpanGroup.mastKey(section,a.id()))||group.frames().containsKey(RailSpanGroup.mastKey(section,b.id()))){j++;continue;}
                    sharedLanes.computeIfAbsent(a.id(),k->new ArrayList<>()).add(b.id());lanes.remove(j);
                }
            }
            if((sectionEdit==null?split:sectionEdit.split())||rows.isEmpty()||separateMount){
                require(ports.size()==1,"逐股拆架需使用单挂点模板");
                for(var lane:lanes){
                    var individual=group.frames().get(RailSpanGroup.mastKey(section,lane.id()));
                    var edit=individual!=null?individual:sectionEdit;
                    var template=pole;var seed=ports.getFirst().seed();double contact=xs.getFirst();
                    if(lanes.size()>1&&request.placement().side()==RailPlacement.Side.TEMPLATE){
                        var side=lane==lanes.getLast()?RailPlacement.Side.LEFT:RailPlacement.Side.RIGHT;
                        template=RailMastSide.orient(pole,side,true).template();
                    }
                    boolean mirrored=template!=pole;
                    if(edit!=null&&edit.flipped()){template=RailMastSide.reversed(template);mirrored=!mirrored;}
                    if(template!=pole){
                        seed=template.seeds().stream().filter(RailPortalSpan::contact).findFirst().orElseThrow();
                        contact=seed.x();
                        if(RailPWConfig.isCantilever(seed.state()))contact+=RailPW.ports(seed.state(),RailPW.config(template,seed)).getFirst().contact().x-.5;
                    }
                    if(edit!=null&&edit.width()!=0){
                        var candidates=RailPortalSpan.rows(template);
                        require(row<candidates.size(),"此网架没有可伸缩横杆");
                        template=RailPortalSpan.resizeTip(template,candidates.get(row),edit.width());
                        seed=template.seeds().stream().filter(RailPortalSpan::contact).findFirst().orElseThrow();
                        contact=seed.x();
                        if(RailPWConfig.isCantilever(seed.state()))contact+=RailPW.ports(seed.state(),RailPW.config(template,seed)).getFirst().contact().x-.5;
                    }
                    frameShift=edit==null?0:edit.foot();
                    require(frameShift==0||RailPWConfig.isCantilever(seed.state()),"分股 CEE 挂点固定，请沿轨拖动或改用共架");
                    var sockets=new HashMap<BlockPos,RailPortalSpan.Socket>();
                    int order=mirrored?-1:1;
                    // Keep a feed wire on its own insulator when a single mast changes sides.
                    var utilities=template.seeds().stream().filter(s->isPWNode(s.state())||isElectrical(s.state()))
                        .sorted(Comparator.comparingInt((RailRequest.Seed s)->order*s.x())
                            .thenComparingInt(s->order*s.z()).thenComparingInt(RailRequest.Seed::y)).toList();
                    for(int j=0;j<utilities.size();j++)sockets.put(utilities.get(j).pos(),new RailPortalSpan.Socket(-1,j));
                    sockets.put(seed.pos(),new RailPortalSpan.Socket(lane.id(),seed.x()));frameSockets=sockets;
                    double position=station;var binding=new Binding(lane.lateral()-contact+frameShift,lane.height()+poleHeight());
                    if(individual!=null){
                        position=original+individual.along();
                        require(position>=0&&position<=plan.path.length()&&position>=lastSplit.getOrDefault(lane.id(),-2.0)+1,"柱位越过区间或相邻立柱");
                        var track=paths.get(lane.id());var center=track.at(peerStation(track,position));var base=plan.path.at(position);
                        require(Math.abs(center.sub(base).dot(plan.path.frame(position,0,0,false,0).tangent()))<=1,"柱位超出本股道");
                        binding=new Binding(lateral(position,center)-contact+frameShift,center.y()-base.y()+poleHeight());
                    }
                    if(ports.size()==1&&RailPWConfig.isCantilever(seed.state())&&edit==null){
                        // At a turnout two independent masts can land on the same native connector.
                        // Stagger only a conflicting mast and recompute the contact over its own rail.
                        double last=lastSplit.getOrDefault(lane.id(),-100.0);
                        var track=paths.get(lane.id());
                        for(int shift:new int[]{0,2,-2,3,-3,4,-4,5,-5,6,-6}){
                            double trial=station+shift;
                            if(trial<0||trial>plan.path.length()||trial<last+1)continue;
                            var center=track.at(peerStation(track,trial));var base=plan.path.at(trial);
                            if(Math.abs(center.sub(base).dot(plan.path.frame(trial,0,0,false,0).tangent()))>1)continue;
                            var candidate=new Binding(lateral(trial,center)-contact,center.y()-base.y()+poleHeight());
                            if(!mastSpace(template,candidate,trial))continue;
                            position=trial;binding=candidate;break;
                        }
                    }
                    require(position>=lastSplit.getOrDefault(lane.id(),-2.0)+1,"柱位越过相邻立柱");
                    placePole(template,binding,position,"group"+lane.id(),section,lane.id());lastSplit.put(lane.id(),position);
                    frameShift=0;
                }
            }else{
                var edit=sectionEdit;
                var portal=pole;var portalRow=rows.get(row);var portalSeeds=seeds;var portalXs=xs;
                if(edit!=null&&edit.flipped()){
                    portal=RailMastSide.reversed(pole);
                    final var turned=portal;
                    portalRow=RailPortalSpan.rows(portal).stream().filter(r->r.y()==rows.get(row).y()&&r.parts().size()==rows.get(row).parts().size())
                        .min(Comparator.comparingInt(r->Math.abs(r.z()-(turned.depth()-1-rows.get(row).z())))).orElseThrow();
                    portalSeeds=portal.seeds().stream().filter(RailPortalSpan::contact).sorted(Comparator.comparingInt(RailRequest.Seed::x)).toList();
                    portalXs=portalSeeds.stream().map(s->s.x()+(RailPWConfig.isCantilever(s.state())?RailPW.ports(s.state(),RailPW.config(turned,s)).getFirst().contact().x-.5:0)).toList();
                }
                int foot=edit==null?0:edit.foot();
                var module=RailPortalSpan.fit(portal,portalRow,lanes,portalSeeds,portalXs,foot,edit==null?0:edit.width());
                var binding=new Binding(module.offset(),lanes.getFirst().height()+poleHeight());
                if(edit==null&&plan.surveyDeck()&&!supported(module.template(),binding,station)){
                    for(int move:new int[]{1,-1,2,-2,3,-3,4,-4}){
                        RailPortalSpan.Module trial;
                        try{trial=RailPortalSpan.fit(pole,rows.get(row),lanes,seeds,xs,move);}catch(IllegalArgumentException invalid){continue;}
                        var trialBinding=new Binding(trial.offset(),binding.y());
                        if(supported(trial.template(),trialBinding,station)){module=trial;binding=trialBinding;break;}
                    }
                }
                frameSockets=module.sockets();
                if(edit!=null&&edit.flipped()){
                    var sockets=new HashMap<>(frameSockets);
                    sockets.replaceAll((pos,s)->s.lane()<0?new RailPortalSpan.Socket(-1,pole.width()-1-s.sourceX()):s);
                    frameSockets=sockets;
                }
                placePole(module.template(),binding,station,"group",section,-1);
                for(var part:module.template().seeds())if(part.y()==portalRow.y()&&part.z()==portalRow.z())
                    plan.stretchPreview.add(rawPolePos(module.template(),binding,part,station));
            }
            poleStations.add(station);
        }
        frameSockets=Map.of();
        sharedLanes.clear();
        if(!neighbours.isEmpty()){
            var uniquePW=new LinkedHashSet<>(plan.pwWires);plan.pwWires.clear();plan.pwWires.addAll(uniquePW);
            var uniqueCEE=new LinkedHashSet<>(plan.wires);plan.wires.clear();plan.wires.addAll(uniqueCEE);
        }
    }
    private boolean mastSpace(RailTemplate pole,Binding binding,double station){
        for(var part:pole.seeds()){
            var pos=polePos(pole,binding,part,station);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var state=plan.blocks.get(pos.offset(x,0,z));
                if(state!=null&&RailPWConfig.isPW(state))return false;
            }
        }
        return true;
    }
    private boolean supported(RailTemplate t,Binding b,double station){
        int bottom=t.seeds().stream().mapToInt(RailRequest.Seed::y).min().orElseThrow();
        return t.seeds().stream().filter(s->s.y()==bottom&&!RailPortalSpan.contact(s))
            .allMatch(s->plan.sturdyDeck(rawPolePos(t,b,s,station).below()));
    }
    private V polePoint(RailTemplate pole,Binding b,RailRequest.Seed seed,double station) {
        var t=plan.path.frame(station,0,0,false,0).tangent();
        return plan.path.offset(station,seed.x()+b.x,seed.y()+b.y).add(new V(t.x(),0,t.z()).unit().mul(seed.z()-(pole.depth()-1)/2.0));
    }
    private record ShiftKey(Binding binding,double station) {}
    private final Map<ShiftKey,BlockPos> shifts=new HashMap<>();
    private BlockPos rawPolePos(RailTemplate pole,Binding b,RailRequest.Seed seed,double station) {return BlockPos.containing(RailPlan.vec(polePoint(pole,b,seed,station)));}
    private BlockState pwState(RailTemplate template,RailRequest.Seed seed,double station) {
        var t=plan.path.frame(station,0,0,false,0).tangent();double yaw=Math.atan2(t.x(),t.z());var state=RailPW.rotate(seed.state(),yaw);
        if(!isPWNode(state))return state;
        var sourceSupport=seed.pos().offset(RailPW.supportOffset(seed.state()));
        var support=template.seeds().stream().filter(s->s.pos().equals(sourceSupport)).findFirst();
        return support.isPresent()?RailPW.onSupport(state,RailPW.rotate(support.get().state(),yaw)):state;
    }
    private static BlockPos pwPos(RailTemplate template,RailRequest.Seed seed,BlockState state,java.util.function.Function<RailRequest.Seed,BlockPos> position) {
        var sourceSupport=seed.pos().offset(RailPW.supportOffset(seed.state()));
        var support=template.seeds().stream().filter(s->s.pos().equals(sourceSupport)).findFirst();
        return support.isPresent()?position.apply(support.get()).subtract(RailPW.supportOffset(state)):position.apply(seed);
    }
    private BlockPos shift(RailTemplate pole,Binding b,double station) {
        if(frameShift!=0)return BlockPos.ZERO;
        return shifts.computeIfAbsent(new ShiftKey(b,station),key->{
            var first=pole.seeds().stream().filter(s->RailPWConfig.isCantilever(s.state())).findFirst();
            if(first.isEmpty())return BlockPos.ZERO;
            var seed=first.get();var config=RailPW.config(pole,seed);var state=pwState(pole,seed,station);
            var source=RailPW.ports(seed.state(),config).getFirst().contact();
            var target=targetPort(pole,b,new Port(seed,0,seed.x()+source.x-.5,seed.y()+source.y),station);
            var pos=pwPos(pole,seed,state,item->rawPolePos(pole,b,item,station));
            var actual=Vec3.atLowerCornerOf(pos).add(RailPW.ports(state,config).getFirst().contact());
            return new BlockPos((int)Math.round(target.x()-actual.x),0,(int)Math.round(target.z()-actual.z));
        });
    }
    private BlockPos polePos(RailTemplate pole,Binding b,RailRequest.Seed seed,double station) {return rawPolePos(pole,b,seed,station).offset(shift(pole,b,station));}
    private V targetPort(RailTemplate pole,Binding b,Port port,double station) {
        var seed=port.seed();double longitudinal=seed.z()-(pole.depth()-1)/2.0;
        if(RailPWConfig.isCantilever(seed.state()))longitudinal+=RailPW.ports(seed.state(),RailPW.config(pole,seed)).get(port.index()).contact().z-.5;
        var t=plan.path.frame(station,0,0,false,0).tangent();
        return plan.path.offset(station,port.x()+b.x-frameShift,port.y()+b.y).add(new V(t.x(),0,t.z()).unit().mul(longitudinal));
    }
    private Map<BlockPos,RailPWFrame.Part> poleFrame(boolean record,RailTemplate pole,Binding b,double station){
        return pwFrame(pole).layout(plan,record,request.placement().bridge(),item->polePoint(pole,b,item,station),
            item->frame(station).yaw(),item->true);
    }
    private final Map<Double,Map<BlockPos,RailPWFrame.Part>> sampledFrames=new HashMap<>();
    private V placedPort(RailTemplate pole,Binding b,Port port,double station,int sequence) {
        var seed=port.seed();
        if(!RailPWConfig.isCantilever(seed.state()))return RailPlan.point(polePos(pole,b,seed,station).getBottomCenter());
        var state=pwState(pole,seed,station);var pos=pwPos(pole,seed,state,item->polePos(pole,b,item,station));
        var part=precise(pole)?sampledFrames.computeIfAbsent(station,k->poleFrame(false,pole,b,station)).get(seed.pos()):null;
        if(part!=null){state=part.state();pos=part.host();}
        var original=RailPW.config(pole,seed);var source=RailPW.ports(seed.state(),original).getFirst().contact();
        var target=targetPort(pole,b,new Port(seed,0,seed.x()+source.x-.5,seed.y()+source.y),station);
        var t=plan.path.frame(station,0,0,false,0).tangent();var lateral=new Vec3(t.z(),0,-t.x()).normalize();
        var adjusted=RailPW.fitWidth(state,RailPW.alternating(original,sequence),pos,RailPlan.vec(target).add(lateral.scale(sequence%2==0?-.25:.25)),lateral,part==null?null:part.pose());
        var contact=RailPW.ports(state,adjusted).get(port.index()).contact();
        return RailPlan.point(Vec3.atLowerCornerOf(pos).add(part==null?contact:part.pose().point(contact)));
    }
    private void fitPoleSpan(RailTemplate pole,Binding b,List<Port> ports,double a,double z,List<Double> stations,int depth) {
        boolean valid=true;
        if(request.wires())for(var port:ports) {
            var seed=port.seed();
            // Subdivision changes parity; both possible Inner/Outer orders must
            // satisfy the same final native-contact test used during placement.
            for(int parity=0;parity<(RailPWConfig.isCantilever(seed.state())?2:1);parity++) {
                var from=placedPort(pole,b,port,a,parity);var to=placedPort(pole,b,port,z,1-parity);
                if(RailWireGeometry.deviation(plan.path,port.x()+b.x,a,z,from,to)>.75)valid=false;
            }
        }
        if(!valid){require(z-a>=8&&depth<6,"接触线偏离线路超过 0.75 格，请放缓曲线或调整模板");double mid=(a+z)/2;fitPoleSpan(pole,b,ports,a,mid,stations,depth+1);fitPoleSpan(pole,b,ports,mid,z,stations,depth+1);}
        else stations.add(z);
    }
    private void placePole(RailTemplate pole,Binding binding,double station,String group) {
        placePole(pole,binding,station,group,-1,-1);
    }
    private void placePole(RailTemplate pole,Binding binding,double station,String group,int section,int lane) {
        var rotation=rotationAt(station);Map<BlockPos,RailRequest.Seed> source=new HashMap<>();
        for(var seed:pole.seeds())source.put(seed.pos(),seed);
        var fine=precise(pole)?poleFrame(true,pole,binding,station):Map.<BlockPos,RailPWFrame.Part>of();
        var beamPositions=new HashMap<>(!precise(pole)&&RailPWConfig.hasBrackets(pole)?RailPW.brackets(plan,pole,frame(station).yaw(),item->polePos(pole,binding,item,station)):Map.<BlockPos,BlockPos>of());
        if(!precise(pole)&&pole.seeds().stream().anyMatch(s->RailPWConfig.isPW(s.state())))RailPWBrackets.trimUnmappedSupports(plan,pole,item->polePos(pole,binding,item,station),beamPositions,item->true);
        java.util.function.Function<RailRequest.Seed,BlockPos> position=item->beamPositions.getOrDefault(item.pos(),polePos(pole,binding,item,station));
        if(section>=0){
            var supports=pole.seeds().stream().filter(s->isPole(s.state())||RailPWConfig.isPW(s.state())&&RailPW.isMast(s.state())).toList();
            if(supports.isEmpty())supports=pole.seeds();
            int bottom=supports.stream().mapToInt(RailRequest.Seed::y).min().orElseThrow();
            for(var s:supports)if(s.y()==bottom){
                var part=fine.get(s.pos());var pos=part==null?position.apply(s):part.host();if(pos==null)continue;
                var foot=RailPlan.point(pos.getBottomCenter());
                if(part!=null)foot=foot.add(new V(part.pose().dx(),part.pose().dy(),part.pose().dz()));
                plan.masts.add(new RailPlan.Mast(section,lane,foot,station));
            }
        }
        if(plan.surveyDeck()){
            var fit=new RailFootFit(plan,1,0,0);
            var hangers=RailPWPortal.hangingFeet(pole);
            for(var seed:pole.seeds()){
                if(!RailPWConfig.isPW(seed.state())||!(seed.state().getBlock() instanceof de.mrjulsen.paw.block.abstractions.IHorizontalExtensionConnectable)
                    ||hangers.contains(seed.pos())||source.containsKey(seed.pos().below())&&RailPWConfig.isPW(source.get(seed.pos().below()).state()))continue;
                var part=fine.get(seed.pos());
                if(part==null){
                    if(precise(pole))continue;
                    var pos=position.apply(seed);if(pos==null)continue;
                    part=new RailPWFrame.Part(pos,pwState(pole,seed,station),new RailPose(0,0,0));
                }
                fit.add(part,polePoint(pole,binding,seed,station),true);
            }
            double clearance=fit.clearance();
            if(Double.isFinite(clearance))plan.footClearance.merge(station,clearance,Math::min);
        }
        for(var seed:pole.seeds().stream().sorted(Comparator.comparingInt((RailRequest.Seed s)->isPWNode(s.state())?1:0).thenComparingInt(RailRequest.Seed::z)).toList()) {
            if(beamPositions.containsKey(seed.pos())&&beamPositions.get(seed.pos())==null)continue;
            if(!precise(pole)&&RailPWConfig.isBracket(seed.state())||seed.state().is(Blocks.STRUCTURE_VOID)||RailTemplate.isStrut(seed.state().getBlock()))continue;
            if(RailPWConfig.isPW(seed.state())){if(beamPositions.containsKey(seed.pos())&&!isPWNode(seed.state()))continue;if(!precise(pole)||fine.containsKey(seed.pos()))placePW(pole,seed,station,group,position,binding,fine.get(seed.pos()));continue;}
            var pos=position.apply(seed);var state=seed.state().rotate(rotation);
            if(isElectrical(state))placeElectrical(frameRun(group,seed,state.getBlock()),pos,state,station,polePoint(pole,binding,seed,station));else plan.putBlock(pos,state);
        }
        for(var seed:pole.seeds()) {
            if(seed.state().hasBlockEntity()||RailPWConfig.isPW(seed.state())||isElectrical(seed.state())||seed.state().is(Blocks.STRUCTURE_VOID))continue;
            for(var adjacent:List.of(seed.pos().east(),seed.pos().above(),seed.pos().south())) {
                var next=source.get(adjacent);if(next==null||next.state().hasBlockEntity()||RailPWConfig.isPW(next.state())||isElectrical(next.state())||next.state().is(Blocks.STRUCTURE_VOID))continue;
                var delta=RailPlan.point(Vec3.atLowerCornerOf(shift(pole,binding,station)));var a=polePoint(pole,binding,seed,station).add(delta);var b=polePoint(pole,binding,next,station).add(delta);
                GridLine.trace(new GridLine.Point(a.x(),a.y(),a.z()),new GridLine.Point(b.x(),b.y(),b.z()),cell->{var p=new BlockPos(cell.x(),cell.y(),cell.z());if(!plan.blocks.containsKey(p))plan.putBlock(p,seed.state().rotate(rotation));});
            }
        }
        if(request.tunnel())for(int z=0;z<pole.depth();z++)for(int y=0;y<pole.height();y++)for(int x=0;x<pole.width();x++) {
            var local=new BlockPos(x,y,z);if(source.containsKey(local))continue;
            var air=new RailRequest.Seed(x,y,z,Blocks.AIR.defaultBlockState());
            plan.putBlock(polePos(pole,binding,air,station),air.state());
            for(var neighbor:List.of(local.east(),local.south())) {
                if(neighbor.getX()>=pole.width()||neighbor.getZ()>=pole.depth()||source.containsKey(neighbor))continue;
                var next=new RailRequest.Seed(neighbor.getX(),y,neighbor.getZ(),air.state());
                var delta=RailPlan.point(Vec3.atLowerCornerOf(shift(pole,binding,station)));
                var a=polePoint(pole,binding,air,station).add(delta);var b=polePoint(pole,binding,next,station).add(delta);
                GridLine.trace(new GridLine.Point(a.x(),a.y(),a.z()),new GridLine.Point(b.x(),b.y(),b.z()),cell->plan.putBlock(new BlockPos(cell.x(),cell.y(),cell.z()),air.state()));
            }
        }
        for(var edge:pole.struts()) {var a=source.get(edge.from());var b=source.get(edge.to());addStrut(polePos(pole,binding,a,station),a.state().rotate(rotation),polePos(pole,binding,b,station),b.state().rotate(rotation));}
    }
    private void placePW(RailTemplate template,RailRequest.Seed seed,double station,String group,java.util.function.Function<RailRequest.Seed,BlockPos> position,Binding binding,RailPWFrame.Part part) {
        var t=plan.path.frame(station,0,0,false,0).tangent();var state=part==null?pwState(template,seed,station):part.state();
        var pos=part==null?position.apply(seed):part.host();
        if(!isPWNode(state)){plan.putRigidBlock(pos,state);return;}
        var sourceSupport=seed.pos().offset(RailPW.supportOffset(seed.state()));
        var supportSeed=template.seeds().stream().filter(s->s.pos().equals(sourceSupport)).findFirst();
        if(part==null&&supportSeed.isPresent()) {
            var support=plan.blocks.get(position.apply(supportSeed.get()));
            if(support!=null)state=RailPW.onSupport(state,support);
        }
        if(part==null)pos=pwPos(template,seed,state,position);
        var run=frameRun(group,seed,state.getBlock());
        resume(run);
        if(part==null){var placement=RailPW.placement(plan,pos,state,request.repair()&&!plan.placement().bridge().enabled());pos=placement.pos();state=placement.state();}
        if(plan.blocks.containsKey(pos)&&!plan.blocks.get(pos).isAir()&&!RailPlan.ordinary(plan.blocks.get(pos))){plan.putBlock(pos,state);previous.remove(run);return;}
        var config=RailPW.config(template,seed);
        var templateShift=binding==null?templateShift(template):RailTerrain.Alignment.NONE;
        if(RailPWConfig.isCantilever(state)) {
            var source=RailPW.ports(seed.state(),config).getFirst().contact();
            var sequenceRun=run;
            if(terrainSection>=0) {
                double x=seed.x()+source.x-.5-template.pivot()+templateShift.lateral();
                var lane=rails.stream().min(Comparator.comparingDouble(s->Math.abs(s.x()+s.offsetX()-request.base().pivot()-x))).orElseThrow();
                sequenceRun=new Run("terrain-alternating",lane.x(),lane.y(),null);
            }
            int index=pwSequence.merge(sequenceRun,1,Integer::sum)-1;
            var port=new Port(seed,0,seed.x()+source.x-.5,seed.y()+source.y);
            var target=binding==null?plan.path.offset(station,port.x()-template.pivot()+templateShift.lateral(),port.y()+templateShift.height()).add(new V(t.x(),0,t.z()).unit().mul(source.z-.5)):targetPort(template,binding,port,station);
            var contactLane=contactLanes.get(run);
            if(contactLane!=null){
                var track=groupPaths.get(contactLane);
                double shift=lateral(station,track.at(peerStation(track,station)))-lateral(station,target);
                target=target.add(new V(t.z(),0,-t.x()).unit().mul(shift));
            }
            var lateral=new Vec3(t.z(),0,-t.x()).normalize();
            config=RailPW.alternating(config,index);
            config=RailPW.fitWidth(state,config,pos,RailPlan.vec(target).add(lateral.scale(index%2==0?-.25:.25)),lateral,part==null?null:part.pose());
        }
        RailPW.add(plan,pos,state,config);remember(run,pos,state,station);
        if(terrainSection>=0&&plan.pwNodes.containsKey(pos)) {
            var sourcePorts=RailPW.ports(seed.state(),RailPW.config(template,seed));
            var sourceOrder=portOrder(sourcePorts,new V(0,0,1));var targetOrder=portOrder(plan.pwNodes.get(pos).ports(),t);
            for(int i=0;i<sourceOrder.size();i++) {
                var port=sourcePorts.get(sourceOrder.get(i)).contact();
                terrainWires.add(terrainSection,run,pos,targetOrder.get(i),station,seed.x()+port.x-.5-template.pivot()+templateShift.lateral(),seed.y()+port.y+templateShift.height(),
                    RailPWConfig.isCantilever(state)?RailTerrainWires.Family.PW_CONTACT:RailTerrainWires.Family.PW_POWER);
            }
        }
        for(var wireRun:wireRuns(run))connectPW(wireRun,pos,station,t,template,seed,binding,templateShift);
    }
    private void connectPW(Run run,BlockPos pos,double station,V t,RailTemplate template,RailRequest.Seed seed,Binding binding,RailTerrain.Alignment templateShift){
        var from=previous.put(run,pos);var oldStation=previousStation.put(run,station);
        if(!request.wires()||from==null||from.equals(pos))return;
        var a=plan.pwNode(from);var b=plan.pwNodes.get(pos);
        if(a==null||b==null)return;
        if(a.ports().size()!=b.ports().size()){plan.issue(pos,"P&W 同一模板列的子腕臂数量不同");return;}
        var fromOrder=portOrder(a.ports(),plan.path.frame(oldStation,0,0,false,0).tangent());var toOrder=portOrder(b.ports(),t);
        var sourcePorts=RailPW.ports(seed.state(),RailPW.config(template,seed));var sourceOrder=portOrder(sourcePorts,new V(0,0,1));
        for(int i=0;i<b.ports().size();i++) {
            int fromPort=fromOrder.get(i),toPort=toOrder.get(i);
            plan.pwWires.add(new RailPlan.PWWire(from,pos,fromPort,toPort));
            if(!b.catenary())continue;
            // Test the actual native contact segment against the offset source track,
            // so quantized cantilevers cannot silently drift away on long curves.
            var source=sourcePorts.get(sourceOrder.get(i)).contact();
            double lateral=seed.x()+source.x-.5-template.pivot()+templateShift.lateral();
            if(binding!=null)lateral=seed.x()+source.x-.5+binding.x;
            var start=RailPlan.point(plan.pwPosition(from,fromPort,false));var end=RailPlan.point(plan.pwPosition(pos,toPort,false));
            var lane=contactLanes.get(run);
            var track=lane==null?plan.path:groupPaths.get(lane);
            double x=lane==null?lateral:0, aStation=lane==null?oldStation:peerStation(track,oldStation);
            double bStation=lane==null?station:peerStation(track,station);
            var error=RailWireGeometry.measure(track,x,aStation,bStation,start,end);
            plan.addContactSpan(new RailPlan.ContactSpan(start,end,bStation-aStation,error.distance(),
                RailWireGeometry.lateralOffset(track,x,start,aStation),RailWireGeometry.lateralOffset(track,x,end,bStation),oldStation,station));
            if(error.distance()>.75)plan.issue(BlockPos.containing(RailPlan.vec(error.wirePoint())),
                String.format(Locale.ROOT,"P&W 接触线偏离线路 %.2f 格（上限 0.75 格），请检查此跨的腕臂位置",error.distance()));
        }
    }
    private static List<Integer> portOrder(List<RailPlan.PWPort> ports,V tangent) {
        var order=new ArrayList<Integer>();for(int i=0;i<ports.size();i++)order.add(i);
        order.sort(Comparator.comparingDouble(i->ports.get(i).contact().x*tangent.z()-ports.get(i).contact().z*tangent.x()));return order;
    }
    private BlockPos placeElectrical(Run run,BlockPos pos,BlockState state,double station,V target) {
        boolean holder=state.getBlock() instanceof CatenaryHolderBlock;
        var original=pos;
        var tangent=plan.path.frame(station,0,0,false,0).tangent();final int y=pos.getY();
        pos=plan.resolvePosition(pos,state,q->!holder||q.getY()==y&&Math.abs((q.getX()+.5-target.x())*tangent.z()-(q.getZ()+.5-target.z())*tangent.x())/tangent.horizontal()<=.75);
        if(!plan.putBlock(pos,state)){previous.remove(run);return pos;}
        var device=(ElectricalDeviceBlock<?>)state.getBlock();
        var nodes=Map.copyOf(device.getNodePositions(null,pos,state));
        plan.electricalNodes.putIfAbsent(pos,nodes);
        var runs=wireRuns(run);
        if(holder){plan.holders.add(pos);
            if(runs.size()>1)catenaryRepair.pin(pos);
            for(var wireRun:runs)if(contactLanes.containsKey(wireRun)){
                var lane=groupPaths.get(contactLanes.get(wireRun));var s=peerStation(lane,station);
                catenaryRepair.add(wireRun,pos,original,lane.at(s),s);catenaryRepair.track(wireRun,lane);
            }else catenaryRepair.add(wireRun,pos,original,target,station);
        }
        if(terrainSection>=0) {
            if(holder)terrainWires.add(terrainSection,run,pos,0,station,lateral(station,target),target.y()-plan.path.at(station).y(),RailTerrainWires.Family.CEE_CONTACT);
            else for(var entry:nodes.entrySet()) {
                var point=RailPlan.point(Vec3.atLowerCornerOf(pos).add(entry.getValue()));
                terrainWires.add(terrainSection,run,pos,entry.getKey(),station,lateral(station,point),point.y()-plan.path.at(station).y(),RailTerrainWires.Family.CEE_POWER);
            }
        }
        resume(run);remember(run,pos,state,station);
        for(var wireRun:runs){
            var from=previous.put(wireRun,pos);previousStation.put(wireRun,station);
            if(!request.wires()||from==null||from.equals(pos))continue;
            if(holder) {
                if(plan.externalCEE.containsKey(from))seamLaterals.put(from,lateral(station,target));
                plan.wires.add(new RailPlan.Wire(from,pos));
            } else for(var id:nodes.keySet())if(plan.terminalPosition(from,id)!=null)plan.terminalWires.add(new RailPlan.TerminalWire(from,id,pos,id));
        }
        return pos;
    }
    private double lateral(double station,V point) {
        var t=plan.path.frame(station,0,0,false,0).tangent();var delta=point.sub(plan.path.at(station));
        return (delta.x()*t.z()-delta.z()*t.x())/t.horizontal();
    }
    private final Map<BlockPos,BlockPos> strutMoves=new HashMap<>();
    private void addStrut(BlockPos from,BlockState a,BlockPos to,BlockState b) {
        from=strutMoves.computeIfAbsent(from,p->plan.resolvePosition(p,a,q->true));
        to=strutMoves.computeIfAbsent(to,p->plan.resolvePosition(p,b,q->true));
        if(!plan.strutNodes.contains(from)){plan.putBlock(from,a);plan.strutNodes.add(from);}
        else if(!plan.blocks.get(from).equals(a))plan.issue(from,"pole strut 锚点朝向冲突");
        if(!plan.strutNodes.contains(to)){plan.putBlock(to,b);plan.strutNodes.add(to);}
        else if(!plan.blocks.get(to).equals(b))plan.issue(to,"pole strut 锚点朝向冲突");
        RailStruts.addPlan(plan,from,a,to,b);
    }
}
