package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.Key;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.BlockTags;
import xaero.map.WorldMapSession;
import xaero.map.MapProcessor;
import xaero.map.region.MapRegion;
import java.util.*;

/** Xaero World Map 1.45 surface cache bridge. No server chunk requests or direct file writes. */
public final class RailXaeroMap implements RailMapSource {
    private static final int SURFACE=Integer.MAX_VALUE;
    private final Map<Key,Scan> scans=new HashMap<>();
    private final Set<Long> attempted=new HashSet<>(),requested=new HashSet<>();
    private final Set<MapRegion> loading=Collections.newSetFromMap(new IdentityHashMap<>());
    private List<Key> viewport=List.of();private String error="";private Object identity;
    private record Context(Object session,Object world,Object dim,String multiworld) {}
    private static final class Scan {
        final short[] ground=new short[RailMapGeometry.SAMPLES],water=new short[RailMapGeometry.SAMPLES];final byte[] flags=new byte[RailMapGeometry.SAMPLES];int index;
        Scan(){Arrays.fill(ground,RailMapGeometry.UNKNOWN);Arrays.fill(water,RailMapGeometry.UNKNOWN);}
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
    public void retain(List<Key> keys){if(!viewport.equals(keys)){viewport=List.copyOf(keys);scans.keySet().retainAll(keys);attempted.clear();requested.clear();}}
    public String status(){return !error.isEmpty()?error:identity==null?"等待 Xaero 当前世界地表缓存":"Xaero 地表缓存优先（不限玩家距离），待读区域 "+loading.size();}
    public RailMapPackets.Tile read(UUID session,Key key,long deadline) {
        try {
            var p=processor();if(p==null)return null;
            loading.removeIf(r->r.getLoadState()!=0&&r.getLoadState()!=1&&!r.reloadHasBeenRequested());
            var scan=scans.computeIfAbsent(key,k->new Scan());int loads=0;
            while(scan.index<RailMapGeometry.SAMPLES&&System.nanoTime()<deadline) {
                int i=scan.index++,x=key.originX()+i%33*key.step(),z=key.originZ()+i/33*key.step();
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
                    var tile=chunk.getTile((x>>4)&3,(z>>4)&3);
                    var block=tile==null?null:tile.getBlock(x&15,z&15);
                    if(block!=null&&(tile.isLoaded()||tile.wasWrittenOnce())&&tile.getWrittenCaveStart()==SURFACE) {
                        var state=block.getState();if(state==null||state.isAir())continue;
                        int h=block.getHeight();boolean plant=state.is(BlockTags.LEAVES)||state.is(BlockTags.LOGS)||state.canBeReplaced();
                        if(!plant&&state.getFluidState().isEmpty()&&h<32766&&h>Short.MIN_VALUE){scan.ground[i]=(short)(h+1);scan.flags[i]=1|RailMapData.CACHE;}
                        boolean water=!state.getFluidState().isEmpty();var overlays=block.getOverlays();if(overlays!=null)for(var o:overlays)if(o.isWater()){water=true;break;}
                        if(water&&block.getTopHeight()<32766){scan.water[i]=(short)(block.getTopHeight()+1);scan.flags[i]|=2|RailMapData.CACHE;}
                    } else if(tile==null) {
                        int h=chunk.getLeafTexture().getHeight(x&63,z&63);
                        if(h!=Short.MAX_VALUE&&h>Short.MIN_VALUE&&h<32766){scan.ground[i]=(short)(h+1);scan.flags[i]=1|RailMapData.CACHE;}
                    }
                }
            }
            if(scan.index<RailMapGeometry.SAMPLES)return null;
            scans.remove(key);return new RailMapPackets.Tile(session,key,scan.ground,scan.water,scan.flags,"");
        }catch(RuntimeException|LinkageError e){error="Xaero 缓存读取失败，使用服务端取图："+e.getClass().getSimpleName();scans.remove(key);return RailMapPackets.Tile.failed(session,key,"");}
    }
    public void close(){scans.clear();loading.clear();attempted.clear();requested.clear();viewport=List.of();}
}
