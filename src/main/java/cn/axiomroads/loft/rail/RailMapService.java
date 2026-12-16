package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.Key;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Bounded, asynchronous, read-only tile sampling. No synchronous chunk generation. */
public final class RailMapService {
    private static final TicketType<Long> TICKET=TicketType.create("acl_map",Long::compare);
    private static final Map<UUID,Work> jobs=new LinkedHashMap<>();
    private RailMapService() {}
    public static void request(ServerPlayer player,RailMapPackets.Request request,Consumer<RailMapPackets.Tile> reply) {
        RailServer.authorize(player,request.dimension());
        if(request.keys().isEmpty()){
            var old=jobs.get(player.getUUID());
            if(old!=null&&old.request.session().equals(request.session()))cancelTerrain(player.getUUID());
            return;
        }
        if(request.load()&&request.keys().stream().anyMatch(k->k.step()>4))throw new IllegalArgumentException("请放大地图后加载远处区块（采样间距不超过 4m）");
        for(var k:request.keys()) {
            double x=k.originX()+k.span()/2.0,z=k.originZ()+k.span()/2.0;
            if(Math.hypot(x-player.getX(),z-player.getZ())>4608+k.span())throw new IllegalArgumentException("地图取图范围超过玩家周围 4608m");
        }
        if(!jobs.containsKey(player.getUUID())&&jobs.size()>=4)throw new IllegalArgumentException("地图取图繁忙，请稍后刷新");
        cancelTerrain(player.getUUID());
        if(!request.keys().isEmpty())jobs.put(player.getUUID(),new Work(player,request,reply));
    }
    private static void cancelTerrain(UUID player){var job=jobs.remove(player);if(job!=null)job.close();}
    public static void cancel(UUID player){cancelTerrain(player);RailTrackService.cancel(player);}
    public static void stop(){RailTrackService.stop();for(var job:jobs.values())job.close();jobs.clear();}
    public static void tick() {
        RailTrackService.tick();
        if(jobs.isEmpty())return;
        // Map exploration yields to authoritative railway work.
        if(RailTerrainQueue.busy()||RailConstructionQueue.busy())return;
        long deadline=System.nanoTime()+2_000_000;
        for(var it=jobs.entrySet().iterator();it.hasNext();) {
            var work=it.next().getValue();
            try {
                RailServer.authorize(work.player,work.level.dimension().location());
                if(work.player.isRemoved())throw new IllegalArgumentException("地图会话已结束");
                if(work.advance(deadline)){work.close();it.remove();}
            }catch(RuntimeException e){work.fail(RailTerrainPackets.message(e));work.close();it.remove();}
            if(System.nanoTime()>=deadline)break;
        }
        // Round-robin even when the first owner exhausts the global time slice.
        if(jobs.size()>1){var first=jobs.entrySet().iterator().next();var key=first.getKey();var value=first.getValue();jobs.remove(key);jobs.put(key,value);}
    }
    private static final class Work {
        final ServerPlayer player;final ServerLevel level;final RailMapPackets.Request request;final Consumer<RailMapPackets.Tile> reply;
        final ArrayDeque<Key> keys;TileJob active;
        Work(ServerPlayer p,RailMapPackets.Request r,Consumer<RailMapPackets.Tile> reply){player=p;level=p.serverLevel();request=r;this.reply=reply;keys=new ArrayDeque<>(new LinkedHashSet<>(r.keys()));}
        boolean advance(long deadline) {
            if(active==null){if(keys.isEmpty())return true;active=new TileJob(this,keys.removeFirst());}
            if(active.advance(deadline)){reply.accept(active.result());active.close();active=null;}
            return active==null&&keys.isEmpty();
        }
        void fail(String message){if(active!=null)reply.accept(RailMapPackets.Tile.failed(request.session(),active.key,message));for(var k:keys)reply.accept(RailMapPackets.Tile.failed(request.session(),k,message));}
        void close(){if(active!=null)active.close();}
    }
    private static final class TileJob {
        final Work work;final Key key;final short[] ground=new short[RailMapGeometry.SAMPLES],water=ground.clone();final byte[] flags=new byte[ground.length];
        final Iterator<Map.Entry<ChunkPos,List<Integer>>> chunks;
        Map.Entry<ChunkPos,List<Integer>> current;int sample,waiting;
        ChunkAccess chunk;ChunkPos ticket;CompletableFuture<ChunkResult<ChunkAccess>> future;
        TileJob(Work work,Key key) {
            this.work=work;this.key=key;Arrays.fill(ground,RailMapGeometry.UNKNOWN);Arrays.fill(water,RailMapGeometry.UNKNOWN);
            var groups=new LinkedHashMap<ChunkPos,List<Integer>>();
            for(int i=0;i<ground.length;i++){int x=key.originX()+i%33*key.step(),z=key.originZ()+i/33*key.step();if(allowed(x,z))groups.computeIfAbsent(new ChunkPos(x>>4,z>>4),k->new ArrayList<>()).add(i);}
            chunks=groups.entrySet().iterator();
        }
        boolean advance(long deadline) {
            int budget=1024;
            while(budget-->0&&System.nanoTime()<deadline) {
                if(current==null){if(!chunks.hasNext())return true;current=chunks.next();sample=0;waiting=0;
                    // Recheck before acquiring a ticket, including after the player moves.
                    if(current.getValue().stream().noneMatch(i->allowed(key.originX()+i%33*key.step(),key.originZ()+i/33*key.step()))){current=null;continue;}
                    chunk=work.level.getChunkSource().getChunkNow(current.getKey().x,current.getKey().z);}
                if(chunk==null) {
                    if(!work.request.load()){current=null;continue;}
                    if(future==null) {
                        ticket=current.getKey();work.level.getChunkSource().addRegionTicket(TICKET,ticket,0,ticket.toLong());
                        future=work.level.getChunkSource().getChunkFuture(ticket.x,ticket.z,ChunkStatus.FULL,true);
                        return false;
                    }
                    if(!future.isDone()){if(++waiting>1200)throw new IllegalArgumentException("远处区块加载超时，可放大后重试");return false;}
                    chunk=future.join().orElse(null);
                    if(chunk==null)throw new IllegalArgumentException("远处区块无法加载，请刷新地图");
                }
                read(current.getValue().get(sample++));
                if(sample==current.getValue().size()){release();current=null;chunk=null;}
            }
            return false;
        }
        void read(int i) {
            int x=key.originX()+i%33*key.step(),z=key.originZ()+i/33*key.step();
            var pos=new BlockPos.MutableBlockPos(x,0,z);
            if(!allowed(x,z))return;
            int top=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x&15,z&15);
            for(int y=top;y>=work.level.getMinBuildHeight()&&top-y<96;y--) {
                pos.setY(y);if(!work.level.mayInteract(work.player,pos))return;
                var state=chunk.getBlockState(pos);
                if(!state.getFluidState().isEmpty()) {if(water[i]==RailMapGeometry.UNKNOWN)water[i]=(short)(y+1);flags[i]|=2;}
                if(!RailMapData.solidGround(state,pos))continue;
                ground[i]=(short)(y+1);flags[i]|=1;return;
            }
            flags[i]|=4; // Unknown bare ground after a bounded descent, never invent terrain.
        }
        RailMapPackets.Tile result(){return new RailMapPackets.Tile(work.request.session(),key,ground,water,flags,"");}
        boolean allowed(int x,int z){var pos=new BlockPos(x,0,z);return Math.hypot(x-work.player.getX(),z-work.player.getZ())<=4608&&work.level.getWorldBorder().isWithinBounds(pos)&&work.level.mayInteract(work.player,pos);}
        void release(){if(ticket!=null)work.level.getChunkSource().removeRegionTicket(TICKET,ticket,0,ticket.toLong());ticket=null;future=null;}
        void close(){release();}
    }
}
