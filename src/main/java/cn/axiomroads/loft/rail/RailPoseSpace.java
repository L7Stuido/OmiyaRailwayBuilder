package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.*;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import java.util.*;

/** Broad phase for posed shapes extending outside their host cell, including across chunk boundaries. */
public final class RailPoseSpace {
    private static final boolean SABLE=net.neoforged.fml.ModList.get().isLoaded("sable");
    public interface OutlineQuery {boolean loft$isOutline();}
    private static final Map<Level,Index> LEVELS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final class Index {
        final Map<Long,Integer> sections=new HashMap<>();
        final Map<BlockPos,RailPose> poses=new HashMap<>();
        final Map<BlockPos,Set<BlockPos>> cells=new HashMap<>();
        final Map<BlockPos,Set<BlockPos>> byHost=new HashMap<>();
        final Map<Long,Set<BlockPos>> arms=new HashMap<>();
        final Map<BlockPos,Long> armSections=new HashMap<>();
        final Map<Long,Set<BlockPos>> physicsSections=new HashMap<>();
        final Set<BlockPos> dirtyPhysics=new HashSet<>();
        synchronized void replace(BlockPos host,RailPose pose,Set<BlockPos> touched,boolean arm,boolean physics){
            var oldSection=armSections.remove(host);
            if(oldSection!=null){
                var hosts=arms.get(oldSection);hosts.remove(host);
                if(hosts.isEmpty())arms.remove(oldSection);
            }
            if(arm){
                long section=SectionPos.asLong(BlockPos.containing(host.getCenter().add(pose.dx(),pose.dy(),pose.dz())));
                arms.computeIfAbsent(section,k->new HashSet<>()).add(host);
                armSections.put(host,section);
            }
            if(pose==null)poses.remove(host);else poses.put(host,pose);
            var prior=byHost.remove(host);
            if(prior!=null)for(var p:prior){
                var owners=cells.get(p);owners.remove(host);
                if(owners.isEmpty()){cells.remove(p);sections.computeIfPresent(SectionPos.asLong(p),(key,count)->count==1?null:count-1);}
            }
            if(!touched.isEmpty())byHost.put(host,touched);
            for(var p:touched)cells.computeIfAbsent(p,key->{sections.merge(SectionPos.asLong(key),1,Integer::sum);return new HashSet<>();}).add(host);
            if(physics){
                var changed=new HashSet<>(touched);
                changed.add(host);
                if(prior!=null)changed.addAll(prior);
                dirtyPhysics.addAll(changed);
                for(var p:changed){
                    long section=SectionPos.asLong(p);
                    if(cells.containsKey(p)||poses.containsKey(p))physicsSections.computeIfAbsent(section,k->new HashSet<>()).add(p);
                    else if(physicsSections.containsKey(section)){
                        var positions=physicsSections.get(section);
                        positions.remove(p);
                        if(positions.isEmpty())physicsSections.remove(section);
                    }
                }
            }
        }
        synchronized RailPose pose(BlockPos host){return poses.get(host);}
        synchronized boolean section(int x,int y,int z){return sections.containsKey(SectionPos.asLong(x,y,z));}
        synchronized boolean empty(){return byHost.isEmpty();}
        synchronized List<BlockPos> at(BlockPos pos){var hits=cells.get(pos);return hits==null?List.of():List.copyOf(hits);}
        synchronized Set<BlockPos> nearbyArms(Vec3 from,Vec3 to){
            if(arms.isEmpty())return Set.of();
            Set<BlockPos> result=new HashSet<>();
            // For long tool rays a sparse index costs less to search than millions of empty sections.
            double sectionsAlongRay=(Math.abs(to.x-from.x)+Math.abs(to.y-from.y)+Math.abs(to.z-from.z))/16;
            if(sectionsAlongRay>Math.max(32,arms.size())){
                for(var entry:arms.entrySet()){
                    var section=SectionPos.of(entry.getKey());
                    var bounds=new AABB(section.minBlockX()-16,section.minBlockY()-16,section.minBlockZ()-16,
                        section.minBlockX()+32,section.minBlockY()+32,section.minBlockZ()+32);
                    if(bounds.contains(from)||bounds.clip(from,to).isPresent())result.addAll(entry.getValue());
                }
                return result;
            }
            // A full-length native arm spans less than one 16-block section in every axis.
            BlockGetter.traverseBlocks(from.scale(1./16),to.scale(1./16),this,(idx,section)->{
                for(var p:BlockPos.betweenClosed(section.offset(-1,-1,-1),section.offset(1,1,1))){
                    var hosts=arms.get(SectionPos.asLong(p.getX(),p.getY(),p.getZ()));
                    if(hosts!=null)result.addAll(hosts);
                }
                return null;
            },idx->null);
            return result;
        }
    }
    static RailPose renderPose(Level level,BlockPos pos){var index=LEVELS.get(level);return index==null?null:index.pose(pos);}
    static Set<BlockPos> cells(BlockPos host,VoxelShape local){
        Set<BlockPos> result=new HashSet<>();
        for(var b:local.toAabbs()){
            for(int x=(int)Math.floor(b.minX+1e-9);x<Math.ceil(b.maxX-1e-9);x++)
                for(int y=(int)Math.floor(b.minY+1e-9);y<Math.ceil(b.maxY-1e-9);y++)
                    for(int z=(int)Math.floor(b.minZ+1e-9);z<Math.ceil(b.maxZ-1e-9);z++)result.add(host.offset(x,y,z));
        }
        return result;
    }
    static void update(LevelChunk chunk,BlockPos host,RailPose pose){
        var level=chunk.getLevel();
        var index=pose==null?LEVELS.get(level):LEVELS.computeIfAbsent(level,key->new Index());
        if(index==null)return;
        var state=chunk.getBlockState(host);
        if(!(state.getBlock() instanceof RailPoseStore.Rotatable))pose=null;
        var shape=pose==null?Shapes.empty():pose.shape(state.getShape(EmptyBlockGetter.INSTANCE,host));
        index.replace(host,pose,cells(host,shape),pose!=null&&RailPWConfig.isCantilever(state),SABLE&&!level.isClientSide());
    }
    static Set<BlockPos> physicsSection(Level level,long section){
        var index=LEVELS.get(level);
        if(index==null)return Set.of();
        synchronized(index){return Set.copyOf(index.physicsSections.getOrDefault(section,Set.of()));}
    }
    static boolean hasPhysicsCell(Level level,BlockPos pos){
        var index=LEVELS.get(level);
        if(index==null)return false;
        synchronized(index){return index.cells.containsKey(pos)||index.poses.containsKey(pos);}
    }
    static Set<BlockPos> drainPhysicsChanges(Level level){
        var index=LEVELS.get(level);
        if(index==null)return Set.of();
        synchronized(index){
            if(index.dirtyPhysics.isEmpty())return Set.of();
            var changes=Set.copyOf(index.dirtyPhysics);
            index.dirtyPhysics.clear();return changes;
        }
    }
    public static Set<BlockPos> nearbyArms(Level level,Vec3 from,Vec3 to){
        var index=LEVELS.get(level);return index==null?Set.of():index.nearbyArms(from,to);
    }
    static List<BlockPos> owners(Level level,BlockPos cell){
        var index=LEVELS.get(level);return index==null?List.of():index.at(cell);
    }
    public static Iterable<VoxelShape> collisions(Level level,Entity entity,AABB bounds,Iterable<VoxelShape> nativeHits){
        var index=LEVELS.get(level);if(index==null||index.empty())return nativeHits;
        int x=SectionPos.blockToSectionCoord(bounds.minX),y=SectionPos.blockToSectionCoord(bounds.minY),z=SectionPos.blockToSectionCoord(bounds.minZ);
        if(x==SectionPos.blockToSectionCoord(bounds.maxX)&&y==SectionPos.blockToSectionCoord(bounds.maxY)&&z==SectionPos.blockToSectionCoord(bounds.maxZ)&&!index.section(x,y,z))return nativeHits;
        var hosts=new HashSet<BlockPos>();
        for(var p:BlockPos.betweenClosed(BlockPos.containing(bounds.minX,bounds.minY,bounds.minZ),BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ)))
            for(var host:index.at(p))if(!host.equals(p))hosts.add(host);
        if(hosts.isEmpty())return nativeHits;
        var extra=new ArrayList<VoxelShape>();var query=Shapes.create(bounds);
        var ctx=entity==null?CollisionContext.empty():CollisionContext.of(entity);
        for(var host:hosts){
            if(!level.hasChunkAt(host))continue;
            var shape=level.getBlockState(host).getCollisionShape(level,host,ctx).move(host.getX(),host.getY(),host.getZ());
            if(Shapes.joinIsNotEmpty(query,shape,BooleanOp.AND))extra.add(shape);
        }
        return extra.isEmpty()?nativeHits:com.google.common.collect.Iterables.concat(nativeHits,extra);
    }
    public static BlockHitResult clip(Level level,ClipContext context,BlockHitResult nativeHit){
        var index=LEVELS.get(level);if(index==null||index.empty())return nativeHit;
        var visible=RailPickRay.visible(level,context,nativeHit);
        var from=visible.from();var to=visible.to();
        if(from.equals(to))return nativeHit;
        if(((OutlineQuery)context).loft$isOutline()){
            for(var host:index.nearbyArms(from,to)){
                var hit=RailPWPicking.armHit(level,host,from,to);
                if(hit!=null){
                    nativeHit=hit;
                    to=hit.getLocation();
                }
            }
        }
        var intersects=BlockGetter.traverseBlocks(from.scale(1.0/16),to.scale(1.0/16),index,
            (idx,section)->idx.section(section.getX(),section.getY(),section.getZ())?Boolean.TRUE:null,idx->Boolean.FALSE);
        if(!intersects)return nativeHit;
        final Vec3 end=to;
        var seen=new HashSet<BlockPos>();
        BlockHitResult[] best={nativeHit};
        double[] distanceSq={from.distanceToSqr(end)};
        BlockGetter.traverseBlocks(from,to,context,(ctx,cell)->{
            for(var host:index.at(cell)){
                if(!seen.add(host)||!level.hasChunkAt(host))continue;
                var shape=ctx.getBlockShape(level.getBlockState(host),level,host);
                var hit=shape.clip(from,end,host);
                if(hit!=null){
                    double distance=from.distanceToSqr(hit.getLocation());
                    if(distance<distanceSq[0]){best[0]=hit;distanceSq[0]=distance;}
                }
            }
            return null;
        },ctx->null);
        return best[0];
    }
}
