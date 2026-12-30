package cn.axiomroads.loft.rail;

import com.george_vi.electroenergetics.config.CEEConfigs;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryConnection;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.lhwdev.minecraft.railx.flexiTrack.*;
import com.lhwdev.minecraft.railx.RailXConfig;
import com.omiyaplus.railx.height.FlexiTrackHeightAccess;
import com.omiyaplus.railx.placement.FinePlacement;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.track.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Main server thread only. History is owned by a player in one server session. */
public final class RailServer {
    private record Edit(ResourceLocation dimension,RailPlan plan,Map<BlockPos,BlockState> before,Map<BlockPos,BlockState> after) {}
    private static final Map<UUID,Deque<Edit>> undo=new HashMap<>(),redo=new HashMap<>();
    private static final Map<UUID,Long> lastRequest=new HashMap<>();
    private RailServer() {}
    public static void clear() { undo.clear();redo.clear();lastRequest.clear(); }
    public static void forget(UUID player) { undo.remove(player);redo.remove(player);lastRequest.remove(player); }
    public static String handle(ServerPlayer player,int action,ResourceLocation dimension,RailRequest request) {
        require(player.hasPermissions(2),"铁路施工需要管理员权限（等级 2）");
        // Axiom's editor can switch the server player to spectator for free camera movement.
        require(player.isCreative()||player.isSpectator(),"铁路施工需要创造模式或旁观者模式（支持 Axiom 编辑模式）");
        long now=player.serverLevel().getGameTime();
        Long last=lastRequest.put(player.getUUID(),now);
        require(last==null||now-last>=10,"操作过快，请稍后再试");
        ServerLevel level=player.serverLevel();
        require(level.dimension().location().equals(dimension),"维度已变化，请重新预览");
        Deque<Edit> u=undo.computeIfAbsent(player.getUUID(),k->new ArrayDeque<>());
        Deque<Edit> r=redo.computeIfAbsent(player.getUUID(),k->new ArrayDeque<>());
        if(action==0) {
            require(request!=null,"缺少施工数据");
            // Reject faraway control polygons before expensive planning.
            for(var p:request.controls())require(p.finite()&&player.position().distanceToSqr(RailPlan.vec(p))<=4608.0*4608,"控制点超过施工距离 4608 格");
            RailPlan plan=new RailPlan(request,null,player.serverLevel());
            var before=preflight(player,plan);
            apply(level,plan,before);
            remember(player,dimension,plan,before);
            if(request.pavingExisting())return plan.bedSummary();
            return "已铺设 "+plan.curves.size()+" 段轨道、"+plan.electricalNodes.size()+" 个 CEE 节点、"+plan.wires.size()+" 跨接触网、"+plan.terminalWires.size()+" 段电线、"+plan.struts.size()+" 段门架横梁、"+plan.pwNodes.size()+" 个 P&W 节点、"+plan.pwWires.size()+" 跨 P&W 连线；可用铁路撤销。";
        }
        require(action==1||action==2,"未知操作");
        Deque<Edit> source=action==1?u:r,target=action==1?r:u;
        require(!source.isEmpty(),action==1?"没有可撤销的铁路施工":"没有可重做的铁路施工");
        Edit edit=source.getLast();
        require(edit.dimension.equals(dimension),"上次铁路施工位于另一个维度");
        Map<BlockPos,BlockState> expected=action==1?edit.after:edit.before;
        for(var entry:expected.entrySet()) {
            checkPosition(player,entry.getKey());
            require(level.getBlockState(entry.getKey()).equals(entry.getValue()),"施工区域已被修改，停止撤销／重做："+entry.getKey().toShortString());
        }
        if(expected instanceof RailSnapshot snap)snap.checkEntities(level);
        if(action==1) {
            checkConnections(level,edit.plan);
            remove(level,edit.plan,edit.before);
        } else {
            preflight(player,edit.plan);
            apply(level,edit.plan,edit.before);
            edit=new Edit(edit.dimension,edit.plan,edit.before,snapshot(level,edit.before.keySet()));
        }
        source.removeLast();target.addLast(edit);
        RailRouteHistory.get(player).built(player,edit.plan.editId,action==2);
        return action==1?"已撤销轨道、CEE／P&W 接触网及杆件。":"已重做轨道、CEE／P&W 接触网及杆件。";
    }
    static void authorize(ServerPlayer player,ResourceLocation dimension) {
        require(player.hasPermissions(2),"铁路施工需要管理员权限（等级 2）");
        require(player.isCreative()||player.isSpectator(),"铁路施工需要创造模式或旁观者模式");
        require(player.serverLevel().dimension().location().equals(dimension),"维度已变化，请重新预览");
    }
    record HistoryAction(RailPlan plan,Map<BlockPos,BlockState> before,Map<BlockPos,BlockState> expected) {}
    static HistoryAction historyAction(ServerPlayer player,int action,ResourceLocation dimension) {
        historyPositions(player,action,dimension);
        var edit=(action==1?undo:redo).get(player.getUUID()).getLast();
        return new HistoryAction(edit.plan,edit.before,action==1?edit.after:edit.before);
    }
    static void checkHistory(ServerPlayer player,int action,HistoryAction edit) {
        var level=player.serverLevel();
        for(var e:edit.expected.entrySet()){checkPosition(player,e.getKey());require(level.getBlockState(e.getKey()).equals(e.getValue()),"施工区域已被修改，停止撤销／重做："+e.getKey().toShortString());}
        if(edit.expected instanceof RailSnapshot saved)saved.checkEntities(level);
        if(action==1)checkConnections(level,edit.plan);
    }
    static void finishHistory(ServerPlayer player,int action) {
        var source=(action==1?undo:redo).get(player.getUUID());var target=(action==1?redo:undo).computeIfAbsent(player.getUUID(),id->new ArrayDeque<>());
        var edit=source.removeLast();
        target.addLast(action==2?new Edit(edit.dimension,edit.plan,edit.before,snapshot(player.serverLevel(),edit.before.keySet())):edit);
        RailRouteHistory.get(player).built(player,edit.plan.editId,action==2);
    }
    static Set<BlockPos> historyPositions(ServerPlayer player,int action,ResourceLocation dimension) {
        authorize(player,dimension);
        var source=(action==1?undo:redo).get(player.getUUID());
        require(source!=null&&!source.isEmpty(),"没有可撤销／重做的铁路施工");
        var edit=source.getLast();require(edit.dimension.equals(dimension),"上次施工位于其他维度");
        return edit.before.keySet();
    }
    static RailAnchors continuation(ServerPlayer player) {
        var history=undo.get(player.getUUID());
        if(history==null)return RailAnchors.NONE;
        for(var it=history.descendingIterator();it.hasNext();){
            var edit=it.next();
            if(!edit.dimension.equals(player.serverLevel().dimension().location())||edit.plan.terminals.isEmpty())continue;
            if(edit.plan.terminals.size()>4||edit.plan.routeCount>1)return RailAnchors.NONE;
            if(edit.plan.terminals.size()>1){
                var level=player.serverLevel();
                if(!edit.plan.terminals.stream().allMatch(level::hasChunkAt))return RailAnchors.NONE;
                try{return RailAnchors.grouped(edit.plan.terminals.stream().map(p->RailAnchors.capture(level,p)).toList(),List.of(),edit.plan.receipt());}
                catch(IllegalArgumentException changed){return RailAnchors.NONE;}
            }
            var pos=edit.plan.terminals.getFirst();
            if(!player.serverLevel().hasChunkAt(pos))return RailAnchors.NONE;
            try{return new RailAnchors(RailAnchors.capture(player.serverLevel(),pos),null,edit.plan.receipt());}
            catch(IllegalArgumentException changed){return RailAnchors.NONE;}
        }
        return RailAnchors.NONE;
    }
    static void remember(ServerPlayer player,ResourceLocation dimension,RailPlan plan,Map<BlockPos,BlockState> before) {
        var history=undo.computeIfAbsent(player.getUUID(),k->new ArrayDeque<>());
        history.addLast(new Edit(dimension,plan,before,snapshot(player.serverLevel(),before.keySet())));
        long cells=0;for(var edit:history)cells+=edit.before.size();
        while(history.size()>8||cells>2_000_000&&history.size()>1)cells-=history.removeFirst().before.size();
        redo.computeIfAbsent(player.getUUID(),k->new ArrayDeque<>()).clear();
        RailRouteHistory.get(player).remember(player,plan);
    }
    static Map<BlockPos,BlockState> preflight(ServerPlayer player,RailPlan p) {
        p.validatePlacement();
        var level=player.serverLevel();
        if(p.blocks.values().stream().anyMatch(RailPWConfig::isPW))RailPWHosts.resolve(p,player);
        var seam=p.anchors().seam();
        if(seam!=null){
            var source=undo.getOrDefault(player.getUUID(),new ArrayDeque<>()).stream()
                .filter(e->e.dimension.equals(level.dimension().location())&&e.plan.editId.equals(seam.owner())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("续建施工记录已失效，请重新读取端点"));
            require(source.plan.terminals.contains(p.anchors().start().pos())&&seam.equals(source.plan.receipt()),"续建端口已变化");
            if(!seam.ports().isEmpty()&&p.electrifiedTemplate())
                require(source.plan.terrain==null&&p.terrain==null&&source.plan.wireTemplate().equals(p.wireTemplate())&&source.plan.placement().side()==p.placement().side(),"电气续建需要沿用上一段的网架模板和侧别");
            for(var port:seam.ports()){
                checkPosition(player,port.pos());
                require(level.getBlockState(port.pos()).equals(port.state())&&!p.blocks.containsKey(port.pos())&&!p.strutFootprint.contains(port.pos()),"续建范围侵入旧端口或接点已变化："+port.pos().toShortString());
                if(port.config()!=null){
                    var id=source.plan.pwNodeIds.getOrDefault(port.pos(),source.plan.inheritedPwIds.get(port.pos()));
                    RailPW.verifyExternal(level,port,id);p.inheritedPwIds.put(port.pos(),id);
                }
                else require(!InfrastructureSavedData.load(level).getNodesAt(port.pos()).isEmpty(),"旧 CEE 端口已删除");
            }
        }
        if(p.placement().route().active()){
            p.placement().route().verify(level);
            for(var peer:p.placement().group().peers())peer.verify(level);
            if(p.designRequest().pavingExisting())RailPaver.keepOpenCells(level,p);
            Set<BlockPos> targets=new HashSet<>(p.blocks.keySet());targets.addAll(p.strutFootprint);
            if(net.neoforged.fml.ModList.get().isLoaded("pantographsandwires"))RailPW.checkEmpty(level,targets);
            for(var pos:targets){
                var state=level.getBlockState(pos);
                require(!com.simibubi.create.AllBlocks.FAKE_TRACK.has(state)&&!(state.getBlock() instanceof ITrackBlock)&&state.canBeReplaced()&&level.getBlockEntity(pos)==null,"网架侵入既有轨道或结构："+pos.toShortString());
            }
        }
        RailVegetation.verify(level,p);
        p.preservedTracks.clear();
        for(var anchor:p.anchors().all()) {
            RailAnchors.verify(level,anchor);
            if(anchor.junction()) {

                var old=((TrackBlockEntity)level.getBlockEntity(anchor.pos())).getConnections();
                for(var curve:p.curves){
                    var from=curve.bePositions.getFirst();var to=curve.bePositions.getSecond();
                    if(from.equals(anchor.pos())||to.equals(anchor.pos()))
                        require(!old.containsKey(from.equals(anchor.pos())?to:from),"这两个节点已由同一段轨道连接");
                }
            }
            p.preservedTracks.put(anchor.pos(),Map.copyOf(((TrackBlockEntity)level.getBlockEntity(anchor.pos())).getConnections()));
        }
        var railConfig=RailXConfig.Server.Value.getFlexiTrak();
        for(var curve:p.curves) {
            String radius=RailPlan.radiusProblem(curve);
            require(radius==null,radius);
            require(curve.getLength()<=railConfig.getPlacementLength().getAsInt(),"轨道分段超过服务器 RailX 长度限制");
        }
        var branch=p.anchors().start();
        if(p.junctionBuild()){
            p.sharedDevices.clear();p.sharedWires.clear();p.sharedTerminalWires.clear();
            if(!p.electricalNodes.isEmpty()){
                var network=InfrastructureSavedData.load(level);
                for(var e:p.electricalNodes.entrySet()){
                    var pos=e.getKey();
                    if(level.getBlockState(pos).equals(p.blocks.get(pos))&&e.getValue().keySet().stream()
                            .allMatch(id->network.getNodes().contains(new InWorldNode(id,pos))))p.sharedDevices.add(pos);
                }
                for(var w:p.wires)if(p.sharedDevices.contains(w.from())&&p.sharedDevices.contains(w.to())&&
                    network.getAllCatenaryConnections().contains(new CatenaryConnection(w.from(),w.to())))p.sharedWires.add(w);
                for(var w:p.terminalWires)if(p.sharedDevices.contains(w.from())&&p.sharedDevices.contains(w.to())&&
                    network.getConnectionData(terminal(w))!=null)p.sharedTerminalWires.add(w);
            }
            // Ballast and tunnel air share the existing right of way. Keep existing devices
            // and real track nodes when only a decorative part of the template covers them.
            p.blocks.entrySet().removeIf(e->{
                var pos=e.getKey();var old=level.getBlockState(pos);
                if(!(e.getValue().isAir()||RailPlan.ordinary(e.getValue())||p.pavingMaterials.containsKey(pos))
                        ||!junctionDevice(old)&&level.getBlockEntity(pos)==null)return false;
                p.pavingMaterials.remove(pos);return true;
            });
        }
        Set<BlockPos> footprint=new LinkedHashSet<>(p.blocks.keySet());footprint.addAll(p.fakeTracks);
        footprint.addAll(p.strutFootprint);
        footprint.addAll(RailBlockConnections.affected(level,p));
        if(p.junctionBuild())footprint.removeIf(pos->!p.blocks.containsKey(pos)&&!p.strutFootprint.contains(pos)
            &&(junctionDevice(level.getBlockState(pos))||level.getBlockEntity(pos)!=null));
        if(p.junctionBuild())footprint.removeAll(p.preservedTracks.keySet());
        footprint.removeAll(p.sharedDevices);
        for(BlockPos pos:footprint){checkPosition(player,pos);
            if(p.junctionBuild())require(!(level.getBlockState(pos).getBlock() instanceof ITrackBlock),"两个实体轨道节点占用同一格："+pos.toShortString());
            if(p.placement().route().active())require(!(level.getBlockState(pos).getBlock() instanceof ITrackBlock)&&!com.simibubi.create.AllBlocks.FAKE_TRACK.has(level.getBlockState(pos)),"网架写入范围与既有轨道重叠");
        }
        if(p.anchors().any()&&!p.junctionBuild())for(var pos:footprint){
            if(p.preservedTracks.containsKey(pos))continue;
            var state=level.getBlockState(pos);
            require(!(state.getBlock() instanceof ITrackBlock)&&!RailStructures.isElectrical(state)&&!RailStructures.isPole(state)&&!RailPWConfig.isPW(state)&&!RailTemplate.isStrut(state.getBlock()),"接线占地触及既有轨道或网架："+pos.toShortString());
        }
        if(p.routeCount>1&&!p.junctionBuild())for(var pos:footprint){var state=level.getBlockState(pos);require(!(state.getBlock() instanceof ITrackBlock)&&!AllBlocks.FAKE_TRACK.has(state)&&!RailStructures.isElectrical(state)&&!RailPWConfig.isPW(state),"工程占地触及既有轨道或设备："+pos.toShortString());}
        for(var pos:p.posedCells.keySet())checkPosition(player,pos);
        checkPoleBoundaries(level,p);
        
        if(!p.pwNodes.isEmpty()||p.blocks.values().stream().anyMatch(RailPWConfig::isBracket))RailPW.preflight(level,p);
        // CEE maintains wires outside block NBT; check stale/external nodes separately.
        if(!p.electricalNodes.isEmpty()) {
            for(var wire:p.wires) {
                double distance=Math.sqrt(wire.from().distSqr(wire.to()));
                require(distance<=CEEConfigs.server().maxCatenaryLength.get()&&distance<=CEEConfigs.server().maxWireLength.get(),"接触网跨距超过服务器 CEE 限制，请减小杆距");
            }
            for(var wire:p.terminalWires)require(p.terminalPosition(wire.from(),wire.fromId()).distanceTo(p.terminalPosition(wire.to(),wire.toId()))<=Math.min(CEEConfigs.server().maxWireLength.get(),CEEWireTypes.STANDARD.get().getMaxLength()),"普通电线跨度超过服务器 CEE 限制，请缩短模板或减小独立杆距");
        }
        var before=new RailSnapshot(level,footprint,true);
        for(var pos:before.keySet())checkPosition(player,pos);
        return before;
    }
    private static boolean junctionDevice(BlockState state){
        return state.getBlock() instanceof ITrackBlock||AllBlocks.FAKE_TRACK.has(state)||RailStructures.isElectrical(state)
            ||RailStructures.isPole(state)||RailPWConfig.isPW(state)||RailTemplate.isStrut(state.getBlock());
    }
    private static boolean existingJunction(RailPlan plan,BlockPos pos){
        var a=plan.anchors().start();return a!=null&&a.junction()&&a.pos().equals(pos);
    }
    static void checkPosition(ServerPlayer p,BlockPos pos) {
        var l=p.serverLevel();
        require(l.hasChunkAt(pos)&&!l.isOutsideBuildHeight(pos),"施工区域未加载或超出建筑高度："+pos.toShortString());
        require(l.getWorldBorder().isWithinBounds(pos)&&l.mayInteract(p,pos),"施工区域超出边界或受到保护");
        require(p.position().distanceToSqr(pos.getCenter())<=4608.0*4608,"施工区域超过 4608 格");
    }
    static Map<BlockPos,BlockState> snapshot(ServerLevel level,Collection<BlockPos> positions) {
        return new RailSnapshot(level,positions,false);
    }
    private static FlexiState state(RailPlan.Node n) {
        return new FlexiState(new FlexiShape.Single(FinePlacement.exact(RailPlan.vec(n.tangent()),RailPlan.vec(n.normal()))),null);
    }
    static void placeBlock(ServerLevel level,RailPlan plan,BlockPos pos,BlockState block) {
        // Struts delete empty/unpaired anchors on their first tick. Place both ends
        // and their reciprocal connections together in RailStruts.apply.
        if(plan.strutNodes.contains(pos)||existingJunction(plan,pos)||plan.sharedDevices.contains(pos))return;
        RailSnapshot.replace(level,pos,block);
        if(plan.poses.containsKey(pos)||RailPoseStore.get(level,pos)!=null)RailPoseStore.set(level,pos,plan.poses.get(pos));
        var node=plan.nodes.get(pos);
        // RailX onLoad destroys nodes with an empty shape and no connections. Initialise
        // each node in the same tick as setBlock, before the construction queue can yield.
        if(node!=null)initializeTrack(level,node);
    }
    private static FlexiTrackBlockEntity trackEntity(ServerLevel level,RailPlan.Node n) {
        var be=level.getBlockEntity(n.pos());
        require(be instanceof FlexiTrackBlockEntity,"RailX 轨道实体未生成："+n.pos().toShortString()
            +"，当前位置为 "+net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(n.pos()).getBlock()));
        return (FlexiTrackBlockEntity)be;
    }
    private static void initializeTrack(ServerLevel level,RailPlan.Node n) {
        var be=trackEntity(level,n);
        require(be instanceof FlexiTrackHeightAccess,"OmiyaPlus 坐标偏移接口不可用");
        var access=(FlexiTrackHeightAccess)be;
        access.railxOmiyaPlus$setHeight(n.center().y()-n.pos().getY());
        access.railxOmiyaPlus$setOffsetX(n.center().x()-n.pos().getX()-.5);
        access.railxOmiyaPlus$setOffsetZ(n.center().z()-n.pos().getZ()-.5);
        access.railxOmiyaPlus$setNeedsLegacyGraphCleanup(false);
        be.updateState(state(n));be.setChanged();be.notifyUpdate();
    }
    private static void apply(ServerLevel level,RailPlan plan,Map<BlockPos,BlockState> before) {
        try {
            if(before instanceof RailSnapshot saved)saved.detach(level);
            for(var e:plan.blocks.entrySet().stream().sorted(java.util.Comparator.comparingInt(e->plan.pwNodes.containsKey(e.getKey())?1:0)).toList()) {
                placeBlock(level,plan,e.getKey(),e.getValue());
                require(plan.strutNodes.contains(e.getKey())||level.getBlockState(e.getKey()).getBlock()==e.getValue().getBlock(),"服务器拒绝放置方块");
            }
            finishApply(level,plan);
        } catch(RuntimeException|LinkageError failure) {
            try { remove(level,plan,before); } catch(RuntimeException|LinkageError rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
    }
    static void finishApply(ServerLevel level,RailPlan plan) {
            if(!plan.pavingMaterials.isEmpty())RailPaver.apply(level,plan);
            for(var n:plan.nodes.values())trackEntity(level,n);
            var connections=new ArrayList<>(plan.curves);
            plan.preservedTracks.forEach((pos,saved)->{if(!existingJunction(plan,pos))connections.addAll(saved.values());});
            for(var expected:connections) {
                var curve=new BezierConnection(Couple.create(expected.bePositions.getFirst(),expected.bePositions.getSecond()),
                    Couple.create(expected.starts.getFirst(),expected.starts.getSecond()),Couple.create(expected.axes.getFirst(),expected.axes.getSecond()),
                    Couple.create(expected.normals.getFirst(),expected.normals.getSecond()),true,expected.hasGirder,expected.getMaterial());
                ((TrackBlockEntity)level.getBlockEntity(curve.bePositions.getFirst())).addConnection(curve);
                ((TrackBlockEntity)level.getBlockEntity(curve.bePositions.getSecond())).addConnection(curve.secondary());
            }
            if(!plan.struts.isEmpty())RailStruts.apply(level,plan);
            for(var pos:plan.electricalNodes.keySet()) {
                if(plan.sharedDevices.contains(pos))continue;
                var block=level.getBlockState(pos);
                ((ElectricalDeviceBlock<?>)block.getBlock()).ensureNodesExist(level,pos,block);
            }
            if(!plan.electricalNodes.isEmpty()) {
                var sd=InfrastructureSavedData.load(level);
                for(var wire:plan.wires) {
                    if(plan.sharedWires.contains(wire))continue;
                    require(!sd.isConnected(new InWorldNode(0,wire.from()),new InWorldNode(0,wire.to())),"CEE 连接已存在");
                    sd.connectCatenary(wire.from(),wire.to());
                }
                for(var wire:plan.terminalWires) {
                    if(plan.sharedTerminalWires.contains(wire))continue;
                    var edge=terminal(wire);
                    require(!sd.isConnected(edge.node1(),edge.node2()),"CEE 普通电线连接已存在");
                    sd.connect(edge.node1(),edge.node2(),CEEWireTypes.STANDARD.get());
                }
                sd.setDirty();
            }
            if(!plan.pwNodes.isEmpty())RailPW.apply(level,plan);
            RailBlockConnections.finish(level,plan);
            for(var root:plan.batchRoots)TrackPropagator.onRailAdded(level,root,level.getBlockState(root));
            for(var n:plan.nodes.values())level.scheduleTick(n.pos(),n.state().getBlock(),1);
            checkConnections(level,plan);
    }
    static void checkConnections(ServerLevel level,RailPlan p) {
        for(var entry:p.poses.entrySet())require(entry.getValue().equals(RailPoseStore.get(level,entry.getKey())),"P&W 构件姿态已变化："+entry.getKey().toShortString());
        checkPoleBoundaries(level,p);
        if(!p.pavingMaterials.isEmpty())RailPaver.check(level,p);
        Map<BlockPos,Integer> degrees=new HashMap<>();
        for(var c:p.curves) {
            for(var pos:List.of(c.bePositions.getFirst(),c.bePositions.getSecond()))degrees.merge(pos,1,Integer::sum);
            require(level.getBlockEntity(c.bePositions.getFirst()) instanceof TrackBlockEntity&&level.getBlockEntity(c.bePositions.getSecond()) instanceof TrackBlockEntity,"轨道实体已变化");
            var a=(TrackBlockEntity)level.getBlockEntity(c.bePositions.getFirst());
            var b=(TrackBlockEntity)level.getBlockEntity(c.bePositions.getSecond());
            var ab=a.getConnections().get(c.bePositions.getSecond());var ba=b.getConnections().get(c.bePositions.getFirst());
            require(ab!=null&&ba!=null&&ab.equalsSansMaterial(c)&&ba.equalsSansMaterial(c.secondary())&&ab.getMaterial()==c.getMaterial(),"轨道连接已变化");
        }
        for(var n:p.nodes.values()) {
            require(level.getBlockEntity(n.pos()) instanceof FlexiTrackBlockEntity,"轨道节点已变化");
            var be=(FlexiTrackBlockEntity)level.getBlockEntity(n.pos());
            var a=(FlexiTrackHeightAccess)be;
            var preserved=p.preservedTracks.getOrDefault(n.pos(),Map.of());
            for(var e:preserved.entrySet()){var actual=be.getConnections().get(e.getKey());require(actual!=null&&actual.equalsSansMaterial(e.getValue()),"既有轨道连接已变化");}
            require(be.getConnections().size()==degrees.getOrDefault(n.pos(),0)+preserved.size()&&(existingJunction(p,n.pos())||be.getState().write().equals(state(n).write())),"轨道方向或外部连接已变化");
            require(Math.abs(a.railxOmiyaPlus$getHeight()-(n.center().y()-n.pos().getY()))<1e-8&&Math.abs(a.railxOmiyaPlus$getOffsetX()-(n.center().x()-n.pos().getX()-.5))<1e-8&&Math.abs(a.railxOmiyaPlus$getOffsetZ()-(n.center().z()-n.pos().getZ()-.5))<1e-8,"轨道偏移已变化");
        }
        if(!p.struts.isEmpty())RailStruts.check(level,p);
        if(net.neoforged.fml.ModList.get().isLoaded("pantographsandwires"))RailPW.check(level,p);
        if(!p.electricalNodes.isEmpty()) {
            var sd=InfrastructureSavedData.load(level);
            Set<CatenaryConnection> expected=new HashSet<>();
            for(var w:p.wires)expected.add(new CatenaryConnection(w.from(),w.to()));
            Set<CatenaryConnection> actual=new HashSet<>();
            for(var c:sd.getAllCatenaryConnections())if(p.electricalNodes.containsKey(c.pos1())||p.electricalNodes.containsKey(c.pos2()))actual.add(c);
            actual.removeIf(c->!expected.contains(c)&&!ownedDevice(p,c.pos1())&&!ownedDevice(p,c.pos2()));
            require(actual.equals(expected),"CEE 接触网已被修改或连入了外部线路");
            Set<InWorldNodeConnection> expectedWires=new HashSet<>(),actualWires=new HashSet<>();
            for(var wire:p.terminalWires)expectedWires.add(terminal(wire));
            for(var entry:p.electricalNodes.entrySet()) {
                var pos=entry.getKey();var state=level.getBlockState(pos);
                require(state.getBlock() instanceof ElectricalDeviceBlock<?>,"CEE 接线设备已变化");
                require(((ElectricalDeviceBlock<?>)state.getBlock()).getNodePositions(level,pos,state).equals(entry.getValue()),"CEE 接线端口位置已变化");
                require(sd.getNodesAt(pos).size()==entry.getValue().size(),"CEE 节点数量已变化");
                for(int id:entry.getValue().keySet()) {
                    var node=new InWorldNode(id,pos);
                    require(sd.getNodes().contains(node),"CEE 节点已被修改");
                    actualWires.addAll(sd.getConnections(node));
                }
            }
            actualWires.removeIf(w->!expectedWires.contains(w)&&!ownedDevice(p,w.node1().sourcePos())&&!ownedDevice(p,w.node2().sourcePos()));
            require(actualWires.equals(expectedWires),"CEE 普通电线已被修改或连入外部线路");
            var sharedEdges=new HashSet<InWorldNodeConnection>();
            for(var w:p.sharedTerminalWires)sharedEdges.add(terminal(w));
            for(var edge:actualWires) {
                if(sharedEdges.contains(edge))continue;
                var data=sd.getConnectionData(edge);
                require(data!=null&&data.wireType()==CEEWireTypes.STANDARD.get()&&data.attachments().isEmpty(),"CEE 电线线型或附件已被修改");
            }
        }
    }
    private static boolean ownedDevice(RailPlan plan,BlockPos pos){
        return plan.electricalNodes.containsKey(pos)&&!plan.sharedDevices.contains(pos);
    }
    private static void checkPoleBoundaries(ServerLevel level,RailPlan p) {
        for(var pos:p.concretePoles)for(var neighbor:List.of(pos.above(),pos.below()))
            require(p.concretePoles.contains(neighbor)||!RailStructures.isPole(level.getBlockState(neighbor)),"CEE 混凝土杆与施工范围外的杆上下相接，请保留间隔："+neighbor.toShortString());
    }
    private static InWorldNodeConnection terminal(RailPlan.TerminalWire w) {return new InWorldNodeConnection(new InWorldNode(w.fromId(),w.from()),new InWorldNode(w.toId(),w.to()));}
    static void remove(ServerLevel level,RailPlan p,Map<BlockPos,BlockState> before) {
        disconnect(level,p);
        // Restore nodes first, then every native fake-track position; no item drops.
        for(var e:before.entrySet())RailSnapshot.restoreBlock(level,e.getKey(),e.getValue());
        if(before instanceof RailSnapshot saved)saved.restoreEntities(level);
    }
    static void disconnect(ServerLevel level,RailPlan p) {
        if(!p.electricalNodes.isEmpty()) {
            var sd=InfrastructureSavedData.load(level);
            for(var wire:p.terminalWires){var edge=terminal(wire);if(!p.sharedTerminalWires.contains(wire)&&sd.getConnectionData(edge)!=null)sd.removeConnectionNoDrops(edge);}
            for(var w:p.wires)if(!p.sharedWires.contains(w)&&sd.getAllCatenaryConnections().contains(new CatenaryConnection(w.from(),w.to())))sd.removeCatenary(w.from(),w.to());
            for(var pos:p.electricalNodes.keySet())if(!p.sharedDevices.contains(pos))sd.removeNodes(pos);
            sd.setDirty();
        }
        if(!p.pwNodes.isEmpty())RailPW.remove(level,p);
        if(!p.struts.isEmpty())RailStruts.remove(level,p);
        for(var n:p.nodes.values())if(!existingJunction(p,n.pos())&&level.getBlockEntity(n.pos()) instanceof TrackBlockEntity)TrackPropagator.onRailRemoved(level,n.pos(),level.getBlockState(n.pos()));
        for(var c:p.curves) {
            if(level.getBlockEntity(c.bePositions.getFirst()) instanceof TrackBlockEntity be)be.removeConnection(c.bePositions.getSecond());
            if(level.getBlockEntity(c.bePositions.getSecond()) instanceof TrackBlockEntity be)be.removeConnection(c.bePositions.getFirst());
        }
        for(var pos:p.nodes.keySet())if(!existingJunction(p,pos))level.setBlock(pos,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2|16);
        if(p.anchors().start()!=null&&p.anchors().start().junction()){
            var pos=p.anchors().start().pos();level.scheduleTick(pos,level.getBlockState(pos).getBlock(),1);
        }
    }

}
