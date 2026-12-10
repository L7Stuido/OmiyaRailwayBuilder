package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.Key;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.BlockTags;
import xaero.map.WorldMapSession;
import xaero.map.MapProcessor;
import xaero.map.region.*;
import net.minecraft.core.BlockPos;
import java.util.*;

/** Xaero World Map 1.45 surface cache bridge. No server chunk requests or direct file writes. */
public final class RailXaeroMap implements RailMapSource {
    private static final int SURFACE=Integer.MAX_VALUE;
    private final Map<Key,Scan> heights=new HashMap<>(),colors=new HashMap<>();
    private final Set<Long> attempted=new HashSet<>(),requested=new HashSet<>();
    private final Set<MapRegion> loading=Collections.newSetFromMap(new IdentityHashMap<>());
    private List<Key> viewport=List.of();private String error="";private Object identity;
    private final int[] pixel=new int[4];
    private final BlockPos.MutableBlockPos pixelPos=new BlockPos.MutableBlockPos();
    private record Context(Object session,Object world,Object dim,String multiworld) {}
    private static final class Scan {
        final short[] ground=new short[RailMapGeometry.SAMPLES],water=new short[RailMapGeometry.SAMPLES];final byte[] flags=new byte[RailMapGeometry.SAMPLES];int index;
        final int[] colors;
        Scan(boolean color){colors=color?new int[COLOR_SIDE*COLOR_SIDE]:null;Arrays.fill(ground,RailMapGeometry.UNKNOWN);Arrays.fill(water,RailMapGeometry.UNKNOWN);}
    }
    private MapProcessor processor() {
        var mc=Minecraft.getInstance();var session=WorldMapSession.getCurrentSession();
        if(mc.level==null||session==null||!session.isUsable())return null;
        var p=session.getMapProcessor();
        if(p.getWorld()!=mc.level||p.isFinalizing()||p.isWaitingForWorldUpdate()||!p.isMapWorldUsable()||p.getMapWorld().getCurrentDimensionId()!=mc.level.dimension())return null;
        return p;
    }
    public Object context() {
        try{var p=processor();Object next=p==null?null:new Context(WorldMapSession.getCurrentSession(),p.getMapWorld(),p.getMapWorld().getCurrentDimension(),p.getCurrentMWId());
            if(!Objects.equals(next,identity)){close();identity=next;}return next;
        }catch(RuntimeException|LinkageError e){error="Xaero 缓存接口不可用："+e.getClass().getSimpleName();return null;}
    }
    public void retain(List<Key> keys){if(!viewport.equals(keys)){viewport=List.copyOf(keys);heights.keySet().retainAll(keys);colors.keySet().retainAll(keys);attempted.clear();requested.clear();}}
    public String status(){return !error.isEmpty()?error:identity==null?"等待 Xaero 当前世界地表缓存":"Xaero 地表缓存优先（不限玩家距离），待读区域 "+loading.size();}
    public short ground(int x,int z){
        try{
            var p=processor();if(p==null)return RailMapGeometry.UNKNOWN;
            var region=p.getLeafMapRegion(SURFACE,x>>9,z>>9,false);
            if(region==null)return RailMapGeometry.UNKNOWN;
            synchronized(region){
                var chunk=region.getChunk((x>>6)&7,(z>>6)&7);
                if(chunk==null||chunk.getLoadState()<2)return RailMapGeometry.UNKNOWN;
                var tile=chunk.getTile((x>>4)&3,(z>>4)&3);
                if(tile==null||tile.getWrittenCaveStart()!=SURFACE||!(tile.isLoaded()||tile.wasWrittenOnce()))return RailMapGeometry.UNKNOWN;
                var block=tile.getBlock(x&15,z&15);
                if(block==null||block.getState()==null)return RailMapGeometry.UNKNOWN;
                var state=block.getState();
                if(state.isAir()||state.is(BlockTags.LEAVES)||state.is(BlockTags.LOGS)||state.canBeReplaced()||!state.getFluidState().isEmpty())return RailMapGeometry.UNKNOWN;
                return (short)(block.getHeight()+1);
            }
        }catch(RuntimeException|LinkageError ex){return RailMapGeometry.UNKNOWN;}
    }
    public Sample read(UUID session,Key key,boolean color,long deadline) {
        var scans=color?colors:heights;
        try {
            var p=processor();if(p==null)return null;
            loading.removeIf(r->r.getLoadState()!=0&&r.getLoadState()!=1&&!r.reloadHasBeenRequested());
            var config=color?new MapUpdateFastConfig(p):null;
            if(color)p.getBiomeColorCalculator().prepare(config.biomeBlending);
            var scan=scans.computeIfAbsent(key,k->new Scan(color));int loads=0;
            int side=color?COLOR_SIDE:33,step=color?key.span()/COLOR_SIDE:key.step();
            while(scan.index<side*side&&System.nanoTime()<deadline) {
                int i=scan.index++,x=key.originX()+i%side*step,z=key.originZ()+i/side*step;
                int rx=x>>9,rz=z>>9;long regionKey=((long)rx<<32)|(rz&0xffffffffL);
                var region=p.getLeafMapRegion(SURFACE,rx,rz,false);
                if(region==null&&loads<2&&loading.size()<8&&attempted.size()<128&&!attempted.contains(regionKey)) {
                    attempted.add(regionKey);if(p.regionDetectionExists(SURFACE,rx,rz))region=p.getLeafMapRegion(SURFACE,rx,rz,true);
                }
                if(region==null)continue;
                if(region.hasHadTerrain()&&(region.getLoadState()==0||region.getLoadState()==4)&&region.canRequestReload_unsynced()&&!loading.contains(region)&&loads<2&&loading.size()<8&&requested.size()<128) {
                    // Only Xaero's existing region index is used. No server chunk load is started.
                    if(requested.add(regionKey)){p.getMapSaveLoad().requestLoad(region,"Axiom railway map",true);loading.add(region);loads++;}
                }
                synchronized(region) {
                    if(region.getLoadState()==1)continue;
                    var chunk=region.getChunk((x>>6)&7,(z>>6)&7);if(chunk==null||chunk.getLoadState()<2)continue;
                    var texture=chunk.getLeafTexture();

                    var tile=chunk.getTile((x>>4)&3,(z>>4)&3);
                    var block=tile==null?null:tile.getBlock(x&15,z&15);
                    if(block!=null&&(tile.isLoaded()||tile.wasWrittenOnce())&&tile.getWrittenCaveStart()==SURFACE) {
                        var state=block.getState();if(state==null||state.isAir())continue;
                        if(color){
                            var dim=p.getMapWorld().getCurrentDimension();
                            block.getPixelColour(pixel,xaero.lib.platform.ClientOnlyServices.PLATFORM.getBlockUtils().getTextureColorUtils(),
                                p.getWorld(),dim,p.getWorldBlockRegistry(),chunk,chunk.getNeighbourTileChunk(0,-1,p,false),
                                chunk.getNeighbourTileChunk(-1,-1,p,false),chunk.getNeighbourTileChunk(-1,0,p,false),
                                tile,x&15,z&15,SURFACE,tile.getWrittenCaveDepth(),pixelPos,p.worldBiomeRegistry,p.getWorldDimensionTypeRegistry(),
                                dim.getShadowR(),dim.getShadowG(),dim.getShadowB(),p.getWorldBlockTintProvider(),p,p.getOverlayManager(),
                                texture.getHeight(x&63,z&63),texture.getTopHeight(x&63,z&63),p.getBlockStateShortShapeCache(),config);
                            if(pixel[0]>=0)scan.colors[i]=0xff000000|pixel[2]<<16|pixel[1]<<8|pixel[0];
                            continue;
                        }
                        int h=block.getHeight();boolean plant=state.is(BlockTags.LEAVES)||state.is(BlockTags.LOGS)||state.canBeReplaced();
                        if(!plant&&state.getFluidState().isEmpty()&&h<32766&&h>Short.MIN_VALUE){scan.ground[i]=(short)(h+1);scan.flags[i]=1|RailMapData.CACHE;}
                        boolean water=!state.getFluidState().isEmpty();var overlays=block.getOverlays();if(overlays!=null)for(var o:overlays)if(o.isWater()){water=true;break;}
                        if(water&&block.getTopHeight()<32766){scan.water[i]=(short)(block.getTopHeight()+1);scan.flags[i]|=2|RailMapData.CACHE;}
                    } else if(tile==null) {
                        int h=texture.getHeight(x&63,z&63);
                        var bytes=texture.getDirectColorBuffer();
                        if(color&&h!=Short.MAX_VALUE&&bytes!=null&&!texture.isColorBufferCompressed()&&texture.getColorBufferFormat()==32856&&bytes.limit()>=64*64*4){
                            int rgba=bytes.getInt(((z&63)*64+(x&63))*4);
                            scan.colors[i]=0xff000000|(rgba>>>8);
                        }
                        if(!color&&h!=Short.MAX_VALUE&&h>Short.MIN_VALUE&&h<32766){scan.ground[i]=(short)(h+1);scan.flags[i]=1|RailMapData.CACHE;}
                    }
                }
            }
            if(scan.index<side*side)return null;
            scans.remove(key);return new Sample(color?null:new RailMapPackets.Tile(session,key,scan.ground,scan.water,scan.flags,""),scan.colors);
        }catch(RuntimeException|LinkageError e){error="Xaero 缓存读取失败，使用服务端取图："+e.getClass().getSimpleName();scans.remove(key);return new Sample(RailMapPackets.Tile.failed(session,key,""),null);}
    }
    public void close(){heights.clear();colors.clear();loading.clear();attempted.clear();requested.clear();viewport=List.of();}
}
