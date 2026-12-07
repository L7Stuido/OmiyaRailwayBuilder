package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.*;
import java.util.*;
import java.util.function.Function;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailSurveyPerformanceGameTests {
    private static RailRequest route(V start) {
        return new RailRequest(List.of(start,start.add(new V(0,0,250)),start.add(new V(180,0,440))),
            RailTerrainGameTests.template("Survey benchmark",false,false,false),null,16,0,false,false,0,0,false,true,false)
            .clearing(new RailVegetation.Options(true,2,8));
    }
    private static RailFootprint.Bounds bounds(RailPlan reference,RailRequest request,RailTerrain.Config config) {
        var a=RailFootprint.bounds(reference);var b=RailFootprint.templates(request,config);
        return new RailFootprint.Bounds(Math.min(a.left(),b.left()),Math.max(a.right(),b.right()),Math.min(a.bottom(),b.bottom()),Math.max(a.top(),b.top()));
    }

    @GameTest(template="empty",timeoutTicks=600)
    public static void fiveHundredMetreCacheMatchesUncachedVegetationAndTerrain(GameTestHelper h) {
        var request=route(new V(-300.5,100.5,-600.5));var plan=new RailPlan(request);var config=RailTerrainGameTests.config();
        h.assertTrue(plan.path.length()>480&&plan.path.length()<550,"benchmark must exercise a 500m-class route");
        var special=new HashMap<BlockPos,BlockState>();
        for(double station:new double[]{64,200,400}) {
            var root=BlockPos.containing(RailPlan.vec(plan.path.at(station)));
            for(int y=0;y<5;y++)special.put(root.above(y),Blocks.OAK_LOG.defaultBlockState());
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)special.put(root.offset(x,5,z),Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE,1+Math.abs(x)+Math.abs(z)));
            special.put(root.offset(2,0,2),Blocks.FERN.defaultBlockState());
        }
        Function<BlockPos,BlockState> world=p->special.getOrDefault(p,p.getY()<100?(p.getZ()>-350&&p.getZ()<-330?Blocks.WATER:Blocks.DIRT).defaultBlockState():Blocks.AIR.defaultBlockState());
        var cache=new RailTerrainQueue.ReadCache(world);
        var plainTrees=new RailVegetation.Scan(plan,request.vegetation(),bounds(plan,request,config));
        var cachedTrees=new RailVegetation.Scan(plan,request.vegetation(),bounds(plan,request,config));
        long start=System.nanoTime();
        while(!plainTrees.done())plainTrees.step(world);
        while(!cachedTrees.done())cachedTrees.step(cache);
        h.assertTrue(plainTrees.result().equals(cachedTrees.result())&&cachedTrees.trees==3,"cache changed whole-tree/plant removal decisions");
        var plain=new RailTerrain.Scan(request,plan,config);var cached=new RailTerrain.Scan(request,plan,config);
        while(!plain.done())plain.read(h.getLevel(),p->plainTrees.cleared(p,world.apply(p)));
        while(!cached.done())cached.read(h.getLevel(),p->cachedTrees.cleared(p,cache.apply(p)));
        h.assertTrue(plain.hash==cached.hash&&plain.selection().equals(cached.selection()),"cached two-stage survey changed its exact samples or selection");
        h.assertTrue(cached.water.cardinality()>0&&cachedTrees.removals.size()>=90,"benchmark must cover water and three complete trees with their ground plants: water="+cached.water.cardinality()+", removals="+cachedTrees.removals.size());
        int checks=cachedTrees.reads+cached.reads;
        h.assertTrue(cache.reads+cache.hits==checks&&cache.hits>checks*15/100,"two-stage cache failed to reuse at least 15% of sampled states");
        h.assertTrue(cached.coordinateCalculations==cached.count*(cached.right-cached.left+1)&&cached.coordinateCalculations<cached.reads/20,"terrain geometry was recalculated per height voxel");
        h.assertTrue(cache.size()<=524_288,"survey retained an unbounded block cache");
        var corner=new BlockPos(-130,0,-570);
        h.assertTrue(!cachedTrees.columns.containsKey(corner.asLong()),"optimization expanded corridor into the endpoint bounding rectangle");
        System.out.printf(Locale.ROOT,"ACL 500m two-stage benchmark: length=%.1fm checks=%d worldReads=%d reused=%d (%.1f%%), terrainCoordinateCalculations=%d vs old=%d, comparisonCpuMs=%.1f%n",plan.path.length(),checks,cache.reads,cache.hits,100.0*cache.hits/checks,cached.coordinateCalculations,2*cached.reads,(System.nanoTime()-start)/1e6);
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void deferredReadDoesNotAdvanceColumnAndCacheIsBounded(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,8100,8);var reference=new RailPlan(request);
        // An earthworks column would read the heightmap. Passing no level proves
        // a deferred voxel does not perform that read or force-load its chunk.
        var config=RailCivilGameTests.config(RailCivilGameTests.earth(),null,null,2,64,2);
        var scan=new RailTerrain.Scan(request,reference,config);var position=scan.position();
        for(int i=0;i<4;i++)h.assertTrue(!scan.step(null,p->null)&&scan.position().equals(position)&&scan.reads==0&&!scan.columnStarted,"deferred terrain column advanced or touched world height");
        final int[] calls={0};
        var deferred=new RailTerrainQueue.ReadCache(p->++calls[0]==1?null:Blocks.STONE.defaultBlockState(),2);
        h.assertTrue(deferred.apply(position)==null&&deferred.size()==0,"pending read was cached as a block");
        h.assertTrue(deferred.apply(position).is(Blocks.STONE)&&deferred.apply(position).is(Blocks.STONE)&&calls[0]==2,"deferred read was not retried exactly once");
        for(int x=1;x<=32;x++)deferred.apply(position.east(x));
        h.assertTrue(deferred.size()==2&&deferred.apply(position).is(Blocks.STONE),"cache exceeded its cap or discarded admitted data");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=200)
    public static void cachedWholeTreeOwnershipAndClearingOverlayStayIdentical(GameTestHelper h) {
        var request=RailVegetationGameTests.request(h,8100);var plan=new RailPlan(request);RailVegetationGameTests.grove(h,plan);
        var plain=new RailVegetation.Scan(plan,request.vegetation());var cached=new RailVegetation.Scan(plan,request.vegetation());
        Function<BlockPos,BlockState> world=p->h.getLevel().isOutsideBuildHeight(p)?Blocks.AIR.defaultBlockState():h.getLevel().getBlockState(p);
        var cache=new RailTerrainQueue.ReadCache(world);
        while(!plain.done())plain.step(world);while(!cached.done())cached.step(cache);
        h.assertTrue(cached.result().equals(plain.result())&&cached.trees==1,"cache changed roots, neighbour ownership, persistent leaves or unsupported timber detection");
        var root=RailVegetationGameTests.base(plan).offset(8,-4,0);
        h.assertTrue(cache.apply(root).is(Blocks.MANGROVE_ROOTS)&&cached.cleared(root,cache.apply(root)).is(Blocks.WATER),"stage two did not overlay saved clearing after raw state reuse");
        h.assertTrue(cache.hits>0&&cache.reads<cached.reads,"tree phases did not reuse repeated reads");h.succeed();
    }

    @GameTest(template="empty",batch="surveyPerformance500",timeoutTicks=800)
    public static void loadedFiveHundredMetreQueueReportsActualWorkAndTiming(GameTestHelper h) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(24500,130,9500)).getCenter());var request=route(start);var plan=new RailPlan(request);
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_SurveyPerf24");var config=RailTerrainGameTests.config();
        var vegetation=new RailVegetation.Scan(plan,request.vegetation(),bounds(plan,request,config));
        var resident=new HashSet<ChunkPos>();
        for(long key:vegetation.columns.keySet())resident.add(new ChunkPos(BlockPos.of(key)));
        for(var chunk:resident)h.getLevel().getChunk(chunk.x,chunk.z);
        RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2490,h.getLevel().dimension().location(),request,config),result->{
            h.assertTrue(result.token()!=null,"500m warm queue failed: "+result.message());
            var metrics=RailTerrainQueue.lastMetrics;
            h.assertTrue(metrics!=null&&metrics.length()>480&&metrics.cacheHits()>0&&metrics.coordinateCalculations()<metrics.terrainChecks()/20,"queue did not execute optimized two-stage scan: "+metrics);
            h.assertTrue(result.message().contains("耗时"),"survey completion omitted measured duration");
            int oldBudgetFloor=(metrics.vegetationChecks()+4095)/4096+(metrics.terrainChecks()+4095)/4096;
            System.out.printf(Locale.ROOT,"ACL warm 500m queue: ticks=%d elapsed=%.3fs, old4096BudgetFloor=%d ticks, coldLoads=%d, worldReads=%d, cacheHits=%d%n",metrics.ticks(),metrics.elapsedNanos()/1e9,oldBudgetFloor,metrics.coldLoads(),metrics.worldReads(),metrics.cacheHits());
            h.runAfterDelay(1,()->{RailTerrainQueue.cancel(player.getUUID(),2490);h.runAfterDelay(100,h::succeed);});
        });
    }
}
