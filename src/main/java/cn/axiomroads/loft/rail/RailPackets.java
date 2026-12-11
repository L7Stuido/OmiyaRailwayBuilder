package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.ConnectedLoftMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.slf4j.LoggerFactory;
import java.util.function.Consumer;

public final class RailPackets {
    public static Consumer<Reply> replies=r->{};
    public static boolean available() {
        var mods=ModList.get();
        return mods.isLoaded("create")&&mods.isLoaded("railx")&&mods.isLoaded("railxomiyaplus")&&mods.isLoaded("electroenergetics");
    }
    public record Command(int id,int action,ResourceLocation dimension,RailRequest request) implements CustomPacketPayload {
        public static final Type<Command> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConnectedLoftMod.ID,"rail_command"));
        public static final StreamCodec<FriendlyByteBuf,Command> CODEC=StreamCodec.of((b,p)->{
            b.writeVarInt(p.id);b.writeByte(p.action);b.writeResourceLocation(p.dimension);
            if(p.action==0)p.request.write(b);
        },b->{int id=b.readVarInt(),a=b.readUnsignedByte();var d=b.readResourceLocation();return new Command(id,a,d,a==0?RailRequest.read(b):null);});
        @Override public Type<Command> type(){return TYPE;}
    }
    public record Batch(int id,ResourceLocation dimension,java.util.List<RailRequest> routes) implements CustomPacketPayload {
        public static final Type<Batch> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConnectedLoftMod.ID,"rail_project_build"));
        public static final StreamCodec<FriendlyByteBuf,Batch> CODEC=StreamCodec.of((b,p)->{
            b.writeVarInt(p.id);b.writeResourceLocation(p.dimension);b.writeVarInt(p.routes.size());
            var templates=new java.util.HashMap<RailTemplate,Integer>();
            for(var route:p.routes)route.write(b,t->{
                int next=templates.size();var previous=templates.putIfAbsent(t,next);
                b.writeVarInt(previous==null?next:previous);
                if(previous==null)t.write(b);
            });
        },b->{
            int id=b.readVarInt();var dimension=b.readResourceLocation();int count=b.readVarInt();
            // Even the smallest route has two XYZ control points encoded as doubles.
            cn.axiomroads.loft.core.RailPath.require(count>=2&&count<=b.readableBytes()/(6*Double.BYTES),"施工路径数量与数据长度不符");
            var templates=new java.util.ArrayList<RailTemplate>();
            var routes=new java.util.ArrayList<RailRequest>();
            for(int i=0;i<count;i++)routes.add(RailRequest.read(b,()->{
                int index=b.readVarInt();
                cn.axiomroads.loft.core.RailPath.require(index>=0&&index<=templates.size(),"施工模板编号无效");
                if(index==templates.size())templates.add(RailTemplate.read(b));
                return templates.get(index);
            }));
            return new Batch(id,dimension,java.util.List.copyOf(routes));
        });
        @Override public Type<Batch> type(){return TYPE;}
    }
    public record Reply(int id,boolean success,String message,RailAnchors continuation,ResourceLocation dimension) implements CustomPacketPayload {
        public Reply(int id,boolean success,String message){this(id,success,message,RailAnchors.NONE,null);}
        public static final Type<Reply> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(ConnectedLoftMod.ID,"rail_reply"));
        public static final StreamCodec<FriendlyByteBuf,Reply> CODEC=StreamCodec.of((b,p)->{b.writeVarInt(p.id);b.writeBoolean(p.success);b.writeUtf(p.message,2048);b.writeBoolean(p.dimension!=null);if(p.dimension!=null){b.writeResourceLocation(p.dimension);b.writeNbt(p.continuation.save());}},
            b->{int id=b.readVarInt();boolean ok=b.readBoolean();String message=b.readUtf(2048);if(!b.readBoolean())return new Reply(id,ok,message);var dimension=b.readResourceLocation();return new Reply(id,ok,message,RailAnchors.load(b.readNbt()),dimension);});
        @Override public Type<Reply> type(){return TYPE;}
    }
    public static void register(RegisterPayloadHandlersEvent e) {
        var registrar=e.registrar("rail-alpha-49").optional();
        RailMapPackets.register(registrar);
        RailTerrainPackets.register(registrar);
        registrar.playToServer(Batch.TYPE,Batch.CODEC,(p,context)->{
            try{if(!available())throw new IllegalArgumentException("服务端缺少铁路依赖");RailConstructionQueue.submitBatch((ServerPlayer)context.player(),p,context::reply);}
            catch(RuntimeException|LinkageError ex){context.reply(new Reply(p.id(),false,"工程提交失败："+java.util.Objects.toString(ex.getMessage(),ex.getClass().getSimpleName())));}
        });
        registrar.playToServer(Command.TYPE,Command.CODEC,(p,context)->{
            String message;boolean ok=false;
            try {
                if(!available())throw new IllegalArgumentException("服务端需要 Create、RailX、OmiyaPlus 和 CEE");
                if(RailTerrainQueue.busy())throw new IllegalArgumentException("地形勘测正在进行，请完成或取消后施工");
                RailConstructionQueue.submit((ServerPlayer)context.player(),p,context::reply);return;
            } catch(IllegalArgumentException failure) { message=failure.getMessage(); }
            catch(RuntimeException|LinkageError failure) {
                LoggerFactory.getLogger(ConnectedLoftMod.ID).error("Rail operation failed",failure);
                message="铁路操作失败，请检查服务端日志："+failure.getClass().getSimpleName();
            }
            context.reply(new Reply(p.id,ok,message==null?"铁路操作失败":message.substring(0,Math.min(1800,message.length()))));
        });
        registrar.playToClient(Reply.TYPE,Reply.CODEC,(p,context)->{
            replies.accept(p);
            context.player().displayClientMessage(Component.literal(p.message),false);
        });
    }
}
