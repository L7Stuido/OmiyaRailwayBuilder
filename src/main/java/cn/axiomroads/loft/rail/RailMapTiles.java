package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

/** Client-world/session scoped LRU. Texture and contour meshes are built once per tile. */
final class RailMapTiles implements AutoCloseable {
    final UUID session=UUID.randomUUID();final Object connection;final ResourceLocation dimension;
    final LinkedHashMap<Key,Cached> cache=new LinkedHashMap<>(64,.75f,true);
    final LinkedHashMap<Key,Overlay> overlays=new LinkedHashMap<>(64,.75f,true);
    private long tickCount;
    private record Overlay(int[] colors,ResourceLocation texture,boolean complete,long sampledAt){}
    private void clearOverlays(){
        for(var overlay:overlays.values())if(overlay.texture()!=null)Minecraft.getInstance().getTextureManager().release(overlay.texture());
        overlays.clear();
    }
    private void overlay(Key key,int[] colors){
        if(colors==null)return;
        var prior=overlays.get(key);
        // A temporarily unloaded Xaero region may return only part of an explored tile.
        if(prior!=null){
            for(int i=0;i<colors.length;i++)if(colors[i]==0)colors[i]=prior.colors()[i];
            if(Arrays.equals(prior.colors(),colors)){
                overlays.put(key,new Overlay(prior.colors(),prior.texture(),prior.complete(),tickCount));
                return;
            }
        }
        boolean complete=true,any=false;
        for(int color:colors){if(color==0)complete=false;else any=true;}
        ResourceLocation texture=null;
        if(any){
            int side=RailMapSource.COLOR_SIDE;var image=new NativeImage(side,side,false);
            for(int i=0;i<colors.length;i++)image.setPixelRGBA(i%side,i/side,colors[i]);
            texture=Minecraft.getInstance().getTextureManager().register("acl_xaero",new DynamicTexture(image));
        }
        overlays.put(key,new Overlay(colors,texture,complete,tickCount));
        if(prior!=null&&prior.texture()!=null)Minecraft.getInstance().getTextureManager().release(prior.texture());
        if(overlays.size()>192){
            var it=overlays.values().iterator();var oldest=it.next();it.remove();
            if(oldest.texture()!=null)Minecraft.getInstance().getTextureManager().release(oldest.texture());
        }
    }
    ResourceLocation overlay(Key key){var layer=overlays.get(key);return layer==null?null:layer.texture();}
    final Set<Key> pending=new HashSet<>();List<Key> requested=List.of();int idleTicks;String message="";boolean closed;
    final RailMapSource source=RailMapSource.create();private Object sourceContext;
    private final ArrayDeque<Key> local=new ArrayDeque<>();private boolean serverSubmitted;
    RailMapTiles(){var mc=Minecraft.getInstance();connection=mc.getConnection();dimension=mc.level.dimension().location();RailMapPackets.tiles=this::receive;}
    final class Cached implements AutoCloseable {
        final RailMapPackets.Tile tile;final ResourceLocation texture;List<Line> lines=List.of();int interval;
        Cached(RailMapPackets.Tile tile){this.tile=tile;var image=new NativeImage(32,32,false);
            for(int z=0;z<32;z++)for(int x=0;x<32;x++){int i=z*33+x;int color;
                if((tile.flags()[i]&2)!=0)color=0xffb27b43;
                else if(tile.ground()[i]==RailMapGeometry.UNKNOWN)color=((x+z)&1)==0?0xff30312e:0xff363733;
                else {double y=tile.ground()[i];double shade=tile.ground()[i+1]!=RailMapGeometry.UNKNOWN?Math.clamp((tile.ground()[i+1]-y)*1.5,-22,22):0;int r=(int)Math.clamp(78+y*.32-shade,48,196),g=(int)Math.clamp(104+y*.23-shade,70,200),b=(int)Math.clamp(78+y*.22-shade,50,184);color=0xff000000|b<<16|g<<8|r;}
                image.setPixelRGBA(x,z,color);}
            texture=Minecraft.getInstance().getTextureManager().register("acl_map",new DynamicTexture(image));
        }
        List<Line> contours(int n){if(interval!=n){interval=n;lines=RailMapGeometry.contours(tile.ground(),tile.key().step(),n);}return lines;}
        public void close(){Minecraft.getInstance().getTextureManager().release(texture);}
    }
    boolean valid(){var mc=Minecraft.getInstance();return !closed&&mc.level!=null&&connection==mc.getConnection()&&dimension.equals(mc.level.dimension().location());}
    void receive(RailMapPackets.Tile tile){if(!valid()||!session.equals(tile.session()))return;pending.remove(tile.key());accept(tile);if(!tile.error().isEmpty())message=tile.error();}
    private void accept(RailMapPackets.Tile tile){var prior=cache.get(tile.key());var merged=RailMapData.merge(prior==null?null:prior.tile,tile);if(prior!=null&&Arrays.equals(prior.tile.ground(),merged.ground())&&Arrays.equals(prior.tile.water(),merged.water())&&Arrays.equals(prior.tile.flags(),merged.flags()))return;var old=cache.put(tile.key(),new Cached(merged));if(old!=null)old.close();while(cache.size()>192){var it=cache.entrySet().iterator();it.next().getValue().close();it.remove();}}
    private boolean missing(Key k){var c=cache.get(k);return c==null||!RailMapData.complete(c.tile);}
    String sourceStatus(){return source.status();}
    private final ArrayDeque<Key> detailQueue=new ArrayDeque<>();
    private List<Key> colorKeys=List.of();
    void tick(List<Key> visible,List<Key> detail){
        if(!valid())return;
        tickCount++;
        var context=source.context();if(!Objects.equals(context,sourceContext)){for(var c:cache.values())c.close();cache.clear();clearOverlays();local.clear();detailQueue.clear();colorKeys=List.of();sourceContext=context;requested=List.of();}
        if(!visible.equals(requested)||!detail.equals(colorKeys)){
            requested=List.copyOf(visible);colorKeys=List.copyOf(detail);idleTicks=0;serverSubmitted=false;local.clear();detailQueue.clear();
            var keys=new ArrayList<>(visible);keys.addAll(detail);source.retain(keys);
        }
        idleTicks++;
        if(sourceContext!=null&&idleTicks>=6){
            if(local.isEmpty()&&(idleTicks==6||idleTicks%20==0))for(var k:visible)if(missing(k))local.add(k);
            if(detailQueue.isEmpty()&&(idleTicks==6||idleTicks%20==0)){
                for(var key:detail)if(!overlays.containsKey(key))detailQueue.add(key);
                for(var key:detail){
                    var layer=overlays.get(key);
                    if(layer!=null&&tickCount-layer.sampledAt()>=(layer.complete()?160:60))detailQueue.add(key);
                }
            }
            long deadline=System.nanoTime()+500_000;
            while(!local.isEmpty()&&System.nanoTime()<deadline){var tile=source.read(session,local.peek(),false,deadline);if(tile==null)break;local.remove();accept(tile.heights());}
            deadline=System.nanoTime()+2_000_000;
            while(!detailQueue.isEmpty()&&System.nanoTime()<deadline){
                var key=detailQueue.peek();var tile=source.read(session,key,true,deadline);
                if(tile==null)break;
                detailQueue.remove();overlay(key,tile.colors());
            }
        }
        if(!serverSubmitted&&idleTicks>=12){serverSubmitted=true;var missing=visible.stream().filter(this::missing).toList();if(!missing.isEmpty())send(missing,false);}
    }
    void refresh(List<Key> visible,boolean load){if(load&&visible.stream().anyMatch(k->k.step()>4)){message="请放大到 1m／4m 后请求远处区块；Xaero 缓存可在当前比例继续读取";return;}for(var k:visible){var old=cache.remove(k);if(old!=null)old.close();}clearOverlays();detailQueue.clear();idleTicks=5;local.clear();source.retain(List.of());source.retain(visible);serverSubmitted=load;if(load)send(visible,true);else serverSubmitted=false;}
    private void send(List<Key> keys,boolean load){var mc=Minecraft.getInstance();if(!valid()||!mc.getConnection().hasChannel(RailMapPackets.Request.TYPE)){message="服务端需同步安装当前版本才能补充取图；已有 Xaero 缓存仍可显示";return;}var nearby=keys.stream().filter(k->{double dx=Math.max(0,Math.max(k.originX()-mc.player.getX(),mc.player.getX()-k.originX()-k.span())),dz=Math.max(0,Math.max(k.originZ()-mc.player.getZ(),mc.player.getZ()-k.originZ()-k.span()));return Math.hypot(dx,dz)<=4608;}).toList();pending.clear();pending.addAll(nearby);PacketDistributor.sendToServer(new RailMapPackets.Request(session,dimension,nearby,load));message=nearby.isEmpty()?"该视野使用 Xaero 已记录地区；服务端补图范围为玩家周围 4608m":load?"正在补图；会生成尚未生成的区块，可关闭地图取消":"Xaero 缺失处补读服务端已加载区块；灰色为未知";}
    short exactGround(int x,int z){
        var level=Minecraft.getInstance().level;
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk!=null){
            int top=chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,x&15,z&15);
            var at=new net.minecraft.core.BlockPos.MutableBlockPos(x,top,z);
            for(int y=top;y>=level.getMinBuildHeight();y--){
                at.setY(y);if(RailMapData.solidGround(chunk.getBlockState(at),at))return (short)(y+1);
            }
            return RailMapGeometry.UNKNOWN;
        }
        for(int step:new int[]{1,4,16,64,256}){
            if(Math.floorMod(x,step)!=0||Math.floorMod(z,step)!=0)continue;
            int span=step*32;var key=new Key(Math.floorDiv(x,span),Math.floorDiv(z,span),step);
            var c=cache.get(key);if(c==null)continue;
            short h=c.tile.ground()[(z-key.originZ())/step*33+(x-key.originX())/step];
            if(h!=RailMapGeometry.UNKNOWN)return h;
        }
        return source.ground(x,z);
    }
    short height(double x,double z){if(!Double.isFinite(x)||!Double.isFinite(z)||Math.abs(x)>RailMapGeometry.WORLD_LIMIT||Math.abs(z)>RailMapGeometry.WORLD_LIMIT)return RailMapGeometry.UNKNOWN;for(int step:new int[]{1,4,16,64,256}){int span=step*32;var k=new Key((int)Math.floor(x/span),(int)Math.floor(z/span),step);var c=cache.get(k);if(c==null)continue;int gx=(int)Math.clamp(Math.round((x-k.originX())/step),0,32),gz=(int)Math.clamp(Math.round((z-k.originZ())/step),0,32);short h=c.tile.ground()[gz*33+gx];if(h!=RailMapGeometry.UNKNOWN)return h;}return RailMapGeometry.UNKNOWN;}
    public void close(){if(closed)return;if(valid()&&Minecraft.getInstance().getConnection().hasChannel(RailMapPackets.Request.TYPE))PacketDistributor.sendToServer(new RailMapPackets.Request(session,dimension,List.of(),false));closed=true;RailMapPackets.tiles=t->{};for(var c:cache.values())c.close();cache.clear();clearOverlays();pending.clear();source.close();local.clear();}
}
