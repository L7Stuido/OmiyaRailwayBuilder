package cn.axiomroads.loft.road;

import com.moulberry.axiom.ClientEvents;
import com.moulberry.axiom.packets.SupportedProtocol;
import com.moulberry.axiom.world_modification.Dispatcher;
import it.unimi.dsi.fastutil.longs.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import static cn.axiomroads.loft.road.RoadProject.*;

/** A per-calculation snapshot. Only the client thread reads chunks. Each section is fetched once. */
final class RoadScan {
    private final ClientLevel level;
    private final RoadClient client;
    private final Design input;
    private final Long2ObjectMap<PalettedContainer<BlockState>> sections=new Long2ObjectOpenHashMap<>();
    private final LongSet missing=new LongOpenHashSet();
    private boolean localOnly;

    RoadScan(ClientLevel level,RoadClient client,Design input){
        this.level=level;
        this.client=client;
        this.input=input;
    }

    RoadClient.Preview calculate(boolean automatic){
        Design measured=input;
        if(automatic){
            do{
                measured=RoadDiscovery.discover(input,this::read);
            }while(fetchMissing());
        }
        Plan plan=RoadPlanner.plan(measured);
        Map<BlockPos,BlockState> openings;
        do{
            openings=Roadside.openings(measured,plan,this::read);
        }while(fetchMissing());
        return new RoadClient.Preview(measured,plan,openings,localOnly);
    }

    private BlockState read(BlockPos pos){
        if(level.isOutsideBuildHeight(pos))return Blocks.AIR.defaultBlockState();
        long section=BlockPos.asLong(pos.getX()>>4,pos.getY()>>4,pos.getZ()>>4);
        var states=sections.get(section);
        if(states!=null)return states.get(pos.getX()&15,pos.getY()&15,pos.getZ()&15);
        if(!sections.containsKey(section))missing.add(section);
        return Blocks.AIR.defaultBlockState();
    }

    // The first pass requests just the drawn corridor. Further reads follow the
    // measured old centre line and fixtures, rather than a square around every pen point.
    private boolean fetchMissing(){
        if(missing.isEmpty())return false;
        var batch=new LongOpenHashSet(missing);
        missing.clear();
        var response=new CompletableFuture<Long2ObjectMap<PalettedContainer<BlockState>>>();
        Minecraft.getInstance().execute(()->{
            if(response.isDone()||!client.valid()||client.design!=input){
                response.cancel(false);
                return;
            }
            try{
                var data=new Long2ObjectOpenHashMap<PalettedContainer<BlockState>>();
                var remote=new LongOpenHashSet();
                for(long key:batch){
                    var section=BlockPos.of(key);
                    var chunk=level.getChunkSource().getChunkNow(section.getX(),section.getZ());
                    if(chunk==null){
                        remote.add(key);
                        continue;
                    }
                    var local=chunk.getSection(level.getSectionIndexFromSectionY(section.getY()));
                    data.put(key,local.hasOnlyAir()?null:local.getStates().copy());
                }
                if(remote.isEmpty())response.complete(data);
                else if(ClientEvents.serverSupportsProtocol(SupportedProtocol.REQUEST_CHUNK)){
                    Dispatcher.requestChunkData(LongSet.of(),remote,false,(entities,states)->{
                        if(response.isDone())return;
                        if(!states.keySet().containsAll(remote)){
                            response.completeExceptionally(new IllegalStateException("既有路勘测缺少区块，请靠近后重试或关闭自动识别"));
                            return;
                        }
                        data.putAll(states);
                        response.complete(data);
                    });
                }else{
                    // Preserve local preview on servers without remote Axiom support.
                    localOnly=true;
                    for(long key:remote)data.put(key,null);
                    response.complete(data);
                }
            }catch(RuntimeException ex){
                response.completeExceptionally(ex);
            }
        });
        try{
            sections.putAll(response.get(15,TimeUnit.SECONDS));
            return true;
        }catch(InterruptedException ex){
            response.cancel(false);
            Thread.currentThread().interrupt();
            throw new CancellationException();
        }catch(TimeoutException ex){
            response.cancel(false);
            throw new IllegalStateException("勘测超时，请重试或关闭自动识别");
        }catch(ExecutionException ex){
            throw new IllegalStateException(ex.getCause().getMessage(),ex.getCause());
        }
    }
}
