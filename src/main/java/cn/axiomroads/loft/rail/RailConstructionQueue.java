package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import java.util.function.Consumer;
import static cn.axiomroads.loft.core.RailPath.require;

/** World writes stay on the server thread, with a bounded block budget per tick. */
public final class RailConstructionQueue {
    private static final TicketType<Long> TICKET=TicketType.create("acl_rail_construction",Long::compare);
    private static Job active;
    private RailConstructionQueue() {}
    public static void submit(ServerPlayer player,RailPackets.Command command,Consumer<RailPackets.Reply> reply) {
        require(active==null,"另一项铁路施工正在进行，请等待完成后再提交");
        require(!RailTerrainQueue.busy(),"地形勘测正在进行，请完成或取消后施工");
        RailServer.authorize(player,command.dimension());
        active=new Job(player,command,reply);
    }
    static void submitBatch(ServerPlayer player,RailPackets.Batch batch,Consumer<RailPackets.Reply> reply){
        require(active==null&&!RailTerrainQueue.busy(),"请等待当前施工或勘测完成");RailServer.authorize(player,batch.dimension());
        for(var r:batch.routes())for(var control:r.controls())require(control.finite()&&player.position().distanceToSqr(RailPlan.vec(control))<=4608.0*4608,"工程路径超出施工距离");
        var plan=RailBatch.compile(batch.routes());
        active=new Job(player,new RailPackets.Command(batch.id(),0,batch.dimension(),batch.routes().getFirst()),reply,plan);
    }
    static boolean busy(){return active!=null;}
    // The world is consistent during the 25-tick ticket grace period. Let map
    // queries see the live chunks before they begin unloading and saving.
    static boolean editing(){return active!=null&&active.settle<0;}
    static void submitSurveyed(ServerPlayer player,int id,RailRequest request,RailPlan plan,Consumer<RailPackets.Reply> reply) {
        require(active==null,"另一项铁路施工正在进行");
        active=new Job(player,new RailPackets.Command(id,0,player.serverLevel().dimension().location(),request),reply,plan);
    }
    public static void tick() {if(active!=null)active.tick();}
    public static void stop() {
        if(active!=null){if(!active.replied)active.fail(new IllegalArgumentException("服务器停止，未完成施工已回滚"));active.release();active=null;}
    }
    private static final class Job {
        final ServerPlayer player;final ServerLevel level;final RailPackets.Command command;final Consumer<RailPackets.Reply> reply;
        final List<ChunkPos> chunks;final Set<ChunkPos> tickets=new LinkedHashSet<>();RailPlan plan;boolean readDeck;final RailServer.HistoryAction history;
        RailVegetation.Scan vegetation;
        Map<BlockPos,BlockState> before;
        Iterator<Map.Entry<BlockPos,BlockState>> blocks;
        Iterator<Map.Entry<BlockPos,BlockState>> clearing;
        int loaded,written,ticks,settle=-1;boolean mutated,replied;
        Job(ServerPlayer player,RailPackets.Command command,Consumer<RailPackets.Reply> reply) {
            this(player,command,reply,null);
        }
        Job(ServerPlayer player,RailPackets.Command command,Consumer<RailPackets.Reply> reply,RailPlan surveyed) {
            this.player=player;this.level=player.serverLevel();this.command=command;this.reply=reply;
            Set<BlockPos> positions=new LinkedHashSet<>();
            if(command.action()==0) {
                history=null;
                for(var p:command.request().controls())require(p.finite()&&player.position().distanceToSqr(RailPlan.vec(p))<=4608.0*4608,"控制点超过施工距离 4608 格");
                plan=surveyed==null?new RailPlan(command.request()):surveyed;
                var placement=plan.placement();
                readDeck=surveyed==null&&command.request().separatePoles()&&(placement.bridge().enabled()&&placement.bridge().precise()||!placement.group().equals(RailSpanGroup.EMPTY));
                if(!readDeck)plan.validatePlacement();positions.addAll(plan.blocks.keySet());positions.addAll(plan.fakeTracks);positions.addAll(plan.strutFootprint);
                for(var p:RailBlockConnections.candidates(plan))if(!level.isOutsideBuildHeight(p)&&level.getWorldBorder().isWithinBounds(p))positions.add(p);
            } else {require(command.action()==1||command.action()==2,"未知操作");history=RailServer.historyAction(player,command.action(),command.dimension());plan=history.plan();positions.addAll(history.before().keySet());}
            if(plan.anchors().seam()!=null)for(var port:plan.anchors().seam().ports())positions.add(port.pos());
            positions.addAll(plan.posedCells.keySet());
            plan.placement().route().referencePositions(positions::add);
            for(var peer:plan.placement().group().peers())peer.referencePositions(positions::add);
            Set<ChunkPos> unique=new LinkedHashSet<>();
            for(var pos:positions){require(!level.isOutsideBuildHeight(pos)&&level.getWorldBorder().isWithinBounds(pos)&&level.mayInteract(player,pos),"施工区域超出建筑范围或受保护");require(player.position().distanceToSqr(pos.getCenter())<=4608.0*4608,"施工区域超过 4608 格");unique.add(new ChunkPos(pos));}
            if(readDeck)for(var cell:plan.posedCells.keySet())for(int dx:new int[]{-8,0,8})for(int dz:new int[]{-8,0,8})
                unique.add(new ChunkPos(cell.offset(dx,0,dz)));
            require(unique.size()<=4096,"施工区块超过 4096 个，请简化线路");chunks=List.copyOf(unique);
            if(!readDeck&&command.action()==0&&plan.vegetation().enabled()&&!plan.vegetationPrepared)vegetation=new RailVegetation.Scan(plan,plan.vegetation());
        }
        void tick() {
            try {
                if(settle>=0){if(--settle<=0){release();active=null;}return;}
                RailServer.authorize(player,command.dimension());
                if(player.isRemoved())throw new IllegalArgumentException("玩家已离线，施工取消");
                long until=System.nanoTime()+8_000_000;
                int count=0;
                while(loaded<chunks.size()&&count++<2&&System.nanoTime()<until) {
                    var chunk=chunks.get(loaded++);level.getChunkSource().addRegionTicket(TICKET,chunk,2,chunk.toLong());tickets.add(chunk);level.getChunk(chunk.x,chunk.z);
                }
                if(loaded<chunks.size()){progress("准备区块 "+loaded+" / "+chunks.size());return;}
                if(readDeck){
                    plan=new RailPlan(command.request(),null,level);plan.validatePlacement();readDeck=false;
                    var expected=command.request().placement().group().signature();
                    require(expected==0||expected==plan.spanSignature(),"支承面已变化，请重新预览网架");
                    if(plan.vegetation().enabled())vegetation=new RailVegetation.Scan(plan,plan.vegetation());
                }
                if(vegetation!=null&&!plan.vegetationPrepared) {
                    int[] newChunks={0};int budget=4096;
                    while(!vegetation.done()&&budget-->0&&System.nanoTime()<until) {
                        if(!vegetation.step(pos->{
                            if(level.isOutsideBuildHeight(pos))return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                            require(level.getWorldBorder().isWithinBounds(pos)&&level.mayInteract(player,pos),"植被清理超出边界或受到保护");
                            require(player.position().distanceToSqr(pos.getCenter())<=4608.0*4608,"整树清理区域超过 4608 格");
                            var chunk=new ChunkPos(pos);
                            if(!tickets.contains(chunk)) {
                                if(newChunks[0]++>=1)return null;
                                require(tickets.size()<4096,"植被清理区块超过上限，请分段施工");
                                level.getChunkSource().addRegionTicket(TICKET,chunk,2,chunk.toLong());tickets.add(chunk);level.getChunk(chunk.x,chunk.z);
                            }
                            return level.getBlockState(pos);
                        }))break;
                    }
                    if(!vegetation.done()){progress(vegetation.progress());return;}
                    vegetation.finish();return;
                }
                if(before==null) {
                    if(history!=null)RailServer.checkHistory(player,command.action(),history);
                    before=command.action()==1?history.before():RailServer.preflight(player,plan);
                    // Pin external endpoints also captured by native connection undo.
                    for(var pos:before.keySet()){var chunk=new ChunkPos(pos);if(tickets.add(chunk))level.getChunkSource().addRegionTicket(TICKET,chunk,2,chunk.toLong());}
                    mutated=true;
                    if(command.action()==1)RailServer.disconnect(level,plan);
                    else if(before instanceof RailSnapshot saved)saved.detach(level);
                    if(command.action()!=1)clearing=plan.vegetationBefore.entrySet().iterator();
                    blocks=command.action()==1?before.entrySet().iterator():plan.blocks.entrySet().stream().sorted(Comparator.comparingInt(e->plan.pwNodes.containsKey(e.getKey())?1:0)).iterator();return;
                }
                if(clearing!=null) {
                    count=0;
                    while(clearing.hasNext()&&count++<1024&&System.nanoTime()<until) {
                        var e=clearing.next();var replacement=RailVegetation.replacement(e.getValue());
                        RailSnapshot.replace(level,e.getKey(),replacement);
                        require(level.getBlockState(e.getKey()).equals(replacement),"服务器拒绝清理植被："+e.getKey().toShortString());
                    }
                    if(clearing.hasNext()){progress("先行清理整树与草木");return;}
                    clearing=null;return;
                }
                count=0;
                while(blocks.hasNext()&&count++<1024&&System.nanoTime()<until) {
                    var e=blocks.next();
                    if(command.action()==1) {
                        if(before instanceof RailSnapshot saved)saved.restoreBlockAndTrack(level,e.getKey(),e.getValue());
                        else RailSnapshot.restoreBlock(level,e.getKey(),e.getValue());
                    } else RailServer.placeBlock(level,plan,e.getKey(),e.getValue());
                    boolean deferred=command.action()==1?RailTemplate.isStrut(e.getValue().getBlock()):plan.strutNodes.contains(e.getKey());
                    require(deferred||level.getBlockState(e.getKey()).getBlock()==e.getValue().getBlock(),"服务器拒绝放置："+e.getKey().toShortString());written++;
                }
                if(blocks.hasNext()){progress("铺设方块 "+written+" / "+plan.blocks.size());return;}
                if(command.action()==1) {
                    if(before instanceof RailSnapshot saved)saved.restoreEntities(level);
                    RailServer.finishHistory(player,1);success("已撤销线路、接触网、填隙、隧道挖空和植被清理。");return;
                }
                RailServer.finishApply(level,plan);
                if(command.action()==2)RailServer.finishHistory(player,2);else RailServer.remember(player,command.dimension(),plan,before);
                if(plan.designRequest().pavingExisting()){success(plan.bedSummary());return;}
                success("已铺设 "+plan.routeCount+" 条路径、"+String.format(Locale.ROOT,"%.1f",plan.totalLength)+" 米线路、"+plan.curves.size()+" 段轨道、"+(plan.wires.size()+plan.terminalWires.size()+plan.pwWires.size())+" 段连线；"+(plan.vegetation().enabled()?"整树清理 "+plan.vegetationTrees+" 棵／植被 "+plan.vegetationBefore.size()+" 格，未确认树根或树冠的木结构 "+plan.vegetationSkipped+" 组未扩展清理；":"")+"曲线已保留，可用铁路撤销。");
            } catch(RuntimeException|LinkageError error){fail(error);}
        }
        void progress(String message){if(ticks++%20==0)player.displayClientMessage(net.minecraft.network.chat.Component.literal("铁路施工："+message),true);}
        void success(String message){
            if(command.action()!=1&&!plan.bridgeSummary().isEmpty())message+=" "+plan.bridgeSummary()+"。";
            // The edit and its history are committed. A closed connection must not roll them back.
            replied=true;settle=25;
            try{
                reply.accept(new RailPackets.Reply(command.id(),true,message,RailServer.continuation(player),command.dimension()));
                RailTrackService.tracksChanged(level,plan);
            }catch(RuntimeException|LinkageError failure){
                org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").warn("Rail edit committed, client update failed",failure);
            }
        }
        void fail(Throwable error) {
            if(mutated&&before!=null)try{
                RailServer.remove(level,plan,before);
                if(command.action()==1) {
                    if(before instanceof RailSnapshot saved)saved.detach(level);
                    for(var e:plan.blocks.entrySet().stream().sorted(Comparator.comparingInt(e->plan.pwNodes.containsKey(e.getKey())?1:0)).toList())RailServer.placeBlock(level,plan,e.getKey(),e.getValue());
                    RailServer.finishApply(level,plan);
                }
            }catch(RuntimeException|LinkageError rollback){error.addSuppressed(rollback);}
            org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").error("Rail construction failed",error);
            if(!replied){var message="施工未完成："+Objects.toString(error.getMessage(),error.getClass().getSimpleName());reply.accept(new RailPackets.Reply(command.id(),false,message.substring(0,Math.min(1800,message.length()))));}
            replied=true;settle=25;
        }
        void release(){for(var chunk:tickets)level.getChunkSource().removeRegionTicket(TICKET,chunk,2,chunk.toLong());}
    }
}
