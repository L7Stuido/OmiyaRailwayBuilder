package cn.axiomroads.loft.rail;

import com.george_vi.electroenergetics.foundation.nodes.*;
import com.george_vi.electroenergetics.simulation.infrastructure.*;
import com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryConnection;
import com.simibubi.create.content.trains.track.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** World data belongs to history, never to the client-supplied template. */
final class RailSnapshot extends LinkedHashMap<BlockPos,BlockState> {
    final Map<BlockPos,RailPose> poses=new HashMap<>();
    final Map<BlockPos,CompoundTag> tracks=new HashMap<>();
    private Object observedCEE,observedPW;
    final Map<BlockPos,CompoundTag> entities=new LinkedHashMap<>();
    final Map<InWorldNode,Vec3> ceeNodes=new LinkedHashMap<>();
    final Map<InWorldNodeConnection,WireData> ceeWires=new LinkedHashMap<>();
    final Set<CatenaryConnection> ceeCatenary=new LinkedHashSet<>();
    final Set<BlockPos> footprint;
    Runnable detachPW=()->{},restorePW=()->{},detachStruts=()->{};
    RailSnapshot(ServerLevel level,Collection<BlockPos> positions,boolean networks) {
        footprint=new LinkedHashSet<>(positions);
        for(var pos:positions)capture(level,pos);
        if(!networks){observe(level);return;}
        var sd=InfrastructureSavedData.load(level);
        for(var pos:positions) {
            for(var node:sd.getNodesAt(pos)) {
                ceeNodes.put(node.node,sd.getLocalNodePosition(node.node));
                for(var edge:sd.getConnections(node.node)){ceeWires.put(edge,sd.getConnectionData(edge));capture(level,edge.node1().sourcePos());capture(level,edge.node2().sourcePos());}
            }
            if(level.getBlockEntity(pos) instanceof TrackBlockEntity track)for(var curve:track.getConnections().values()) {
                capture(level,curve.bePositions.getSecond());
                curve.rasterise().forEach((xz,y)->capture(level,new BlockPos(xz.getFirst(),(int)Math.floor(y),xz.getSecond()).offset(curve.bePositions.getFirst()).above()));
            }
        }
        for(var edge:sd.getAllCatenaryConnections())if(footprint.contains(edge.pos1())||footprint.contains(edge.pos2())){ceeCatenary.add(edge);capture(level,edge.pos1());capture(level,edge.pos2());}
        if(net.neoforged.fml.ModList.get().isLoaded("pantographsandwires"))RailPW.captureWorld(level,this);
        if(net.neoforged.fml.ModList.get().isLoaded("struts"))RailStruts.captureWorld(level,this);
        observe(level);
    }
    void capture(ServerLevel level,BlockPos pos) {
        if(containsKey(pos))return;
        require(size()<RailPlan.BLOCK_LIMIT+131072,"撤销快照范围过大，请分段施工");
        put(pos.immutable(),level.getBlockState(pos));
        var pose=RailPoseStore.get(level,pos);if(pose!=null)poses.put(pos.immutable(),pose);
        var be=level.getBlockEntity(pos);if(be instanceof TrackBlockEntity track)tracks.put(pos,trackSignature(track));if(be!=null)entities.put(pos.immutable(),be.saveWithFullMetadata(level.registryAccess()));
    }
    void detach(ServerLevel level) {
        var sd=InfrastructureSavedData.load(level);
        for(var edge:ceeWires.keySet())sd.removeConnectionNoDrops(edge);
        for(var edge:ceeCatenary)sd.removeCatenary(edge.pos1(),edge.pos2());
        for(var node:ceeNodes.keySet())if(sd.getNodes().contains(node))sd.removeNode(node);
        detachPW.run();detachStruts.run();
        for(var pos:footprint)if(level.getBlockEntity(pos) instanceof TrackBlockEntity track) {
            TrackPropagator.onRailRemoved(level,pos,level.getBlockState(pos));
            for(var other:List.copyOf(track.getConnections().keySet())) {
                track.removeConnection(other);
                if(level.getBlockEntity(other) instanceof TrackBlockEntity peer)peer.removeConnection(pos);
            }
        }
    }
    static void replace(ServerLevel level,BlockPos pos,BlockState state) {
        // Remove the old entity before onRemove, preventing container contents from dropping.
        if(level.getBlockEntity(pos) instanceof TrackBlockEntity){level.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);}
        else if(level.getBlockEntity(pos)!=null){level.removeBlockEntity(pos);level.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);}
        level.setBlock(pos,state,2|16);
    }
    static void restoreBlock(ServerLevel level,BlockPos pos,BlockState state) {
        // An external endpoint may still have connections outside this edit. Retain its entity
        // until the saved connection data is restored; onRemove would sever those other edges.
        if(level.getBlockState(pos).getBlock()==state.getBlock())level.setBlock(pos,state,2|16);
        else replace(level,pos,state);
    }
    void restoreBlockAndTrack(ServerLevel level,BlockPos pos,BlockState state) {
        if(RailTemplate.isStrut(state.getBlock()))return;
        restoreBlock(level,pos,state);
        // Undo also spans ticks. Hydrate restored rails before RailX's deferred onLoad;
        // the final restoreEntities pass restores connections after all endpoints exist.
        var tag=entities.get(pos);
        if(tag!=null&&level.getBlockEntity(pos) instanceof TrackBlockEntity track) {
            track.loadWithComponents(tag,level.registryAccess());track.setChanged();
            level.sendBlockUpdated(pos,state,state,3);
        }
    }
    void restoreEntities(ServerLevel level) {
        for(var pos:keySet())if(poses.containsKey(pos)||RailPoseStore.get(level,pos)!=null)RailPoseStore.set(level,pos,poses.get(pos));
        // Restore all strut endpoints and their saved reciprocal data in one tick.
        for(var entry:entrySet())if(RailTemplate.isStrut(entry.getValue().getBlock()))restoreBlock(level,entry.getKey(),entry.getValue());
        for(var entry:entities.entrySet()) {
            var be=level.getBlockEntity(entry.getKey());
            if(be==null) {var restored=net.minecraft.world.level.block.entity.BlockEntity.loadStatic(entry.getKey(),level.getBlockState(entry.getKey()),entry.getValue(),level.registryAccess());if(restored!=null)level.setBlockEntity(restored);be=restored;}
            if(be!=null){be.loadWithComponents(entry.getValue(),level.registryAccess());be.setChanged();be.onLoad();level.sendBlockUpdated(entry.getKey(),be.getBlockState(),be.getBlockState(),3);}
            if(be instanceof TrackBlockEntity)level.scheduleTick(entry.getKey(),level.getBlockState(entry.getKey()).getBlock(),1);
        }
        var sd=InfrastructureSavedData.load(level);
        for(var entry:ceeNodes.entrySet())if(!sd.getNodes().contains(entry.getKey()))sd.createNode(entry.getKey(),Vec3.atLowerCornerOf(entry.getKey().sourcePos()).add(entry.getValue()),entry.getValue());
        for(var entry:ceeWires.entrySet())sd.connect(entry.getKey().node1(),entry.getKey().node2(),entry.getValue());
        for(var edge:ceeCatenary)sd.connectCatenary(edge.pos1(),edge.pos2());
        restorePW.run();
    }
    private static CompoundTag trackSignature(TrackBlockEntity track) {
        var tag=new CompoundTag();var connections=new CompoundTag();
        for(var e:track.getConnections().entrySet())connections.put(Long.toString(e.getKey().asLong()),e.getValue().write(track.getBlockPos()));tag.put("Curves",connections);
        if(track instanceof com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity flexi)tag.put("Shape",flexi.getState().write());
        if(track instanceof com.omiyaplus.railx.height.FlexiTrackHeightAccess a){tag.putDouble("X",a.railxOmiyaPlus$getOffsetX());tag.putDouble("Y",a.railxOmiyaPlus$getHeight());tag.putDouble("Z",a.railxOmiyaPlus$getOffsetZ());}
        return tag;
    }
    private Object ceeSignature(ServerLevel level) {
        var sd=InfrastructureSavedData.load(level);var nodes=new HashSet<InWorldNode>();var wires=new HashMap<InWorldNodeConnection,Object>();var catenary=new HashSet<CatenaryConnection>();
        for(var pos:keySet())for(var d:sd.getNodesAt(pos)){nodes.add(d.node);for(var edge:sd.getConnections(d.node)){var data=sd.getConnectionData(edge);if(data!=null)wires.put(edge,List.of(data.wireType(),List.copyOf(data.attachments())));}}
        for(var edge:sd.getAllCatenaryConnections())if(containsKey(edge.pos1())||containsKey(edge.pos2()))catenary.add(edge);
        return List.of(nodes,wires,catenary);
    }
    private void observe(ServerLevel level) {
        observedCEE=ceeSignature(level);
        if(net.neoforged.fml.ModList.get().isLoaded("pantographsandwires"))observedPW=RailPW.worldSignature(level,keySet());
    }
    void checkEntities(ServerLevel level) {
        require(Objects.equals(observedCEE,ceeSignature(level)),"CEE 既有节点或外部连接已变化，停止撤销／重做");
        if(observedPW!=null)require(observedPW.equals(RailPW.worldSignature(level,keySet())),"P&W 既有节点或外部连接已变化，停止撤销／重做");
        for(var pos:keySet()) {
            require(Objects.equals(poses.get(pos),RailPoseStore.get(level,pos)),"P&W 构件姿态已变化："+pos.toShortString());
            var be=level.getBlockEntity(pos);var tag=be==null?null:be.saveWithFullMetadata(level.registryAccess());
            if(be instanceof TrackBlockEntity track)require(Objects.equals(tracks.get(pos),trackSignature(track)),"既有轨道方向或外部连接已变化："+pos.toShortString());
            if(be instanceof TrackBlockEntity||RailPWConfig.isPW(level.getBlockState(pos))||level.getBlockState(pos).getBlock() instanceof com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock<?>)continue;
            require(Objects.equals(tag,entities.get(pos)),"施工区域方块实体内容已变化，停止撤销／重做："+pos.toShortString());
        }
    }
}
