package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.rail.RailTrackView.Track;
import com.simibubi.create.content.trains.track.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import java.util.*;

record RailTrackScan(int x,int z,int radius) {
    static final int MIN=128,MAX=1024,DEFAULT=512,STEP=16;
    static int snapRadius(int value){return Math.round(Math.clamp(value,MIN,MAX)/(float)STEP)*STEP;}
    boolean contains(BlockPos pos){
        double dx=(double)pos.getX()-x,dz=(double)pos.getZ()-z;
        return dx*dx+dz*dz<=radius*radius;
    }
    private int distanceSquared(ChunkPos chunk){
        int dx=x-Math.clamp(x,chunk.getMinBlockX(),chunk.getMaxBlockX());
        int dz=z-Math.clamp(z,chunk.getMinBlockZ(),chunk.getMaxBlockZ());
        return dx*dx+dz*dz;
    }
    List<ChunkPos> chunks(){
        var result=new ArrayList<ChunkPos>();
        for(int cx=(x-radius)>>4;cx<=(x+radius)>>4;cx++)
            for(int cz=(z-radius)>>4;cz<=(z+radius)>>4;cz++){
                var chunk=new ChunkPos(cx,cz);
                if(distanceSquared(chunk)<=radius*radius)result.add(chunk);
            }
        result.sort(Comparator.comparingInt(this::distanceSquared));
        return result;
    }

    static List<Track> live(LevelChunk chunk){
        var tracks=new ArrayList<Track>();
        chunk.findBlocks(s->s.getBlock() instanceof ITrackBlock,(pos,state)->{
            var entity=chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
            var links=entity instanceof TrackBlockEntity track?Map.copyOf(track.getConnections()):Map.<BlockPos,BezierConnection>of();
            tracks.add(new Track(pos.immutable(),state,links));
        });
        return tracks;
    }

    // Only decode sections whose palette contains rails. Never instantiate a chunk or a saved block entity.
    static List<Track> saved(ChunkPos chunk,CompoundTag tag){
        if(!"minecraft:full".equals(tag.getString("Status"))||tag.getInt("xPos")!=chunk.x||tag.getInt("zPos")!=chunk.z)return List.of();
        var tracks=new HashMap<BlockPos,Track>();
        for(var section:tag.getList("sections",Tag.TAG_COMPOUND)){
            var part=(CompoundTag)section;
            var blocks=part.getCompound("block_states");
            var palette=blocks.getList("palette",Tag.TAG_COMPOUND);
            if(palette.isEmpty()||palette.size()>4096)continue;
            var states=new HashMap<Integer,BlockState>();
            for(int i=0;i<palette.size();i++){
                var entry=palette.getCompound(i);
                var id=net.minecraft.resources.ResourceLocation.tryParse(entry.getString("Name"));
                if(id!=null&&BuiltInRegistries.BLOCK.get(id) instanceof ITrackBlock)
                    states.put(i,NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),entry));
            }
            if(states.isEmpty())continue;
            int y=part.getByte("Y")<<4;
            var data=palette.size()==1?null:new SimpleBitStorage(Math.max(4,Mth.ceillog2(palette.size())),4096,blocks.getLongArray("data"));
            for(int i=0;i<4096;i++){
                var state=states.get(data==null?0:data.get(i));
                if(state==null)continue;
                var pos=chunk.getBlockAt(i&15,y+(i>>8),(i>>4)&15);
                tracks.put(pos,new Track(pos,state,Map.of()));
            }
        }
        if(tracks.isEmpty())return List.of();
        for(var item:tag.getList("block_entities",Tag.TAG_COMPOUND)){
            var entity=(CompoundTag)item;
            var pos=new BlockPos(entity.getInt("x"),entity.getInt("y"),entity.getInt("z"));
            var track=tracks.get(pos);
            if(track==null)continue;
            var links=new LinkedHashMap<BlockPos,BezierConnection>();
            for(var link:entity.getList("Connections",Tag.TAG_COMPOUND)){
                var curve=new BezierConnection((CompoundTag)link,pos);
                links.put(curve.bePositions.getSecond(),curve);
            }
            tracks.put(pos,new Track(pos,track.state(),links));
        }
        return List.copyOf(tracks.values());
    }
}
