package cn.axiomroads.loft.rail;

import dev.ryanhcode.sable.api.block.BlockSubLevelCollisionShape;
import dev.ryanhcode.sable.api.block.BlockWithSubLevelCollisionCallback;
import dev.ryanhcode.sable.api.physics.collider.SableCollisionContext;
import dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState;
import dev.ryanhcode.sable.physics.config.block_properties.PhysicsBlockPropertyHelper;
import dev.ryanhcode.sable.physics.impl.rapier.Rapier3D;
import dev.ryanhcode.sable.physics.impl.rapier.collider.*;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.util.LevelAccelerator;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.*;
import org.joml.Vector3d;
import java.util.*;

/** Rapier stores one cell-local collider per voxel. A single posed beam can contribute to several voxels. */
public final class RailRapierFrames {
    private final ServerLevel level;
    private final LevelAccelerator accelerator;
    private final RapierVoxelColliderBakery bakery;
    private final PhysicsColliderBlockGetter shapeView;
    private final Set<Long> resident=new HashSet<>();

    private record Geometry(BlockState material,List<AABB> boxes) {}
    private static final class Entry {
        final RapierVoxelColliderData data;
        int users;
        Entry(RapierVoxelColliderData data){this.data=data;}
    }
    private final Map<Long,Map<BlockPos,Geometry>> assigned=new HashMap<>();
    private final Map<Geometry,Entry> entries=new HashMap<>();
    private final Map<BlockState,Deque<RapierVoxelColliderData>> spare=new HashMap<>();

    public RailRapierFrames(ServerLevel level,LevelAccelerator accelerator,RapierVoxelColliderBakery bakery){
        this.level=level;
        this.accelerator=accelerator;
        this.bakery=bakery;
        this.shapeView=new PhysicsColliderBlockGetter(level);
    }
    public void upload(long section,int[] cells){
        unload(section);
        resident.add(section);
        for(var pos:RailPoseSpace.physicsSection(level,section)){
            int i=(pos.getX()&15)|((pos.getZ()&15)<<4)|((pos.getY()&15)<<8);
            cells[i]=change(pos,cells[i]);
        }
    }
    public void unload(long section){
        resident.remove(section);
        var old=assigned.remove(section);
        if(old!=null)old.values().forEach(this::release);
    }
    private void release(Geometry key){
        var entry=entries.get(key);
        if(--entry.users==0){
            entries.remove(key);
            spare.computeIfAbsent(key.material(),k->new ArrayDeque<>()).addLast(entry.data);
        }
    }
    private VoxelShape nativeShape(BlockState state){
        shapeView.setup(state);
        return state.getBlock() instanceof BlockSubLevelCollisionShape custom?custom.getSubLevelCollisionShape(shapeView,state):
            state.getCollisionShape(shapeView,BlockPos.ZERO,SableCollisionContext.get());
    }
    private Geometry geometry(BlockPos pos,int packed){
        boolean moved=RailPoseSpace.renderPose(level,pos)!=null;
        var base=level.getBlockState(pos);
        var material=base;
        var result=Shapes.empty();
        if(!moved&&(packed>>>16)!=0&&!VoxelNeighborhoodState.isLiquid(base)){
            result=Shapes.joinUnoptimized(nativeShape(base),Shapes.block(),BooleanOp.AND);
            if(!Shapes.joinIsNotEmpty(Shapes.block(),result,BooleanOp.ONLY_FIRST))return null;
        }
        boolean contributed=false;
        for(var host:RailPoseSpace.owners(level,pos)){
            var pose=RailPoseSpace.renderPose(level,host);
            if(pose==null||!level.hasChunkAt(host))continue;
            var state=level.getBlockState(host);
            var shape=pose.shape(nativeShape(state)).move(host.getX()-pos.getX(),host.getY()-pos.getY(),host.getZ()-pos.getZ());
            var clipped=Shapes.joinUnoptimized(shape,Shapes.block(),BooleanOp.AND);
            if(clipped.isEmpty())continue;
            if(result.isEmpty())material=state;
            result=Shapes.joinUnoptimized(result,clipped,BooleanOp.OR);
            contributed=true;
        }
        // A moved host loses its original collision even when its geometry is entirely in another cell.
        if(result.isEmpty())return moved?new Geometry(base,List.of()):null;
        if(!moved&&!contributed)return null;
        return new Geometry(material,result.optimize().toAabbs());
    }
    public int change(BlockPos pos,int packed){
        long section=SectionPos.asLong(pos);
        if(!resident.contains(section))return packed;
        var active=assigned.get(section);
        var old=active==null?null:active.get(pos);
        boolean affected=RailPoseSpace.hasPhysicsCell(level,pos);
        if(old==null&&!affected)return packed;
        var key=affected?geometry(pos,packed):null;
        if(key!=null&&key.boxes().isEmpty()){
            packed=0;
            key=null;
        }
        if(old!=null&&!old.equals(key)){
            release(old);
            active.remove(pos);
        }
        if(key==null)return packed;
        var entry=entries.computeIfAbsent(key,this::create);
        if(!key.equals(old)){
            assigned.computeIfAbsent(section,k->new HashMap<>()).put(pos.immutable(),key);
            entry.users++;
        }
        return ((entry.data.handle()+1)<<16)|VoxelNeighborhoodState.CORNER.byteRepresentation();
    }
    private Entry create(Geometry key){
        var state=key.material();
        var pool=spare.get(state);
        RapierVoxelColliderData data;
        if(pool!=null&&!pool.isEmpty()){
            data=pool.removeLast();
            data.clearBoxes();
        }else{
            data=Rapier3D.createVoxelColliderEntry(PhysicsBlockPropertyHelper.getFriction(state),
                PhysicsBlockPropertyHelper.getVolume(state),PhysicsBlockPropertyHelper.getRestitution(state),
                false,BlockWithSubLevelCollisionCallback.sable$getCallback(state));
        }
        for(var box:key.boxes())data.addBox(new Vector3d(box.minX,box.minY,box.minZ),new Vector3d(box.maxX,box.maxY,box.maxZ));
        return new Entry(data);
    }
    public void flush(long scene){
        for(var pos:RailPoseSpace.drainPhysicsChanges(level)){
            if(!resident.contains(SectionPos.asLong(pos)))continue;
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            if(chunk==null)continue;
            var state=chunk.getBlockState(pos);
            var nativeData=bakery.getPhysicsDataForBlock(state);
            int packed=VoxelNeighborhoodState.getState(accelerator,pos,chunk).byteRepresentation()|
                ((nativeData==null?0:nativeData.handle()+1)<<16);
            Rapier3D.changeBlock(scene,pos.getX(),pos.getY(),pos.getZ(),change(pos,packed));
            SubLevelPhysicsSystem.require(level).wakeUpObjectsAt(pos.getX(),pos.getY(),pos.getZ());
        }
    }
}
