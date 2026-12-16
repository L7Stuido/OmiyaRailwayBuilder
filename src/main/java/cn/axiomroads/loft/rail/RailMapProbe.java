package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.rail.RailMapPackets.TrackQuery;
import cn.axiomroads.loft.rail.RailMapPackets.TrackResult;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

final class RailMapProbe {
    private final RailMapTiles tiles;
    final RailTrackView tracks;
    private final Set<ChunkPos> complete=new HashSet<>();
    private final Deque<ChunkPos> queue=new ArrayDeque<>();
    private List<ChunkPos> pending=List.of();
    private final Map<BlockPos,RailTrackView.Track> incoming=new HashMap<>();
    private RailTrackScan target;
    private int delay,sequence,total;
    private boolean changed;
    String status="";

    RailMapProbe(RailMapTiles tiles){
        this.tiles=tiles;
        tracks=new RailTrackView(Minecraft.getInstance().level,new HashMap<>());
        RailMapPackets.tracks=this::receive;
        RailMapPackets.trackChanges=this::invalidate;
    }
    private boolean enabled(){
        return tiles.valid()&&Minecraft.getInstance().getConnection().hasChannel(TrackQuery.TYPE);
    }
    private void send(List<ChunkPos> chunks){
        PacketDistributor.sendToServer(new TrackQuery(tiles.session,++sequence,tiles.dimension,chunks));
    }
    private void invalidate(RailMapPackets.TrackChange change){
        if(!tiles.valid()||!tiles.dimension.equals(change.dimension()))return;
        var dirty=new HashSet<>(change.chunks());
        if(!Collections.disjoint(pending,dirty)){
            // A reply in flight may still describe the pre-edit world.
            if(enabled())send(List.of());
            queue.addAll(pending);
            pending=List.of();incoming.clear();
        }
        var queued=new HashSet<>(queue);
        dirty.removeIf(chunk->!complete.contains(chunk)&&!queued.contains(chunk));
        if(dirty.isEmpty())return;
        complete.removeAll(dirty);
        tracks.remote().keySet().removeIf(pos->dirty.contains(new ChunkPos(pos)));
        queue.removeIf(dirty::contains);
        for(var chunk:dirty)queue.addFirst(chunk);
        changed=true;
    }
    void refresh(){
        if(!pending.isEmpty()&&enabled())send(List.of());
        complete.clear();tracks.remote().clear();
        target=null;incoming.clear();pending=List.of();queue.clear();changed=true;
    }
    void close(){
        refresh();RailMapPackets.tracks=r->{};RailMapPackets.trackChanges=t->{};
    }
    boolean tick(RailTrackScan scan){
        if(!scan.equals(target)){
            target=scan;delay=7;status="";
        }else if(delay>0&&--delay==0){
            if(!enabled()){status="仅本地实轨";return false;}
            if(!pending.isEmpty())send(List.of());
            pending=List.of();incoming.clear();queue.clear();
            var chunks=scan.chunks();
            total=chunks.size();
            var wanted=new HashSet<>(chunks);
            complete.retainAll(wanted);
            tracks.remote().keySet().removeIf(pos->!wanted.contains(new ChunkPos(pos)));
            for(var chunk:chunks)if(!complete.contains(chunk))queue.add(chunk);
            changed=true;
        }
        if(delay==0&&pending.isEmpty()&&!queue.isEmpty()){
            var batch=new ArrayList<ChunkPos>();
            while(!queue.isEmpty()&&batch.size()<TrackQuery.BATCH)batch.add(queue.remove());
            pending=List.copyOf(batch);
            send(pending);
            status="实轨 "+(100*complete.size()/total)+"%";
        }
        boolean update=changed;changed=false;return update;
    }
    private void receive(TrackResult result){
        if(!tiles.valid()||!tiles.session.equals(result.session())||sequence!=result.sequence()||pending.isEmpty())return;
        for(var track:result.entries())incoming.put(track.pos(),track);
        if(!result.done())return;
        if(result.error().isEmpty()){
            tracks.remote().putAll(incoming);complete.addAll(pending);
            changed=true;
            if(queue.isEmpty())status="";
        }else{
            queue.clear();status=result.error();
        }
        pending=List.of();incoming.clear();
    }
}
