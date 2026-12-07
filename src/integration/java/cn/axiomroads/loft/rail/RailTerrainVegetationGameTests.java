package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailTerrainVegetationGameTests {
    private static BlockPos origin(RailPlan plan){return BlockPos.containing(RailPlan.vec(plan.path.at(0)));}
    private static void world(GameTestHelper h,RailPlan plan) {
        var origin=origin(plan);
        for(int x=-10;x<=10;x++)for(int z=-3;z<=35;z++)for(int y=-4;y<=18;y++)RailVegetationGameTests.set(h,origin.offset(x,y,z),(y<0?Blocks.DIRT:Blocks.AIR).defaultBlockState());
        for(int z:new int[]{8,16,24}) {
            for(int y=0;y<5;y++)RailVegetationGameTests.set(h,origin.offset(0,y,z),Blocks.OAK_LOG.defaultBlockState());
            for(int x=-2;x<=2;x++)for(int dz=-2;dz<=2;dz++)RailVegetationGameTests.set(h,origin.offset(x,5,z+dz),Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE,1+Math.abs(x)+Math.abs(dz)));
        }
        RailVegetationGameTests.set(h,origin.offset(1,0,12),Blocks.DANDELION.defaultBlockState());
    }
    @GameTest(template="empty",timeoutTicks=200)
    public static void secondSurveyUsesClearedTreesButRetainsWoodStructuresAndWater(GameTestHelper h) {
        var req=RailVegetationGameTests.request(h,1800);var plan=new RailPlan(req);world(h,plan);var origin=origin(plan);
        var timber=origin.offset(1,3,2);RailVegetationGameTests.set(h,timber,Blocks.OAK_LOG.defaultBlockState());
        var wet=origin.offset(0,0,24);RailVegetationGameTests.set(h,wet,Blocks.MANGROVE_ROOTS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true));
        var config=RailTerrainGameTests.config();var raw=new RailTerrain.Scan(req,plan,config);while(!raw.done())raw.read(h.getLevel());
        var trees=new RailVegetation.Scan(plan,req.vegetation());while(!trees.done())trees.step(h.getLevel()::getBlockState);
        var cleared=new RailTerrain.Scan(req,plan,config);while(!cleared.done())cleared.read(h.getLevel(),pos->trees.cleared(pos,h.getLevel().getBlockState(pos)));
        h.assertTrue(trees.trees==3&&raw.kinds.get(15)==RailTerrain.Kind.CUT&&cleared.kinds.get(15)==RailTerrain.Kind.BED,"stage two did not remove the canopy/trunk obstruction");
        h.assertTrue(!trees.removals.containsKey(timber)&&cleared.kinds.get(1)==RailTerrain.Kind.CUT,"unconfirmed wood structure was ignored as terrain");
        h.assertTrue(trees.cleared(wet,h.getLevel().getBlockState(wet)).is(Blocks.WATER)&&cleared.selection().at(24)==RailTerrain.Kind.BRIDGE,"waterlogged roots lost water or water bridge classification");
        h.assertTrue(h.getLevel().getBlockState(origin.offset(0,2,16)).is(Blocks.OAK_LOG),"preview survey changed the world");h.succeed();
    }
    @GameTest(template="empty",batch="terrainVegetationQueued",timeoutTicks=1800)
    public static void twoStageSurveyRepeatBuildAndUnifiedUndoRedo(GameTestHelper h) {
        var req=RailVegetationGameTests.request(h,2000);var ref=new RailPlan(req);var player=RailTemplateGameTests.prepare(h,ref,"ACL_TwoStage21");world(h,ref);
        var root=origin(ref).offset(0,2,16);var flower=origin(ref).offset(1,0,12);var config=RailTerrainGameTests.config();
        RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2101,h.getLevel().dimension().location(),req,config),first->{
            h.assertTrue(first.token()!=null&&first.message().contains("3 棵树"),"two-stage survey failed: "+first.message());
            h.assertTrue(first.segments().stream().allMatch(s->s.kind()==RailTerrain.Kind.BED)&&h.getLevel().getBlockState(root).is(Blocks.OAK_LOG),"preview did not use post-clear terrain or mutated world");
            h.runAfterDelay(1,()->RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2102,h.getLevel().dimension().location(),req,config),second->{
                h.assertTrue(second.token()!=null&&!second.token().equals(first.token())&&second.segments().equals(first.segments()),"second two-stage survey changed or failed");
                h.runAfterDelay(1,()->RailTerrainQueue.build(player,new RailTerrainPackets.Build(2103,second.token(),h.getLevel().dimension().location()),built->{
                    h.assertTrue(built.success()&&h.getLevel().getBlockState(root).isAir()&&!h.getLevel().getBlockState(flower).is(Blocks.DANDELION),"two-stage build failed: "+built.message());
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(2104,1,h.getLevel().dimension().location(),null),undo->{
                        h.assertTrue(undo.success()&&h.getLevel().getBlockState(root).is(Blocks.OAK_LOG)&&h.getLevel().getBlockState(flower).is(Blocks.DANDELION),"unified undo failed: "+undo.message());
                        h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(2105,2,h.getLevel().dimension().location(),null),redo->{
                            h.assertTrue(redo.success()&&h.getLevel().getBlockState(root).isAir(),"unified redo failed: "+redo.message());h.runAfterDelay(100,h::succeed);
                        }));
                    }));
                }));
            }));
        });
    }
    @GameTest(template="empty",batch="terrainVegetationStale",timeoutTicks=1200)
    public static void savedVegetationIgnoresLaterChangesAndUndoRestoresLiveState(GameTestHelper h) {
        var req=RailVegetationGameTests.request(h,2400);var ref=new RailPlan(req);var player=RailTemplateGameTests.prepare(h,ref,"ACL_TreeStale21");
        world(h,ref);RailVegetationGameTests.grove(h,ref);var outside=RailVegetationGameTests.base(ref).offset(8,3,0);var config=RailTerrainGameTests.config();
        RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2110,h.getLevel().dimension().location(),req,config),survey->{
            h.assertTrue(survey.token()!=null,"tree stale survey failed: "+survey.message());
            RailVegetationGameTests.set(h,outside,Blocks.BIRCH_LOG.defaultBlockState());
            var newPlant=origin(ref).offset(3,0,4);RailVegetationGameTests.set(h,newPlant,Blocks.DANDELION.defaultBlockState());
            h.runAfterDelay(1,()->{
                RailTerrainQueue.build(player,new RailTerrainPackets.Build(2111,survey.token(),h.getLevel().dimension().location()),built->{
                    h.assertTrue(built.success()&&h.getLevel().getBlockState(outside).isAir(),"saved tree changed and build was rejected: "+built.message());
                    h.assertTrue(h.getLevel().getBlockState(newPlant).is(Blocks.DANDELION),"construction rescanned vegetation outside saved removals");
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(2113,1,h.getLevel().dimension().location(),null),undo->{
                        h.assertTrue(undo.success()&&h.getLevel().getBlockState(outside).is(Blocks.BIRCH_LOG),"undo restored old survey state instead of live birch: "+undo.message());
                        h.runAfterDelay(30,()->{
                            boolean rejected=false;try{RailTerrainQueue.build(player,new RailTerrainPackets.Build(2114,survey.token(),h.getLevel().dimension().location()),unused->{});}catch(IllegalArgumentException e){rejected=e.getMessage().contains("已失效");}
                            h.assertTrue(rejected&&!RailConstructionQueue.busy(),"already consumed survey token was reused");
                            RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2112,h.getLevel().dimension().location(),req,config),unused->{throw new IllegalStateException("cancelled survey replied");});
                            RailTerrainQueue.cancel(player.getUUID(),2112);
                            h.assertTrue(!RailTerrainQueue.busy()&&h.getLevel().getBlockState(outside).is(Blocks.BIRCH_LOG),"cancel removed vegetation");h.runAfterDelay(100,h::succeed);
                        });
                    }));
                });
                h.assertTrue(!RailTerrainQueue.busy()&&RailConstructionQueue.busy(),"saved vegetation triggered a second scan");
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=600)
    public static void sixHundredMetreVegetationScanFollowsCurveInsteadOfBoundingBox(GameTestHelper h) {
        var original=RailVegetationGameTests.request(h,2800);var start=original.controls().getFirst();
        var req=new RailRequest(java.util.List.of(start,start.add(new cn.axiomroads.loft.core.RailPath.V(0,0,300)),start.add(new cn.axiomroads.loft.core.RailPath.V(300,0,550))),original.base(),null,16,0,false,false,0,0,false,true,false).clearing(original.vegetation());
        var plan=new RailPlan(req);var scan=new RailVegetation.Scan(plan,req.vegetation());
        var emptyCorner=new BlockPos((int)Math.floor(start.x())+270,0,(int)Math.floor(start.z())+30);
        var visited=new java.util.HashSet<Long>();
        while(!scan.done())scan.step(pos->{visited.add(new BlockPos(pos.getX(),0,pos.getZ()).asLong());return Blocks.AIR.defaultBlockState();});
        h.assertTrue(plan.path.length()>600&&plan.path.length()<700,"test must exercise a 600m-class route");
        h.assertTrue(!visited.contains(emptyCorner.asLong()),"empty bounding-box corner was surveyed");
        h.assertTrue(visited.size()==scan.columns.size()&&visited.size()<300*550/8,"vegetation survey used the whole path bounding rectangle");
        for(double s=0;s<plan.path.length();s+=5) {
            var p=BlockPos.containing(RailPlan.vec(plan.path.at(s)));
            h.assertTrue(visited.contains(new BlockPos(p.getX(),0,p.getZ()).asLong()),"curve corridor has a sampling gap");
        }
        h.assertTrue(scan.reads>50_000&&scan.removals.isEmpty(),"air volume was confused with vegetation count");
        h.assertTrue(scan.progress().contains("累计检查")&&scan.progress().contains("预计清理 0 格"),"scan progress still conflates reads and removals");
        System.out.println("ACL curved vegetation corridor: "+Math.round(plan.path.length())+"m, "+visited.size()+" columns, "+scan.reads+" reads, 0 removals");h.succeed();
    }
}
