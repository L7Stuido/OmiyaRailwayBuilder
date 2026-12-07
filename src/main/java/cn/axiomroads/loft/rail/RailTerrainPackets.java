package cn.axiomroads.loft.rail;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;
import java.util.function.Consumer;
import static cn.axiomroads.loft.core.RailPath.require;

public final class RailTerrainPackets {
    public static Consumer<Result> results=r->{};
    private static ResourceLocation id(String s){return ResourceLocation.fromNamespaceAndPath("axiom_connected_loft",s);}
    public record Survey(int id,ResourceLocation dimension,RailRequest request,RailTerrain.Config config) implements CustomPacketPayload {
        public static final Type<Survey> TYPE=new Type<>(RailTerrainPackets.id("terrain_survey"));
        public static final StreamCodec<FriendlyByteBuf,Survey> CODEC=StreamCodec.of((b,p)->{b.writeInt(p.id);b.writeResourceLocation(p.dimension);p.request.write(b);p.config.write(b);},b->new Survey(b.readInt(),b.readResourceLocation(),RailRequest.read(b),RailTerrain.Config.read(b)));
        public Type<Survey> type(){return TYPE;}
    }
    public record Result(int id,UUID token,String message,List<RailTerrain.Segment> segments,RailTerrainSurface surface) implements CustomPacketPayload {
        public Result(int id,UUID token,String message,List<RailTerrain.Segment> segments){this(id,token,message,segments,RailTerrainSurface.EMPTY);}
        public static final Type<Result> TYPE=new Type<>(RailTerrainPackets.id("terrain_result"));
        public static final StreamCodec<FriendlyByteBuf,Result> CODEC=StreamCodec.of((b,p)->{
            b.writeInt(p.id);b.writeBoolean(p.token!=null);if(p.token!=null)b.writeUUID(p.token);b.writeUtf(p.message,2048);b.writeVarInt(p.segments.size());
            for(var s:p.segments){b.writeEnum(s.kind());b.writeDouble(s.start());b.writeDouble(s.end());}p.surface.write(b);
        },b->{int id=b.readInt();UUID token=b.readBoolean()?b.readUUID():null;String message=b.readUtf(2048);int n=b.readVarInt();require(n>=0&&n<=4001,"地形结果数量无效");var segments=new ArrayList<RailTerrain.Segment>();for(int i=0;i<n;i++)segments.add(new RailTerrain.Segment(b.readEnum(RailTerrain.Kind.class),b.readDouble(),b.readDouble()));return new Result(id,token,message,List.copyOf(segments),RailTerrainSurface.read(b));});
        public Type<Result> type(){return TYPE;}
    }
    public record Build(int id,UUID token,ResourceLocation dimension) implements CustomPacketPayload {
        public static final Type<Build> TYPE=new Type<>(RailTerrainPackets.id("terrain_build"));
        public static final StreamCodec<FriendlyByteBuf,Build> CODEC=StreamCodec.of((b,p)->{b.writeInt(p.id);b.writeUUID(p.token);b.writeResourceLocation(p.dimension);},b->new Build(b.readInt(),b.readUUID(),b.readResourceLocation()));
        public Type<Build> type(){return TYPE;}
    }
    public record Cancel(int id) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE=new Type<>(RailTerrainPackets.id("terrain_cancel"));
        public static final StreamCodec<FriendlyByteBuf,Cancel> CODEC=StreamCodec.of((b,p)->b.writeInt(p.id),b->new Cancel(b.readInt()));
        public Type<Cancel> type(){return TYPE;}
    }
    static void register(PayloadRegistrar r) {
        r.playToServer(Survey.TYPE,Survey.CODEC,(p,c)->{try{RailTerrainQueue.survey((ServerPlayer)c.player(),p,c::reply);}catch(RuntimeException e){c.reply(new Result(p.id,null,message(e),List.of()));}});
        r.playToClient(Result.TYPE,Result.CODEC,(p,c)->results.accept(p));
        r.playToServer(Build.TYPE,Build.CODEC,(p,c)->{try{RailTerrainQueue.build((ServerPlayer)c.player(),p,c::reply);}catch(RuntimeException e){c.reply(new RailPackets.Reply(p.id,false,message(e)));}});
        r.playToServer(Cancel.TYPE,Cancel.CODEC,(p,c)->RailTerrainQueue.cancel(c.player().getUUID(),p.id));
    }
    static String message(Throwable e){String m=Objects.toString(e.getMessage(),e.getClass().getSimpleName());return m.substring(0,Math.min(1800,m.length()));}
}
