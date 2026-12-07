package cn.axiomroads.loft.rail;

import de.mrjulsen.paw.block.*;
import de.mrjulsen.paw.block.abstractions.*;
import de.mrjulsen.paw.blockentity.CantileverBlockEntity;
import de.mrjulsen.paw.registry.ModWireRegistry;
import de.mrjulsen.wires.WiresApi;
import de.mrjulsen.wires.block.*;
import de.mrjulsen.wires.graph.*;
import de.mrjulsen.wires.graph.data.node.BlockConnectorNodeData;
import de.mrjulsen.wires.graph.data.provider.*;
import de.mrjulsen.wires.item.CustomData;
import net.createmod.catnip.math.VecHelper;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableInt;
import java.lang.reflect.*;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Optional P&W C6 adapter. This class is only reached for installed P&W blocks. */
final class RailPW {
    private record ShapeAngle(net.minecraft.world.phys.shapes.VoxelShape shape,double radians){}
    private static final com.google.common.cache.Cache<ShapeAngle,net.minecraft.world.phys.shapes.VoxelShape> ROTATED_SHAPES=
        com.google.common.cache.CacheBuilder.newBuilder().maximumSize(2048).build();
    static net.minecraft.world.phys.shapes.VoxelShape rotatedShape(net.minecraft.world.phys.shapes.VoxelShape shape,double radians){
        return ROTATED_SHAPES.asMap().computeIfAbsent(new ShapeAngle(shape,radians),key->
            de.mrjulsen.paw.util.VoxelShapeRotator.rotateY(shape,(float)Math.toDegrees(radians),new Vec3(.5,.5,.5)));
    }
    static boolean connector(BlockState s) {return s.getBlock() instanceof AbstractCantileverBlock||s.getBlock() instanceof InsulatorBlock||s.getBlock() instanceof UInsulatorBlock||s.getBlock() instanceof VInsulatorBlock;}
    static boolean cantilever(BlockState s) {return s.getBlock() instanceof AbstractCantileverBlock;}
    static boolean supported(BlockState s) {return connector(s)||!s.hasBlockEntity()&&!(s.getBlock() instanceof IWireConnector);}
    static boolean isMast(BlockState state){return state.getBlock() instanceof de.mrjulsen.paw.block.abstractions.IHorizontalExtensionConnectable&&!bracket(state)&&!connector(state);}
    static BlockState halfTurn(BlockState state){
        return state.getBlock() instanceof AbstractRotatableBlock?state.setValue(AbstractRotatableBlock.FACING,state.getValue(AbstractRotatableBlock.FACING).getOpposite()):state.rotate(Rotation.CLOCKWISE_180);
    }
    static BlockState rotate(BlockState s,double yaw) {
        if(!(s.getBlock() instanceof AbstractRotatableBlock block))return s.rotate(Rotation.values()[Math.floorMod((int)Math.round(-yaw/(Math.PI/2)),4)]);
        double target=block.getYRotation(s)+Math.toDegrees(yaw),best=Double.POSITIVE_INFINITY;BlockState result=s;
        for(var facing:Direction.Plane.HORIZONTAL)for(int index=0;index<4;index++) {
            var candidate=s.setValue(AbstractRotatableBlock.FACING,facing).setValue(AbstractRotatableBlock.ROTATION,index);
            double error=Math.abs(Math.IEEEremainder(block.getYRotation(candidate)-target,360));
            if(error<best){best=error;result=candidate;}
        }
        return result;
    }
    /** Match native placement: solid faces use zero fine rotation; beam terminals
     * inherit the beam's render phase as well as its direction. */
    static BlockState onSupport(BlockState state,BlockState support) {
        if(cantilever(state)) {
            int rotation=support.getBlock() instanceof AbstractRotatableBlock?support.getValue(AbstractRotatableBlock.ROTATION):1;
            var block=(AbstractRotatableBlock)state.getBlock();double target=block.getYRotation(state),best=Double.POSITIVE_INFINITY;BlockState result=state;
            for(var facing:Direction.Plane.HORIZONTAL) {
                var candidate=state.setValue(AbstractRotatableBlock.FACING,facing).setValue(AbstractRotatableBlock.ROTATION,rotation);
                double error=Math.abs(Math.IEEEremainder(block.getYRotation(candidate)-target,360));
                if(error<best){best=error;result=candidate;}
            }
            return result;
        }
        if(state.getBlock() instanceof AbstractPlaceableInsulatorBlock) {
            state=state.setValue(AbstractPlaceableInsulatorBlock.MULTIPART_SEGMENT,bracket(support)?support.getValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT):1);
            if(bracket(support))state=state.setValue(AbstractRotatableBlock.FACING,support.getValue(AbstractRotatableBlock.FACING)).setValue(AbstractRotatableBlock.ROTATION,support.getValue(AbstractRotatableBlock.ROTATION));
        }
        return state;
    }
    private static LevelReader plannedView(RailPlan plan,BlockPos pos,BlockState state) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class[]{LevelReader.class,BlockAndTintGetter.class},(proxy,method,args)->{
            if(method.getName().equals("getBlockState"))return pos.equals(args[0])?state:plan.blocks.getOrDefault((BlockPos)args[0],Blocks.AIR.defaultBlockState());
            if(method.getName().equals("getFluidState"))return (pos.equals(args[0])?state:plan.blocks.getOrDefault((BlockPos)args[0],Blocks.AIR.defaultBlockState())).getFluidState();
            if(method.getName().equals("getBlockEntity"))return null;
            if(method.getName().equals("getMinBuildHeight"))return -2048;
            if(method.getName().equals("getHeight"))return 4096;
            if(method.isDefault())return InvocationHandler.invokeDefault(proxy,method,args);
            throw new UnsupportedOperationException("P&W planned support view: "+method.getName());
        });
    }
    static boolean survives(RailPlan plan,BlockPos pos,BlockState state) {return state.canSurvive(plannedView(plan,pos,state),pos);}
    record Placement(BlockPos pos,BlockState state) {}
    static Placement placement(RailPlan plan,BlockPos pos,BlockState state,boolean repair) {
        var sourceSupport=pos.offset(supportOffset(state));
        for(var delta:repair?RailPlan.REPAIR_OFFSETS:List.of(BlockPos.ZERO)) {
            var supportPos=sourceSupport.offset(delta);var support=plan.blocks.get(supportPos);if(support==null||support.isAir())continue;
            var candidate=onSupport(state,support);var target=supportPos.subtract(supportOffset(candidate));var occupied=plan.blocks.get(target);
            if((occupied==null||occupied.isAir()||RailPlan.ordinary(occupied))&&survives(plan,target,candidate)) {
                if(!target.equals(pos))plan.repaired++;
                return new Placement(target,candidate);
            }
        }
        return new Placement(pos,state);
    }
    static CompoundTag config(RailTemplate template,RailRequest.Seed seed) {
        var tag=template.pawData().get(seed.pos());
        return cantilever(seed.state())?RailPWConfig.sanitize(tag==null?new CompoundTag():tag):new CompoundTag();
    }
    static CompoundTag alternating(CompoundTag original,int station) {
        var config=original.copy();
        for(var tag:config.getList("SubCantileverSettings",10)) {
            var arm=(CompoundTag)tag;int first=arm.getInt("RegistrationArmType")==2?2:1;
            arm.putInt("RegistrationArmType",station%2==0?first:3-first);
        }
        return config;
    }
    static CompoundTag fitWidth(BlockState state,CompoundTag config,BlockPos pos,Vec3 target,Vec3 lateral) {
        return fitWidth(state,config,pos,target,lateral,null);
    }
    static CompoundTag fitWidth(BlockState state,CompoundTag config,BlockPos pos,Vec3 target,Vec3 lateral,RailPose pose) {
        if(config.getList("SubCantileverSettings",10).size()!=1)return config;
        if(pose!=null){
            var origin=Vec3.atLowerCornerOf(pos);target=origin.add(pose.inverse(target.subtract(origin)));
            lateral=pose.inverseDirection(lateral);
        }
        CompoundTag best=config;double error=Double.POSITIVE_INFINITY;
        for(int i=24;i<=104;i++) {
            var candidate=config.copy();float width=i/16f;candidate.putFloat("Width",width);
            try {
                var contact=Vec3.atLowerCornerOf(pos).add(ports(state,candidate).getFirst().contact());var delta=contact.subtract(target);
                double score=Math.pow(delta.dot(lateral),2)+.002*delta.lengthSqr();
                if(score<error){error=score;best=candidate;}
            }catch(IllegalArgumentException ignored){}
        }
        return best;
    }
    static boolean bracket(BlockState state) {return state.getBlock() instanceof PowerLineBracketBlock;}
    static BlockPos bracketSupport(BlockState state) {
        if(state.getValue(PowerLineBracketBlock.CONNECTION_TYPE)==PowerLineBracketBlock.EConnectionType.ON_POST)return BlockPos.ZERO.below();
        var direction=state.getValue(AbstractRotatableBlock.FACING).getOpposite();
        var delta=BlockPos.ZERO.relative(direction);int rot=AbstractRotatableBlock.signedRotationIndex(state);
        int segment=state.getValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT);
        if(rot>=2||rot>0&&segment==1)delta=delta.relative(direction.getCounterClockWise());
        else if(rot<0&&segment==2)delta=delta.relative(direction.getClockWise());
        return delta;
    }
    /** Rebuild each beam from its supported root, using P&W's native segment progression. */
    static Map<BlockPos,BlockPos> brackets(RailPlan plan,RailTemplate template,double yaw,java.util.function.Function<RailRequest.Seed,BlockPos> position) {
        return RailPWBrackets.build(plan,template,s->yaw,position,s->true,plan.terrain==null||template==plan.terrain.config().bridge());
    }
    static Map<BlockPos,BlockPos> brackets(RailPlan plan,RailTemplate template,java.util.function.ToDoubleFunction<RailRequest.Seed> yaw,java.util.function.Function<RailRequest.Seed,BlockPos> position,java.util.function.Predicate<RailRequest.Seed> included,boolean bridgeSection) {
        return RailPWBrackets.build(plan,template,yaw,position,included,bridgeSection);
    }
    static CantileverBlockEntity design(BlockState state,CompoundTag config) {
        var be=(CantileverBlockEntity)((EntityBlock)state.getBlock()).newBlockEntity(BlockPos.ZERO,state);
        var c=AbstractCantileverBlock.calculate(config.getFloat("Width"),config.getFloat("Height"),config.getFloat("CatenaryHeight"));
        require(config.getFloat("Height")>=c.height().min()&&config.getFloat("Height")<=c.height().max()&&config.getFloat("CatenaryHeight")>=c.armHeight().min()&&config.getFloat("CatenaryHeight")<=c.armHeight().max(),"P&W 腕臂宽度、高度与接触线高度组合无效，请在原生界面重新设置");
        require(config.getList("SubCantileverSettings",10).size()<=AbstractCantileverBlock.additionalCantileversCheck(config.getFloat("Width"),config.getFloat("Height"),config.getFloat("CatenaryHeight")),"P&W 当前尺寸不支持这么多子腕臂");
        be.loadWithComponents(config,RegistryAccess.EMPTY);return be;
    }
    static List<RailPlan.PWPort> ports(BlockState state,CompoundTag config) {
        var block=(AbstractRotatableWireConnectorBlock<?>)state.getBlock();var result=new ArrayList<RailPlan.PWPort>();
        if(cantilever(state)) {
            var be=design(state,config);var data=be.getCantileverData();
            for(int i=0;i<data.length;i++) {
                var d=data[i];float z=.5f-d.width();if(data.length<=1)z-=d.settings().registrationArm().getOffset();
                var contact=new Vec3(d.z()-.5f,-(d.catenaryHeight()+be.getYOffset()),z);
                var tension=new Vec3(d.z()-.5f,.6875f+d.frontYOffset()-be.getYOffset(),.5f-d.width());
                result.add(new RailPlan.PWPort(transform(block,state,contact),transform(block,state,tension)));
            }
        } else {
            Vec3 point=state.getBlock() instanceof InsulatorBlock b?b.defaultWireAttachPoint(null,BlockPos.ZERO,state,new CustomData(new CompoundTag()),0):state.getBlock() instanceof UInsulatorBlock b?b.defaultWireAttachPoint(null,BlockPos.ZERO,state,new CustomData(new CompoundTag()),0):((VInsulatorBlock)state.getBlock()).defaultWireAttachPoint(null,BlockPos.ZERO,state,new CustomData(new CompoundTag()),0);
            result.add(new RailPlan.PWPort(transform(block,state,point),null));
        }
        return List.copyOf(result);
    }
    private static Vec3 transform(AbstractRotatableBlock block,BlockState state,Vec3 point) {
        var pivot=block.getRotationPivotPoint(state);var rotated=block.rotatedPivotPoint(state);var offset=block.getOffset(state);
        // Same native transform as AbstractRotatableWireConnectorBlock; checked against
        // the live provider before any edge is created, including all sub-cantilevers.
        return VecHelper.rotate(point.subtract(pivot.x,0,pivot.y),block.getYRotation(state),Direction.Axis.Y).add(rotated.x,0,rotated.y).add(offset.x,0,offset.y);
    }
    static BlockPos supportOffset(BlockState state) {
        if(cantilever(state)) {
            var facing=state.getValue(AbstractRotatableBlock.FACING);var pos=BlockPos.ZERO.relative(facing.getOpposite());
            if(((AbstractRotatableBlock)state.getBlock()).getRelativeYRotation(state)>30)pos=pos.relative(facing.getClockWise());
            return pos;
        }
        return state.getBlock() instanceof InsulatorBlock&&state.getValue(InsulatorBlock.HALF)==Half.TOP?BlockPos.ZERO.below():BlockPos.ZERO.above();
    }
    static void add(RailPlan p,BlockPos pos,BlockState state,CompoundTag config) {
        if(!p.putBlock(pos,state))return;
        var ports=ports(state,config);var pose=p.poses.get(pos);
        p.pwNodes.put(pos,new RailPlan.PWNode(config.copy(),pose==null?ports:pose.ports(ports),cantilever(state)));
    }
    static void finish(RailPlan p) {
        for(var entry:p.blocks.entrySet())if(bracket(entry.getValue())) {
            var supportPos=entry.getKey().offset(bracketSupport(entry.getValue()));var support=p.blocks.get(supportPos);
            boolean valid=support!=null&&(support.getBlock() instanceof IHorizontalExtensionConnectable
                ||bracket(support)&&support.getValue(AbstractRotatableBlock.FACING).getAxis()==entry.getValue().getValue(AbstractRotatableBlock.FACING).getAxis());
            if(!valid)p.issue(entry.getKey(),"P&W 横杆缺少支撑，所需支撑格为 "+supportPos.toShortString()+"；请完整复制横杆与 P&W 支柱");
        }
        for(var entry:p.pwNodes.entrySet()) {
            var pos=entry.getKey();var support=pos.offset(supportOffset(p.blocks.get(pos)));
            if(!survives(p,pos,p.blocks.get(pos)))p.issue(pos,"P&W 腕臂／绝缘子支撑或方向不匹配；支持完整方块及原生允许的杆件，请连同支撑一起复制");
            else if(entry.getValue().catenary()) {
                var config=entry.getValue().config().copy();var supportState=p.blocks.get(support);
                config.putFloat("PostConnectionOffset",de.mrjulsen.paw.registry.ModBlocks.getFirstCantileverConnectionTagForState(supportState));
                config.putInt("MastConnectionType",de.mrjulsen.paw.block.property.ECantileverMastConnection.getFirstForState(supportState).getIndex());
                entry.setValue(new RailPlan.PWNode(config,entry.getValue().ports(),true));
            }
        }
        require(p.pwNodes.size()<=8192&&p.pwWires.size()<=32768,"P&W 节点或电线规模超限，请分段建设");
    }
    private static Vec3 vector(org.joml.Vector3d p) {return new Vec3(p.x,p.y,p.z);}
    static WireGraph graph(ServerLevel level) {return WireGraphManager.get(level,WiresApi.PAW_CATENARY_WIRES);}
    static Object worldSignature(ServerLevel level,Set<BlockPos> positions) {
        List<Object> result=new ArrayList<>();
        for(var graph:WireGraphManager.getAll(level)) {
            Map<UUID,CompoundTag> nodes=new HashMap<>(),edges=new HashMap<>();
            for(var node:graph.getNodes())if(positions.contains(blockPosition(node)))nodes.put(node.getId(),node.toNbt());
            for(var edge:graph.getEdges())if(nodes.containsKey(edge.getNodeAId())||nodes.containsKey(edge.getNodeBId()))edges.put(edge.getId(),edge.toNbt());
            if(!nodes.isEmpty()||!edges.isEmpty())result.add(List.of(graph.getId(),nodes,edges));
        }
        return new HashSet<>(result);
    }
    static void captureWorld(ServerLevel level,RailSnapshot snapshot) {
        record Saved(WireGraph graph,Map<UUID,CompoundTag> nodes,Map<UUID,CompoundTag> edges,Set<UUID> removed) {}
        List<Saved> saved=new ArrayList<>();
        for(var graph:WireGraphManager.getAll(level)) {
            Map<UUID,CompoundTag> nodes=new LinkedHashMap<>(),edges=new LinkedHashMap<>();Set<UUID> removed=new HashSet<>();
            for(var node:graph.getNodes())if(snapshot.footprint.contains(blockPosition(node))){nodes.put(node.getId(),node.toNbt());removed.add(node.getId());}
            for(var edge:graph.getEdges())if(removed.contains(edge.getNodeAId())||removed.contains(edge.getNodeBId())) {
                edges.put(edge.getId(),edge.toNbt());
                for(var id:List.of(edge.getNodeAId(),edge.getNodeBId())){nodes.putIfAbsent(id,graph.getNode(id).toNbt());var pos=blockPosition(graph.getNode(id));if(pos!=null)snapshot.capture(level,pos);}
            }
            if(!nodes.isEmpty())saved.add(new Saved(graph,nodes,edges,removed));
        }
        snapshot.detachPW=()->{for(var s:saved){for(var id:s.edges.keySet())s.graph.removeEdge(id,null,null);for(var id:s.removed)s.graph.removeNode(id,null,null);}};
        snapshot.restorePW=()->{for(var s:saved){
            var data=new CompoundTag();var nodes=new ListTag();var edges=new ListTag();
            for(var e:s.nodes.entrySet())if(!s.graph.hasNode(e.getKey()))nodes.add(e.getValue().copy());
            for(var e:s.edges.values())edges.add(e.copy());
            data.put("Nodes",nodes);data.put("Edges",edges);s.graph.load(level,data);
            for(var id:s.edges.keySet())s.graph.sendEdgeToClient(s.graph.getEdge(id),true);
        }};
    }
    static void checkEmpty(ServerLevel level,Collection<BlockPos> positions) {
        var footprint=new HashSet<>(positions);
        for(var g:WireGraphManager.getAll(level)) {
            for(var node:g.getNodes()){var pos=blockPosition(node);require(pos==null||!footprint.contains(pos),"目标位置已有 P&W 线网节点："+pos);}

        }
    }
    static void preflight(ServerLevel level,RailPlan p) {
        LevelReader view=(LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class[]{LevelReader.class,BlockAndTintGetter.class},(proxy,method,args)->{
            if(method.getName().equals("getBlockState"))return p.blocks.getOrDefault((BlockPos)args[0],level.getBlockState((BlockPos)args[0]));
            if(method.getName().equals("getFluidState"))return p.blocks.containsKey((BlockPos)args[0])?p.blocks.get((BlockPos)args[0]).getFluidState():level.getFluidState((BlockPos)args[0]);
            try{return method.invoke(level,args);}catch(InvocationTargetException e){throw e.getCause();}
        });
        for(var entry:p.blocks.entrySet())if(bracket(entry.getValue()))require(entry.getValue().canSurvive(view,entry.getKey()),"P&W 横杆缺少连续支撑："+entry.getKey().toShortString());
        for(var pos:p.pwNodes.keySet())require(p.blocks.get(pos).canSurvive(view,pos),"P&W 支撑或旋转角不匹配："+pos.toShortString()+"，请连同支撑杆复制并调整模板");
        for(var w:p.pwWires)require(p.pwPosition(w.from(),w.port(),false).distanceTo(p.pwPosition(w.to(),w.toPort(),false))<=type(p,w).getMaxLength(),"P&W 电线跨度超过服务器设置，请减小杆距");
    }
    private static de.mrjulsen.wires.IWireType type(RailPlan p,RailPlan.PWWire w) {return p.pwNode(w.from()).catenary()?ModWireRegistry.CATENARY_WIRE:ModWireRegistry.ENERGY_WIRE;}
    private static CustomData custom(int port) {return custom(port,port);}
    private static CustomData custom(int port,int toPort) {
        var custom=new CustomData(new CompoundTag());var data=new CompoundTag();data.putInt("CantileverIndex",port);
        custom.setCustomDataForPoint(0,data.copy());data.putInt("CantileverIndex",toPort);custom.setCustomDataForPoint(1,data.copy());return custom;
    }
    static void verifyExternal(ServerLevel level,RailSeam.Port port,UUID id){
        require(Objects.equals(port.pose(),RailPoseStore.get(level,port.pos())),"旧 P&W 端口姿态已变化");
        var be=level.getBlockEntity(port.pos());
        require(be instanceof WireConnectorBlockEntity connector&&connector.getNodeId()!=null&&connector.getNodeId().id().equals(id)&&graph(level).getNode(id)!=null,"旧 P&W 节点已变化");
        if(cantilever(port.state()))require(RailPWConfig.sanitize(be.saveWithoutMetadata(level.registryAccess())).equals(port.config()),"旧腕臂参数已变化");
    }
    static void apply(ServerLevel level,RailPlan p) {
        var graph=graph(level);p.pwNodeIds.clear();p.pwEdgeSnapshots.clear();
        for(var entry:p.pwNodes.entrySet()) {
            var pos=entry.getKey();var expected=entry.getValue();var state=level.getBlockState(pos);
            require(state.canSurvive(level,pos),"P&W 腕臂或绝缘子无法悬空放置："+pos.toShortString());
            require(level.getBlockEntity(pos) instanceof WireConnectorBlockEntity,"P&W 方块实体未创建");
            var be=(WireConnectorBlockEntity)level.getBlockEntity(pos);
            if(expected.catenary()) {be.loadWithComponents(expected.config(),level.registryAccess());be.setChanged();be.notifyUpdate();}
            for(int i=0;i<expected.ports().size();i++) {
                var provider=((IWireConnector)state.getBlock()).getConnectorData(level,pos,custom(i),0);
                require(provider instanceof BasicConnectorDataProvider,"P&W 接线接口不匹配");
                var data=(BasicConnectorDataProvider)provider;var port=expected.ports().get(i);
                require(vector(data.getAttachOffset()).distanceTo(port.contact())<1e-5,"P&W 接触点与预览不一致");
                if(expected.catenary())require(data instanceof CantileverConnectorDataProvider c&&vector(c.getTensionWireAttachOffset()).distanceTo(port.tension())<1e-5,"P&W 承力索接点与预览不一致");
            }
            var node=new BlockConnectorNodeData(pos).getOrCreateNode(graph);p.pwNodeIds.put(pos,node.getId());
        }
        for(var w:p.pwWires) {
            var result=graph.createEdge(type(p,w),custom(w.port(),w.toPort()),new BlockConnectorNodeData(w.from()),new BlockConnectorNodeData(w.to()),new MutableInt(0),true);
            require(result.success()&&result.edge().isPresent(),"P&W 创建原生连线失败");
            var edge=result.edge().orElseThrow();p.pwEdgeSnapshots.put(edge.getId(),edge.toNbt());
            require(graph.getCollisionById(edge.getId()).isPresent()&&!graph.getCollisionById(edge.getId()).orElseThrow().blocksIn().isEmpty(),"P&W 原生连线没有生成受流／碰撞数据");
        }
        graph.setDirty();
    }
    private static BlockPos blockPosition(WireNode node) {
        if(node.getData() instanceof BlockConnectorNodeData d)return d.getPos();
        if(node.getData() instanceof de.mrjulsen.wires.graph.data.node.INodeDataBlock d)return d.getBlockPos();
        return null;
    }
    static void check(ServerLevel level,RailPlan p) {
        var graph=graph(level);Set<UUID> actualEdges=new HashSet<>();
        for(var entry:p.pwNodes.entrySet()) {
            var pos=entry.getKey();var be=level.getBlockEntity(pos);
            require(be instanceof WireConnectorBlockEntity&&((WireConnectorBlockEntity)be).getNodeId()!=null,"P&W 节点已变化");
            require(((WireConnectorBlockEntity)be).getNodeId().id().equals(p.pwNodeIds.get(pos)),"P&W 节点标识已变化");
            var node=graph.getNode(p.pwNodeIds.get(pos));require(node!=null,"P&W 线网节点已删除");
            if(entry.getValue().catenary())require(RailPWConfig.sanitize(be.saveWithoutMetadata(level.registryAccess())).equals(entry.getValue().config()),"P&W 腕臂参数已修改");
            require(level.getBlockState(pos).canSurvive(level,pos),"P&W 支撑已修改");
        }
        var owned=new HashSet<>(p.pwNodeIds.values());
        for(var g:WireGraphManager.getAll(level))for(var node:g.getNodes()) {
            var pos=blockPosition(node);
            require(pos==null||!p.blocks.containsKey(pos)||owned.contains(node.getId()),"P&W 杆件已接入外部线网");
            if(node.getData() instanceof de.mrjulsen.wires.graph.data.node.INodeDataWire wire)require(!p.pwEdgeSnapshots.containsKey(wire.getWireId().id()),"P&W 电线上已增加外部连接节点");
        }
        for(var e:graph.getEdges())if(owned.contains(e.getNodeAId())||owned.contains(e.getNodeBId()))actualEdges.add(e.getId());
        require(actualEdges.equals(p.pwEdgeSnapshots.keySet()),"P&W 线路已修改或接入外部电线");
        for(var e:p.pwEdgeSnapshots.entrySet())require(graph.getEdge(e.getKey()).toNbt().equals(e.getValue()),"P&W 电线类型、接点或附件已修改");
    }
    static void remove(ServerLevel level,RailPlan p) {
        var graph=graph(level);
        for(var id:p.pwEdgeSnapshots.keySet())graph.removeEdge(id,null,null);
        for(var id:p.pwNodeIds.values())graph.removeNode(id,null,null);
        // Partial native edge creation can fail after allocating nodes. These positions
        // were empty in preflight; remove only this transaction's remaining nodes.
        for(var node:List.copyOf(graph.getNodes()))if(node.getData() instanceof BlockConnectorNodeData d&&p.pwNodes.containsKey(d.getPos())) {
            for(var edge:List.copyOf(graph.getEdges()))if(edge.getNodeAId().equals(node.getId())||edge.getNodeBId().equals(node.getId()))graph.removeEdge(edge.getId(),null,null);
            graph.removeNode(node.getId(),null,null);
        }
        graph.setDirty();
    }
}
