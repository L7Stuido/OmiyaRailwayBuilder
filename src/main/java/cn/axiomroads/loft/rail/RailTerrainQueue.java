package cn.axiomroads.loft.rail;

import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import java.util.*;
import java.util.function.Consumer;
import static cn.axiomroads.loft.core.RailPath.require;

/** Server-thread incremental survey; construction consumes that saved result once. */
public final class RailTerrainQueue {
    static final int STEP_BUDGET=32_768;
    /** Raw world samples are reused by both stages; clearing is applied afterwards. */
    static final class ReadCache implements java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> {
        private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<net.minecraft.world.level.block.state.BlockState> states=new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
        private final java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> reader;
        private final int limit;int reads,hits;
        ReadCache(java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> reader){this(reader,524_288);}
        ReadCache(java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> reader,int limit){this.reader=reader;this.limit=limit;}
        public net.minecraft.world.level.block.state.BlockState apply(net.minecraft.core.BlockPos pos) {
            long key=pos.asLong();var state=states.get(key);if(state!=null){hits++;return state;}
            state=reader.apply(pos);if(state!=null){reads++;if(states.size()<limit)states.put(key,state);}return state;
        }
        int size(){return states.size();}
    }
    record Metrics(double length,int ticks,long elapsedNanos,int vegetationChecks,int terrainChecks,int worldReads,int cacheHits,int coordinateCalculations,int coldLoads) {}
    static Metrics lastMetrics;
    private static final TicketType<Long> TICKET=TicketType.create("acl_terrain",Long::compare);
    private record Saved(UUID token,int id,ServerLevel level,RailRequest request,RailTerrain.Selection selection,RailVegetation.Result vegetation,long expires) {}
    private static final Map<UUID,Saved> saved=new LinkedHashMap<>();
    private static Job active;
    public static boolean busy(){return active!=null;}
    public static void survey(ServerPlayer p,RailTerrainPackets.Survey s,Consumer<RailTerrainPackets.Result> reply) {
        require(RailPackets.available(),"服务端缺少铁路依赖");RailServer.authorize(p,s.dimension());
        require(!RailConstructionQueue.busy(),"施工正在进行，请完成后勘测");
        if(active!=null&&active.player.getUUID().equals(p.getUUID())){active.release();active=null;}
        require(active==null,"另一位玩家正在勘测，请稍后重试");
        for(var v:s.request().controls())require(v.finite()&&p.position().distanceToSqr(RailPlan.vec(v))<=4608.0*4608,"勘测控制点超过 4608 格");
        s.config().validate(s.request());saved.remove(p.getUUID());
        long started=System.nanoTime();var reference=new RailPlan(s.request());
        active=new Job(p,s.id(),s.request(),s.config(),reference,reply,started);
    }
    public static void build(ServerPlayer p,RailTerrainPackets.Build b,Consumer<RailPackets.Reply> reply) {
        RailServer.authorize(p,b.dimension());require(active==null&&!RailConstructionQueue.busy(),"其他勘测或施工尚未结束");
        var old=saved.get(p.getUUID());require(old!=null&&old.token.equals(b.token())&&old.level==p.serverLevel()&&old.expires>p.serverLevel().getGameTime(),"地形勘测已失效，请重新勘测");
        old.selection.validate();
        var plan=new RailPlan(old.request,old.selection);plan.validatePlacement();
        if(old.vegetation!=null)old.vegetation.apply(plan,true);
        RailConstructionQueue.submitSurveyed(p,b.id(),old.request,plan,reply);
        saved.remove(p.getUUID());
    }
    public static void cancel(UUID owner,int id) {
        if(active!=null&&active.player.getUUID().equals(owner)&&(id<0||id==active.id)){active.release();active=null;}
        var s=saved.get(owner);if(s!=null&&(id<0||s.id==id))saved.remove(owner);
    }
    public static void stop(){if(active!=null)active.release();active=null;saved.clear();}
    public static void tick(){if(active!=null)active.tick();}
    private static final class Job {
        final ServerPlayer player;final ServerLevel level;final int id;final RailRequest request;final RailTerrain.Config config;final RailPlan reference;
        final RailTerrain.Scan scan;final Consumer<RailTerrainPackets.Result> report;
        RailVegetation.Scan vegetation;RailVegetation.Result cleared;int vegetationReads,loadedThisTick;
        RailEarthworks slopes;
        RailTerrain.Selection selection;
        final ReadCache cache;final long started;int elapsedTicks,coldLoads;
        ChunkPos lastChunk;
        final LinkedHashSet<ChunkPos> tickets=new LinkedHashSet<>();int ticks;
        Job(ServerPlayer p,int id,RailRequest request,RailTerrain.Config config,RailPlan reference,Consumer<RailTerrainPackets.Result> report,long started) {
            player=p;level=p.serverLevel();this.id=id;this.request=request;this.config=config;this.reference=reference;this.report=report;this.started=started;scan=new RailTerrain.Scan(request,reference,config);cache=new ReadCache(level::getBlockState);
            var a=RailFootprint.bounds(reference);var b=RailFootprint.templates(request,config);
            vegetation=request.vegetation().enabled()?new RailVegetation.Scan(reference,request.vegetation(),new RailFootprint.Bounds(Math.min(a.left(),b.left()),Math.max(a.right(),b.right()),Math.min(a.bottom(),b.bottom()),Math.max(a.top(),b.top()))):null;
        }
        void tick() {
            try {
                RailServer.authorize(player,level.dimension().location());require(!player.isRemoved(),"玩家离线，勘测取消");
                long deadline=System.nanoTime()+4_000_000;int budget=STEP_BUDGET;loadedThisTick=0;elapsedTicks++;
                if(vegetation!=null) {
                    while(!vegetation.done()&&budget-->0&&System.nanoTime()<deadline) {
                        if(!vegetation.step(this::read))break;
                    }
                    if(!vegetation.done()){progress("第一阶段："+vegetation.progress());return;}
                    vegetationReads+=vegetation.reads;require(vegetationReads<=12_000_000,"沿线及续接护坡植被累计检查超过 1200 万次，请分段施工");
                    var next=vegetation.result();var removals=new LinkedHashMap<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState>();
                    if(cleared!=null)removals.putAll(cleared.removals());removals.putAll(next.removals());
                    require(removals.size()<=200_000,"线路及护坡植被清理超过 20 万格，请分段施工");
                    cleared=new RailVegetation.Result(removals,(cleared==null?0:cleared.trees())+next.trees(),(cleared==null?0:cleared.skipped())+next.skipped());
                    vegetation=null;return;
                }
                while(!scan.done()&&budget-->0&&System.nanoTime()<deadline) {
                    if(!scan.step(level,this::read))break;
                }
                if(!scan.done()){progress("第二阶段：清理后地形 "+scan.index+" / "+scan.count+" 米断面");return;}
                if(selection==null)selection=scan.selection();
                if(config.earthworks()!=null) {
                    if(slopes==null)slopes=new RailEarthworks(request,reference.path,selection);
                    while(!slopes.done()&&System.nanoTime()<deadline) {
                        var missing=slopes.missing(scan::covered);
                        if(!missing.isEmpty()) {
                            for(var probe:missing)require(probe.low()>=level.getMinBuildHeight()&&probe.high()<level.getMaxBuildHeight(),"护坡续接到世界高度边界仍未接地，请调整坡面单元或线路高度");
                            scan.extend(missing);selection=null;
                            if(request.vegetation().enabled())vegetation=new RailVegetation.Scan(reference,expandedVegetation(missing));
                            progress("护坡按地形续接勘测 · "+scan.surfaces.size()+" 列");return;
                        }else slopes.step(selection.surface(),null);
                    }
                    if(!slopes.done()){progress("护坡按地形续接勘测 · "+scan.surfaces.size()+" 列");return;}
                }
                selection.surface().checkTransport();
                var value=new Saved(UUID.randomUUID(),id,level,request,selection,cleared,level.getGameTime()+12000);
                saved.put(player.getUUID(),value);while(saved.size()>4)saved.remove(saved.keySet().iterator().next());
                lastMetrics=new Metrics(reference.path.length(),elapsedTicks,System.nanoTime()-started,vegetationReads,scan.reads,cache.reads,cache.hits,scan.coordinateCalculations,coldLoads);
                org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").info("Terrain survey metrics: {}",lastMetrics);
                report.accept(new RailTerrainPackets.Result(id,value.token,(cleared==null?"":"两阶段勘测完成，预计清理 "+cleared.trees()+" 棵树／"+cleared.removals().size()+" 格植被；")+selection.summary()+String.format(Locale.ROOT,"；耗时 %.1f 秒",lastMetrics.elapsedNanos()/1e9),selection.segments(),selection.surface()));
                release();active=null;
            }catch(RuntimeException|LinkageError e){org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").error("Terrain survey failed",e);report.accept(new RailTerrainPackets.Result(id,null,RailTerrainPackets.message(e),List.of()));release();active=null;}
        }
        net.minecraft.world.level.block.state.BlockState read(net.minecraft.core.BlockPos pos) {
            if(level.isOutsideBuildHeight(pos))return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
            // Permission and range checks also run on cache hits, on the live player.
            return load(pos)?cleared(pos,cache.apply(pos)):null;
        }
        net.minecraft.world.level.block.state.BlockState cleared(net.minecraft.core.BlockPos pos,net.minecraft.world.level.block.state.BlockState state) {
            return cleared!=null&&cleared.removals().containsKey(pos)?RailVegetation.replacement(cleared.removals().get(pos)):state;
        }
        List<RailTerrainSurface.Probe> expandedVegetation(List<RailTerrainSurface.Probe> probes) {
            var result=new LinkedHashMap<Long,RailTerrainSurface.Probe>();int margin=request.vegetation().margin();
            for(var p:probes)for(int dx=-margin;dx<=margin;dx++)for(int dz=-margin;dz<=margin;dz++) {
                int x=p.x()+dx,z=p.z()+dz,low=Math.max(level.getMinBuildHeight(),p.low()-1),high=Math.min(level.getMaxBuildHeight()-1,p.high()+request.vegetation().above());
                long key=RailTerrainSurface.key(x,z);var old=result.get(key);
                result.put(key,new RailTerrainSurface.Probe(x,z,old==null?low:Math.min(low,old.low()),old==null?high:Math.max(high,old.high()),p.station()));
            }
            return List.copyOf(result.values());
        }
        void progress(String text){if(ticks++%20==0)player.displayClientMessage(net.minecraft.network.chat.Component.literal("地形勘测 · "+text),true);}
        boolean load(net.minecraft.core.BlockPos pos) {
            require(level.getWorldBorder().isWithinBounds(pos)&&level.mayInteract(player,pos),"勘测／整树清理超出世界边界或受保护");
            require(player.distanceToSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5)<=4608.0*4608,"勘测／整树清理区域超过 4608 格");
            if(lastChunk!=null&&lastChunk.x==(pos.getX()>>4)&&lastChunk.z==(pos.getZ()>>4))return true;
            var chunk=new ChunkPos(pos);
            if(!tickets.contains(chunk)) {
                // Already resident chunks need no cold-generation throttle. The
                // old rule spent an entire tick on each ticket re-acquisition.
                if(!level.hasChunkAt(pos)){if(loadedThisTick>=1)return false;loadedThisTick++;coldLoads++;}
                level.getChunkSource().addRegionTicket(TICKET,chunk,2,chunk.toLong());tickets.add(chunk);level.getChunk(chunk.x,chunk.z);
                if(tickets.size()>64){var first=tickets.iterator().next();level.getChunkSource().removeRegionTicket(TICKET,first,2,first.toLong());tickets.remove(first);}
            }else {tickets.remove(chunk);tickets.add(chunk);}
            lastChunk=chunk;
            return true;
        }
        void release(){for(var c:tickets)level.getChunkSource().removeRegionTicket(TICKET,c,2,c.toLong());tickets.clear();}
    }
}
