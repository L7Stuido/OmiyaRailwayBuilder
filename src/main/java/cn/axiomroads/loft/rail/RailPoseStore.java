package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.ConnectedLoftMod;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.*;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.registries.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** The chunk owns the durable data. Only changed entries are sent to current observers. */
public final class RailPoseStore {
    public interface Rotatable {}
    private static final DeferredRegister<AttachmentType<?>> TYPES=DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,ConnectedLoftMod.ID);
    private static final Supplier<AttachmentType<Data>> POSES=TYPES.register("pw_poses",()->AttachmentType.builder(Data::new)
        .serialize(CompoundTag.CODEC.xmap(Data::load,Data::save),data->!data.entries.isEmpty()).sync(new Sync()).build());
    private static final class Data {
        final Map<BlockPos,RailPose> entries=new ConcurrentHashMap<>();
        BlockPos changed;
        CompoundTag save(){
            var tag=new CompoundTag();entries.forEach((pos,pose)->tag.put(Long.toString(pos.asLong()),pose.save()));return tag;
        }
        static Data load(CompoundTag tag){
            var data=new Data();for(String key:tag.getAllKeys())data.entries.put(BlockPos.of(Long.parseLong(key)),RailPose.load(tag.getCompound(key)));
            return data;
        }
    }
    private static final class Sync implements AttachmentSyncHandler<Data> {
        public void write(RegistryFriendlyByteBuf buf,Data data,boolean initial){
            boolean full=initial||data.changed==null;buf.writeBoolean(full);
            buf.writeVarInt(full?data.entries.size():1);
            if(full)data.entries.forEach((pos,pose)->writeEntry(buf,pos,pose));
            else writeEntry(buf,data.changed,data.entries.get(data.changed));
        }
        private void writeEntry(RegistryFriendlyByteBuf buf,BlockPos pos,RailPose pose){
            buf.writeBlockPos(pos);buf.writeBoolean(pose!=null);
            if(pose!=null){buf.writeDouble(pose.dx());buf.writeDouble(pose.dy());buf.writeDouble(pose.dz());buf.writeDouble(pose.radians());}
        }
        public Data read(IAttachmentHolder holder,RegistryFriendlyByteBuf buf,Data previous){
            var chunk=(LevelChunk)holder;boolean full=buf.readBoolean();int n=buf.readVarInt();
            if(n<0||n>chunk.getHeight()*256||!full&&n!=1)throw new IllegalArgumentException("P&W 区块姿态数量无效");
            var data=full||previous==null?new Data():previous;
            if(full&&previous!=null)for(var pos:previous.entries.keySet())changed(chunk,pos,null);
            for(int i=0;i<n;i++){
                var pos=buf.readBlockPos();if(!chunk.getPos().equals(new ChunkPos(pos))||chunk.isOutsideBuildHeight(pos))throw new IllegalArgumentException("P&W 姿态位于区块外");
                var pose=buf.readBoolean()?new RailPose(buf.readDouble(),buf.readDouble(),buf.readDouble(),buf.readDouble()):null;
                if(pose==null)data.entries.remove(pos);else data.entries.put(pos,pose);
                changed(chunk,pos,pose);
            }
            return data;
        }
    }
    public static void register(IEventBus bus){
        TYPES.register(bus);
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event)->{
            if(event.getChunk() instanceof LevelChunk chunk){var data=chunk.getExistingDataOrNull(POSES);if(data!=null)data.entries.forEach((p,v)->RailPoseSpace.update(chunk,p,v));}
        });
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload event)->{
            if(event.getChunk() instanceof LevelChunk chunk){var data=chunk.getExistingDataOrNull(POSES);if(data!=null)data.entries.keySet().forEach(p->RailPoseSpace.update(chunk,p,null));}
        });
    }
    private static void changed(LevelChunk chunk,BlockPos pos,RailPose pose){
        RailPoseSpace.update(chunk,pos,pose);
        var level=chunk.getLevel();
        if(level.isClientSide){var state=chunk.getBlockState(pos);level.sendBlockUpdated(pos,state,state,8);}
    }
    public static RailPose get(BlockGetter view,BlockPos pos){
        LevelChunk chunk=view instanceof LevelChunk c?c:view instanceof Level l?l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4):null;
        if(chunk==null)return null;
        var data=chunk.getExistingDataOrNull(POSES);return data==null?null:data.entries.get(pos);
    }
    static void set(ServerLevel level,BlockPos pos,RailPose pose){
        set(level.getChunkAt(pos),pos,pose);
    }
    public static void attachArm(ServerLevel level,BlockPos support,BlockPos arm){
        var pivot=get(level,support);
        if(pivot==null||get(level,arm)!=null||!RailPWConfig.isCantilever(level.getBlockState(arm)))return;
        var offset=RailPose.at(arm,support,pivot.radians(),pivot.dx(),pivot.dz());
        set(level,arm,new RailPose(offset.dx(),pivot.dy(),offset.dz(),pivot.radians()));
    }
    private static void set(LevelChunk chunk,BlockPos pos,RailPose pose){
        var data=chunk.getExistingDataOrNull(POSES);
        if(Objects.equals(data==null?null:data.entries.get(pos),pose))return;
        if(data==null)data=new Data();
        pos=pos.immutable();if(pose==null)data.entries.remove(pos);else data.entries.put(pos,pose);
        data.changed=pos;chunk.setData(POSES,data);chunk.setUnsaved(true);changed(chunk,pos,pose);
    }
    public static void replaced(LevelChunk chunk,BlockPos pos,BlockState before,BlockState after){
        if(before==null||!(before.getBlock() instanceof Rotatable)&&!(after.getBlock() instanceof Rotatable))return;
        var data=chunk.getExistingDataOrNull(POSES);
        if(data==null||!data.entries.containsKey(pos))return;
        if(before.getBlock()==after.getBlock()||chunk.getLevel().isClientSide){
            RailPoseSpace.update(chunk,pos,after.getBlock() instanceof Rotatable?data.entries.get(pos):null);
        }else set(chunk,pos,null);
    }
}
