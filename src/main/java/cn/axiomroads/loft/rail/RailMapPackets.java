package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.Key;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.core.BlockPos;
import com.simibubi.create.content.trains.track.BezierConnection;
import cn.axiomroads.loft.rail.RailTrackView.Track;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;
import java.util.function.Consumer;
import static cn.axiomroads.loft.core.RailPath.require;

/** Map data is approximate navigation data, never a construction survey token. */
public final class RailMapPackets {
    public static Consumer<Tile> tiles=t->{};
    static Consumer<RouteResult> routes=t->{};
    static Consumer<TrackResult> tracks=t->{};
    static Consumer<TrackChange> trackChanges=t->{};
    record TrackChange(ResourceLocation dimension,List<ChunkPos> chunks) implements CustomPacketPayload {
        static final Type<TrackChange> TYPE=new Type<>(id("map_track_change"));
        static final StreamCodec<FriendlyByteBuf,TrackChange> CODEC=StreamCodec.of((b,p)->{
            b.writeResourceLocation(p.dimension);
            b.writeCollection(p.chunks,FriendlyByteBuf::writeChunkPos);
        },b->new TrackChange(b.readResourceLocation(),
            b.readCollection(FriendlyByteBuf.limitValue(ArrayList::new,4096),FriendlyByteBuf::readChunkPos)));
        public Type<TrackChange> type(){return TYPE;}
    }
    record TrackQuery(UUID session,int sequence,ResourceLocation dimension,List<ChunkPos> chunks) implements CustomPacketPayload {
        static final int BATCH=256;
        static final Type<TrackQuery> TYPE=new Type<>(id("map_track_query"));
        static final StreamCodec<FriendlyByteBuf,TrackQuery> CODEC=StreamCodec.of((b,p)->{
            b.writeUUID(p.session);b.writeVarInt(p.sequence);b.writeResourceLocation(p.dimension);
            b.writeCollection(p.chunks,FriendlyByteBuf::writeChunkPos);
        },b->new TrackQuery(b.readUUID(),b.readVarInt(),b.readResourceLocation(),
            b.readCollection(FriendlyByteBuf.limitValue(ArrayList::new,BATCH),FriendlyByteBuf::readChunkPos)));
        public Type<TrackQuery> type(){return TYPE;}
    }
    record TrackResult(UUID session,int sequence,List<Track> entries,boolean done,String error) implements CustomPacketPayload {
        static final Type<TrackResult> TYPE=new Type<>(id("map_tracks"));
        static final StreamCodec<FriendlyByteBuf,TrackResult> CODEC=StreamCodec.of((b,p)->{
            b.writeUUID(p.session);b.writeVarInt(p.sequence);b.writeBoolean(p.done);b.writeUtf(p.error,2048);
            b.writeCollection(p.entries,(buf,track)->{
                buf.writeBlockPos(track.pos());buf.writeVarInt(Block.getId(track.state()));
                buf.writeCollection(track.links().values(),(out,link)->out.writeNbt(link.write(track.pos())));
            });
        },b->{
            var session=b.readUUID();int sequence=b.readVarInt();boolean done=b.readBoolean();var error=b.readUtf(2048);
            List<Track> entries=b.readList(buf->{
                var pos=buf.readBlockPos();var state=Block.stateById(buf.readVarInt());
                var links=new LinkedHashMap<BlockPos,BezierConnection>();
                for(var c:buf.readList(in->new BezierConnection(in.readNbt(),pos)))links.put(c.bePositions.getSecond(),c);
                return new Track(pos,state,links);
            });
            return new TrackResult(session,sequence,entries,done,error);
        });
        public Type<TrackResult> type(){return TYPE;}
    }
    record RouteQuery(UUID session,int sequence,ResourceLocation dimension,int page,net.minecraft.core.BlockPos node,double x,double z) implements CustomPacketPayload {
        static final Type<RouteQuery> TYPE=new Type<>(id("map_route_query"));
        static final StreamCodec<FriendlyByteBuf,RouteQuery> CODEC=StreamCodec.of((b,p)->{
            b.writeUUID(p.session);b.writeVarInt(p.sequence);b.writeResourceLocation(p.dimension);b.writeVarInt(p.page);
            b.writeBoolean(p.node!=null);if(p.node!=null){b.writeBlockPos(p.node);b.writeDouble(p.x);b.writeDouble(p.z);}
        },b->{var session=b.readUUID();int seq=b.readVarInt();var dim=b.readResourceLocation();int page=b.readVarInt();boolean node=b.readBoolean();
            return new RouteQuery(session,seq,dim,page,node?b.readBlockPos():null,node?b.readDouble():0,node?b.readDouble():0);});
        public Type<RouteQuery> type(){return TYPE;}
    }
    record RouteResult(UUID session,int sequence,net.minecraft.nbt.CompoundTag data,String error) implements CustomPacketPayload{
        static final Type<RouteResult> TYPE=new Type<>(id("map_route_result"));
        static final StreamCodec<FriendlyByteBuf,RouteResult> CODEC=StreamCodec.of((b,p)->{b.writeUUID(p.session);b.writeVarInt(p.sequence);b.writeNbt(p.data);b.writeUtf(p.error,2048);},
            b->new RouteResult(b.readUUID(),b.readVarInt(),b.readNbt(),b.readUtf(2048)));
        public Type<RouteResult> type(){return TYPE;}
    }
    private static void checkNode(ServerPlayer player,RouteQuery p){
        RailServer.authorize(player,p.dimension);var history=RailRouteHistory.get(player);
        var level=player.serverLevel();var pos=p.node;
        require(Double.isFinite(p.x)&&Double.isFinite(p.z)&&history.knownNode(player,pos),"请重新读取此线路的施工历史");
        require(player.position().distanceToSqr(pos.getCenter())<=4608.0*4608&&!level.isOutsideBuildHeight(pos)
            &&level.getWorldBorder().isWithinBounds(pos)&&level.mayInteract(player,pos),"轨道节点超出可施工范围");
    }
    private static final Map<UUID,RouteQuery> pendingNodes=new HashMap<>();
    private static void route(ServerPlayer player,RouteQuery p,Consumer<RouteResult> reply){
        RailServer.authorize(player,p.dimension);
        if(p.node==null){reply.accept(new RouteResult(p.session,p.sequence,RailRouteHistory.get(player).read(player,p.page),""));return;}
        checkNode(player,p);
        var level=player.serverLevel();var chunk=new net.minecraft.world.level.ChunkPos(p.node);
        Runnable resolve=()->{
            checkNode(player,p);
            var anchor=RailAnchors.junction(level,p.node,new cn.axiomroads.loft.core.RailPath.V(p.x,0,p.z));
            reply.accept(new RouteResult(p.session,p.sequence,new RailAnchors(anchor,null).save(),""));
        };
        if(level.hasChunkAt(p.node)){resolve.run();return;}
        // Only reload a recorded, saved chunk. Inspect its status before asking
        // for a full chunk so a deleted historical region cannot trigger generation.
        require(pendingNodes.putIfAbsent(player.getUUID(),p)==null,"正在读取轨道节点");
        level.getChunkSource().chunkMap.read(chunk).whenCompleteAsync((saved,error)->{
            if(!pendingNodes.remove(player.getUUID(),p)||player.isRemoved())return;
            try{
                RailServer.authorize(player,p.dimension);
                require(error==null&&saved!=null&&saved.isPresent()&&saved.get().getString("Status").equals("minecraft:full"),"历史节点区块已移除或不可读");
                level.getChunk(chunk.x,chunk.z);resolve.run();
            }catch(RuntimeException ex){reply.accept(new RouteResult(p.session,p.sequence,new net.minecraft.nbt.CompoundTag(),RailTerrainPackets.message(ex)));}
        },level.getServer());
    }
    private static ResourceLocation id(String s){return ResourceLocation.fromNamespaceAndPath("axiom_connected_loft",s);}
    static void key(FriendlyByteBuf b,Key k){b.writeInt(k.x());b.writeInt(k.z());b.writeVarInt(k.step());}
    static Key key(FriendlyByteBuf b){return new Key(b.readInt(),b.readInt(),b.readVarInt());}
    public record Request(UUID session,ResourceLocation dimension,List<Key> keys,boolean load) implements CustomPacketPayload {
        public Request {keys=List.copyOf(keys);require(keys.size()<=64,"地图请求过大");}
        public static final Type<Request> TYPE=new Type<>(id("map_request"));
        public static final StreamCodec<FriendlyByteBuf,Request> CODEC=StreamCodec.of((b,p)->{b.writeUUID(p.session);b.writeResourceLocation(p.dimension);b.writeBoolean(p.load);b.writeVarInt(p.keys.size());for(var k:p.keys)key(b,k);},b->{var s=b.readUUID();var d=b.readResourceLocation();boolean l=b.readBoolean();int n=b.readVarInt();require(n>=0&&n<=64,"地图请求过大");var ks=new ArrayList<Key>();for(int i=0;i<n;i++)ks.add(key(b));return new Request(s,d,ks,l);});
        public Type<Request> type(){return TYPE;}
    }
    public record Tile(UUID session,Key key,short[] ground,short[] water,byte[] flags,String error) implements CustomPacketPayload {
        public Tile {int n=RailMapGeometry.SAMPLES;require(ground.length==n&&water.length==n&&flags.length==n,"地图瓦片大小错误");ground=ground.clone();water=water.clone();flags=flags.clone();require(error.length()<=512,"地图消息过长");}
        public static final Type<Tile> TYPE=new Type<>(id("map_tile"));
        public static final StreamCodec<FriendlyByteBuf,Tile> CODEC=StreamCodec.of((b,p)->{b.writeUUID(p.session);RailMapPackets.key(b,p.key);for(short v:p.ground)b.writeShort(v);for(short v:p.water)b.writeShort(v);b.writeBytes(p.flags);b.writeUtf(p.error,512);},b->{var s=b.readUUID();var k=RailMapPackets.key(b);int n=RailMapGeometry.SAMPLES;short[] g=new short[n],w=new short[n];byte[] f=new byte[n];for(int i=0;i<n;i++)g[i]=b.readShort();for(int i=0;i<n;i++)w[i]=b.readShort();b.readBytes(f);return new Tile(s,k,g,w,f,b.readUtf(512));});
        public Type<Tile> type(){return TYPE;}
        static Tile failed(UUID session,Key key,String message){short[] g=new short[RailMapGeometry.SAMPLES],w=g.clone();Arrays.fill(g,RailMapGeometry.UNKNOWN);Arrays.fill(w,RailMapGeometry.UNKNOWN);return new Tile(session,key,g,w,new byte[g.length],message.substring(0,Math.min(512,message.length())));}
    }
    static void register(PayloadRegistrar r) {
        r.playToClient(TrackChange.TYPE,TrackChange.CODEC,(p,c)->trackChanges.accept(p));
        r.playToServer(TrackQuery.TYPE,TrackQuery.CODEC,(p,c)->{
            try{RailTrackService.request((ServerPlayer)c.player(),p,c::reply);}
            catch(RuntimeException e){c.reply(new TrackResult(p.session,p.sequence,List.of(),true,RailTerrainPackets.message(e)));}
        });
        r.playToClient(TrackResult.TYPE,TrackResult.CODEC,(p,c)->tracks.accept(p));
        r.playToServer(RouteQuery.TYPE,RouteQuery.CODEC,(p,c)->{
            try{route((ServerPlayer)c.player(),p,c::reply);}
            catch(RuntimeException e){c.reply(new RouteResult(p.session,p.sequence,new net.minecraft.nbt.CompoundTag(),RailTerrainPackets.message(e)));}
        });
        r.playToClient(RouteResult.TYPE,RouteResult.CODEC,(p,c)->routes.accept(p));
        r.playToServer(Request.TYPE,Request.CODEC,(p,c)->{try{RailMapService.request((ServerPlayer)c.player(),p,c::reply);}catch(RuntimeException e){for(var k:p.keys)c.reply(Tile.failed(p.session,k,RailTerrainPackets.message(e)));}});
        r.playToClient(Tile.TYPE,Tile.CODEC,(p,c)->tiles.accept(p));
    }
}
