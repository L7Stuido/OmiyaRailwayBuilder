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
    private int refresh;
    int scans,samples;
    void begin(){refresh++;visited.clear();}
    void end(){chunks.keySet().retainAll(visited);}
    void collect(Level level,LevelChunk chunk,boolean visible,Set<BlockPos> nodes,Set<RailMapScreen.TrackPair> seen,List<List<V>> lines){
        long key=chunk.getPos().toLong();
        visited.add(key);
        var entry=chunks.get(key);
        if(entry==null||entry.chunk!=chunk){entry=new Entry(chunk);chunks.put(key,entry);}
        entry.connections.keySet().retainAll(chunk.getBlockEntities().keySet());
        for(var be:chunk.getBlockEntities().values()){
            if(!(be instanceof TrackBlockEntity track))continue;
            var links=track.getConnections();
            var cached=entry.connections.computeIfAbsent(track.getBlockPos(),ignored->new HashMap<>());
            cached.keySet().retainAll(links.keySet());
            for(var pair:links.entrySet()){
                var from=track.getBlockPos();var to=pair.getKey();
                nodes.add(from);
                if(!seen.add(RailMapScreen.TrackPair.of(from,to)))continue;
                var connection=pair.getValue();var curve=cached.get(to);
                if(curve==null||curve.source()!=connection){
                    var primary=connection.primary?connection:connection.secondary();
                    var path=new ArrayList<V>();int steps=Math.clamp((int)Math.ceil(primary.getLength()/2),2,256);
                    for(int i=0;i<=steps;i++)path.add(RailPlan.point(primary.getPosition((double)i/steps)));
                    curve=new Curve(connection,List.copyOf(path));cached.put(to,curve);samples++;
                }
                lines.add(curve.samples());
            }
        }
        if(!visible)return;
        // Refresh a staggered slice for hand-laid tracks without block entities.
        if(entry.scanned<0||entry.scanned!=refresh&&Math.floorMod(refresh+chunk.getPos().x+3*chunk.getPos().z,5)==0){
            var ordinary=new ArrayList<List<V>>();
            chunk.findBlocks(s->s.getBlock() instanceof ITrackBlock,(pos,state)->{
                var track=(ITrackBlock)state.getBlock();var at=RailPlan.point(pos.getBottomCenter());
                for(var axis:track.getTrackAxes(level,pos,state)){
                    var half=RailPlan.point(axis).mul(.5);ordinary.add(List.of(at.sub(half),at.add(half)));
                }
            });
            entry.ordinary=List.copyOf(ordinary);entry.scanned=refresh;scans++;
        }
        lines.addAll(entry.ordinary);
    }
}
