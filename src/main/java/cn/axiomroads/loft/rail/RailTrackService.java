package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.rail.RailMapPackets.TrackQuery;
import cn.axiomroads.loft.rail.RailMapPackets.TrackResult;
import cn.axiomroads.loft.rail.RailTrackView.Track;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import static cn.axiomroads.loft.core.RailPath.require;

/** A map may have one outstanding batch. Disk reads never request a chunk ticket. */
final class RailTrackService {
    private static final LinkedHashMap<UUID,Job> jobs=new LinkedHashMap<>();

    static void tracksChanged(net.minecraft.server.level.ServerLevel level,RailPlan plan){
        if(plan.nodes.isEmpty())return;
        var chunks=plan.nodes.keySet().stream().map(ChunkPos::new).distinct().toList();
        for(var viewer:level.players()){
            if(!viewer.connection.hasChannel(RailMapPackets.TrackChange.TYPE)||!viewer.hasPermissions(2)
                ||!(viewer.isCreative()||viewer.isSpectator()))continue;
            var visible=chunks.stream().filter(chunk->
                Math.hypot(chunk.getMiddleBlockX()-viewer.getX(),chunk.getMiddleBlockZ()-viewer.getZ())<=4620
                &&level.mayInteract(viewer,chunk.getMiddleBlockPosition(0))).toList();
            if(!visible.isEmpty())viewer.connection.send(new RailMapPackets.TrackChange(level.dimension().location(),visible));
        }
    }

    static void request(ServerPlayer player,TrackQuery query,Consumer<TrackResult> reply){
        var id=player.getUUID();
        if(query.chunks().isEmpty()){
            var job=jobs.get(id);
            if(job!=null&&job.query.session().equals(query.session()))cancel(id);
            return;
        }
        RailServer.authorize(player,query.dimension());
        require(jobs.size()<4||jobs.containsKey(id),"实轨探测繁忙，稍后重试");
        require(query.chunks().size()<=TrackQuery.BATCH,"实轨请求过大");
        jobs.put(id,new Job(player,query,reply));
    }
    static void cancel(UUID id){jobs.remove(id);}
    static void stop(){jobs.clear();}
    static void tick(){
        if(jobs.isEmpty()||RailTerrainQueue.busy()||RailConstructionQueue.editing())return;
        long deadline=System.nanoTime()+2_000_000;
        int remaining=jobs.size();
        while(remaining-->0&&System.nanoTime()<deadline){
            var entry=jobs.pollFirstEntry();
            var job=entry.getValue();
            if(job.player.isRemoved())continue;
            try{
                RailServer.authorize(job.player,job.query.dimension());
                if(!job.advance(deadline))jobs.put(entry.getKey(),job);
            }catch(RuntimeException error){job.send(true,RailTerrainPackets.message(error));}
        }
    }

    private record Pending(ChunkPos pos,CompletableFuture<Optional<CompoundTag>> saved){}
    private static final class Job {
        final ServerPlayer player;
        final TrackQuery query;
        final Consumer<TrackResult> reply;
        final Queue<Pending> pending=new ArrayDeque<>();
        final List<Track> tracks=new ArrayList<>();
        int next,units;
        Job(ServerPlayer player,TrackQuery query,Consumer<TrackResult> reply){
            this.player=player;this.query=query;this.reply=reply;
        }
        boolean advance(long deadline){
            var level=player.serverLevel();
            var source=level.getChunkSource();
            while(next<query.chunks().size()&&pending.size()<96&&System.nanoTime()<deadline){
                var pos=query.chunks().get(next++);
                var center=pos.getMiddleBlockPosition(0);
                if(Math.hypot(center.getX()-player.getX(),center.getZ()-player.getZ())>4620||
                    !level.getWorldBorder().isWithinBounds(pos)||!level.mayInteract(player,center))continue;
                var chunk=source.getChunkNow(pos.x,pos.z);
                if(chunk!=null)collect(RailTrackScan.live(chunk));
                else pending.add(new Pending(pos,source.chunkMap.read(pos)));
            }
            while(!pending.isEmpty()&&pending.peek().saved.isDone()&&System.nanoTime()<deadline){
                var read=pending.remove();
                var live=source.getChunkNow(read.pos.x,read.pos.z);
                if(live!=null)collect(RailTrackScan.live(live));
                else read.saved.join().ifPresent(tag->collect(RailTrackScan.saved(read.pos,tag)));
            }
            boolean done=next==query.chunks().size()&&pending.isEmpty();
            if(done||!tracks.isEmpty())send(done,"");
            return done;
        }
        void collect(List<Track> entries){
            var level=player.serverLevel();
            for(var entry:entries){
                var pos=entry.pos();
                if(!level.getWorldBorder().isWithinBounds(pos)||!level.mayInteract(player,pos)
                    ||Math.hypot(pos.getX()-player.getX(),pos.getZ()-player.getZ())>4608)continue;
                int cost=1+entry.links().size()*32;
                require(cost<=4096,"实轨节点连接数量超限");
                if(units+cost>4096)send(false,"");
                units+=cost;tracks.add(entry);
            }
        }
        void send(boolean done,String error){
            reply.accept(new TrackResult(query.session(),query.sequence(),List.copyOf(tracks),done,error));
            tracks.clear();units=0;
        }
    }
}
