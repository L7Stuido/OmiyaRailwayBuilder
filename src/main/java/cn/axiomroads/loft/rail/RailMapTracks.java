package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.content.trains.track.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import java.util.*;

/** Chunk lifetimes are owned by the open map. Native curve objects are replaced when connections are edited. */
final class RailMapTracks {
    private record Curve(BezierConnection source,List<V> samples){}
    private static final class Entry {
        final LevelChunk chunk;
        Entry(LevelChunk chunk){this.chunk=chunk;}
        final Map<BlockPos,Map<BlockPos,Curve>> connections=new HashMap<>();
        List<List<V>> ordinary=List.of();
        int scanned=-1000;
    }
    private final Map<Long,Entry> chunks=new HashMap<>();
    private final Set<Long> visited=new HashSet<>();
    private final Map<BezierConnection,List<V>> remoteCurves=new WeakHashMap<>();
    private int refresh;
    int scans,samples;
    void begin(){refresh++;visited.clear();}
    void end(){chunks.keySet().retainAll(visited);}
    private List<V> sample(BezierConnection connection){
        var primary=connection.primary?connection:connection.secondary();
        var path=new ArrayList<V>();int steps=Math.clamp((int)Math.ceil(primary.getLength()/2),2,256);
        for(int i=0;i<=steps;i++)path.add(RailPlan.point(primary.getPosition((double)i/steps)));
        samples++;
        return List.copyOf(path);
    }
    private static void ordinary(Level level,BlockPos pos,net.minecraft.world.level.block.state.BlockState state,List<List<V>> lines){
        var track=(ITrackBlock)state.getBlock();var at=RailPlan.point(pos.getBottomCenter());
        for(var axis:track.getTrackAxes(level,pos,state)){
            var half=RailPlan.point(axis).mul(.5);lines.add(List.of(at.sub(half),at.add(half)));
        }
    }
    void remote(RailTrackView view,RailTrackScan scan,Set<BlockPos> nodes,Set<RailMapScreen.TrackPair> seen,List<List<V>> lines){
        for(var track:view.remote().values()){
            var pos=track.pos();
            if(!scan.contains(pos)||view.loaded(pos))continue;
            if(!track.links().isEmpty())nodes.add(pos);
            for(var pair:track.links().entrySet()){
                if(seen.add(RailMapScreen.TrackPair.of(pos,pair.getKey())))
                    lines.add(remoteCurves.computeIfAbsent(pair.getValue(),this::sample));
            }
            if(track.links().isEmpty())ordinary(view.world(),pos,track.state(),lines);
        }
    }
    void collect(Level level,LevelChunk chunk,boolean visible,RailTrackScan scan,Set<BlockPos> nodes,Set<RailMapScreen.TrackPair> seen,List<List<V>> lines){
        long key=chunk.getPos().toLong();
        visited.add(key);
        var entry=chunks.get(key);
        if(entry==null||entry.chunk!=chunk){entry=new Entry(chunk);chunks.put(key,entry);}
        entry.connections.keySet().retainAll(chunk.getBlockEntities().keySet());
        for(var be:chunk.getBlockEntities().values()){
            if(!(be instanceof TrackBlockEntity track)||!scan.contains(track.getBlockPos()))continue;
            var links=track.getConnections();
            var cached=entry.connections.computeIfAbsent(track.getBlockPos(),ignored->new HashMap<>());
            cached.keySet().retainAll(links.keySet());
            for(var pair:links.entrySet()){
                var from=track.getBlockPos();var to=pair.getKey();
                nodes.add(from);
                if(!seen.add(RailMapScreen.TrackPair.of(from,to)))continue;
                var connection=pair.getValue();var curve=cached.get(to);
                if(curve==null||curve.source()!=connection){
                    curve=new Curve(connection,sample(connection));cached.put(to,curve);
                }
                lines.add(curve.samples());
            }
        }
        if(!visible)return;
        // Refresh a staggered slice for hand-laid tracks without block entities.
        if(entry.scanned<0||entry.scanned!=refresh&&Math.floorMod(refresh+chunk.getPos().x+3*chunk.getPos().z,5)==0){
            var ordinary=new ArrayList<List<V>>();
            chunk.findBlocks(s->s.getBlock() instanceof ITrackBlock,(pos,state)->ordinary(level,pos,state,ordinary));
            entry.ordinary=List.copyOf(ordinary);entry.scanned=refresh;scans++;
        }
        for(var line:entry.ordinary){
            var center=line.getFirst().lerp(line.getLast(),.5);
            if(scan.contains(BlockPos.containing(center.x(),center.y(),center.z())))lines.add(line);
        }
    }
}
