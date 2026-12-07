package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailVegetationGameTests {
    static RailRequest request(GameTestHelper h,int offset) {
        var p=RailPlan.point(h.absolutePos(new BlockPos(2300+offset,180,3000)).getCenter());
        var base=new RailTemplate("Vegetation test",List.of(new RailRequest.Seed(0,0,0,Blocks.STONE.defaultBlockState()),new RailRequest.Seed(1,0,0,Blocks.STONE.defaultBlockState()),new RailRequest.Seed(2,0,0,Blocks.STONE.defaultBlockState()),new RailRequest.Seed(1,1,0,AllBlocks.TRACK.getDefaultState())),3,1,List.of());
        return new RailRequest(List.of(p,p.add(new V(0,0,32))),base,null,16,0,false,false,0,0,false,true,false).clearing(new RailVegetation.Options(true,1,8));
    }
    static void set(GameTestHelper h,BlockPos p,BlockState s){h.getLevel().getChunk(p.getX()>>4,p.getZ()>>4);h.getLevel().setBlock(p,s,2|16);}
    static BlockPos base(RailPlan p){return BlockPos.containing(RailPlan.vec(p.path.at(0))).south(16);}
    static void grove(GameTestHelper h,RailPlan plan) {
        var b=base(plan);
        for(int x:new int[]{8,16}) {
            set(h,b.offset(x,-5,0),Blocks.DIRT.defaultBlockState());
            set(h,b.offset(x,-4,0),Blocks.MANGROVE_ROOTS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true));
            for(int y=-3;y<=12;y++)set(h,b.offset(x,y,0),Blocks.OAK_LOG.defaultBlockState());
        }
        for(int x=2;x<=22;x++)for(int z=-2;z<=2;z++) {
            int distance=Math.min(Math.abs(x-8),Math.abs(x-16))+Math.abs(z);
            if(distance>0&&distance<=6)set(h,b.offset(x,12,z),Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE,distance));
        }
        set(h,b.offset(0,4,0),Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT,true));
        set(h,b.offset(-2,-1,0),Blocks.DIRT.defaultBlockState());
        for(int y=0;y<=3;y++)set(h,b.offset(-2,y,0),Blocks.OAK_LOG.defaultBlockState());
        set(h,b.offset(2,-1,2),Blocks.DIRT.defaultBlockState());
        set(h,b.offset(2,0,2),Blocks.ROSE_BUSH.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.LOWER));
        set(h,b.offset(2,1,2),Blocks.ROSE_BUSH.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER));
    }
    static RailVegetation.Scan scan(GameTestHelper h,RailPlan p) {
        var scan=new RailVegetation.Scan(p,p.vegetation());int steps=0;
        while(!scan.done()) {
            scan.step(pos->{if(h.getLevel().isOutsideBuildHeight(pos))return Blocks.AIR.defaultBlockState();h.getLevel().getChunk(pos.getX()>>4,pos.getZ()>>4);return h.getLevel().getBlockState(pos);});
            h.assertTrue(++steps<500_000,"vegetation scan did not terminate");
        }
        scan.finish();return scan;
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void canopyIntrusionFindsWholeRootsAndPreservesNeighborOwnership(GameTestHelper h) {
        var req=request(h,0);var plan=new RailPlan(req);grove(h,plan);var b=base(plan);scan(h,plan);
        h.assertTrue(plan.vegetationTrees==1,"canopy intrusion selected the wrong tree count: "+plan.vegetationTrees);
        for(int y=-3;y<=12;y++)h.assertTrue(plan.blocks.get(b.offset(8,y,0)).isAir(),"outside-corridor trunk/root missed at "+y);
        h.assertTrue(plan.blocks.get(b.offset(8,-4,0)).is(Blocks.WATER),"waterlogged roots lost water");
        h.assertTrue(plan.blocks.get(b.offset(10,12,0)).isAir(),"owned crown outside footprint missed");
        for(var p:List.of(b.offset(16,0,0),b.offset(12,12,0),b.offset(15,12,0),b.offset(0,4,0),b.offset(-2,2,0),b.offset(8,-5,0)))h.assertTrue(!plan.vegetationBefore.containsKey(p),"neighbor, persistent leaves, wood structure or soil was selected: "+p);
        h.assertTrue(plan.vegetationBefore.containsKey(b.offset(2,0,2))&&plan.vegetationBefore.containsKey(b.offset(2,1,2)),"double flower left a half behind");
        h.assertTrue(h.getLevel().getBlockState(b.offset(8,0,0)).is(Blocks.OAK_LOG),"read-only scanner mutated world");
        h.assertTrue(plan.blocks.get(BlockPos.containing(RailPlan.vec(plan.path.at(0)))) .is(Blocks.STONE),"clearing overwrote planned bed");
        var buf=new FriendlyByteBuf(Unpooled.buffer());try{req.write(buf);h.assertTrue(req.equals(RailRequest.read(buf)),"vegetation options lost in packet");}finally{buf.release();}
        h.assertTrue(!req.clearing(RailVegetation.Options.OFF).vegetation().enabled(),"vegetation off not retained");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void vegetationLimitsAndStaleStateRejectBeforeWriting(GameTestHelper h) {
        var req=request(h,200);var plan=new RailPlan(req);grove(h,plan);var b=base(plan);scan(h,plan);
        var p=RailTemplateGameTests.prepare(h,new RailPlan(req),"ACL_VegStale15");
        set(h,b.offset(8,0,0),Blocks.DIAMOND_BLOCK.defaultBlockState());boolean failed=false;
        try{RailServer.preflight(p,plan);}catch(IllegalArgumentException ex){failed=ex.getMessage().contains("植被已变化");}
        h.assertTrue(failed&&h.getLevel().getBlockState(b.offset(8,1,0)).is(Blocks.OAK_LOG),"stale vegetation was accepted or partly removed");
        var large=new RailPlan(req);var origin=BlockPos.containing(RailPlan.vec(large.path.at(0)));var scanner=new RailVegetation.Scan(large,large.vegetation());int before=large.blocks.size();failed=false;
        try {while(!scanner.done())scanner.step(pos->pos.getX()==origin.getX()&&pos.getZ()==origin.getZ()&&pos.getY()>=origin.getY()-120&&pos.getY()<=origin.getY()+120?Blocks.OAK_LOG.defaultBlockState():Blocks.AIR.defaultBlockState());}
        catch(IllegalArgumentException ex){failed=ex.getMessage().contains("整树搜索范围");}
        h.assertTrue(failed&&large.blocks.size()==before&&large.vegetationBefore.isEmpty(),"giant tree limit silently cleared a partial tree");h.succeed();
    }
    @GameTest(template="empty",batch="vegetationQueued",timeoutTicks=1600)
    public static void queuedVegetationConstructionUndoRedoAndNoPartialFailure(GameTestHelper h) {
        var req=request(h,400);var plan=new RailPlan(req);var player=RailTemplateGameTests.prepare(h,plan,"ACL_VegQueue15");grove(h,plan);var b=base(plan);
        var root=b.offset(8,0,0);var crown=b.offset(10,12,0);var neighbor=b.offset(16,0,0);var wet=b.offset(8,-4,0);
        RailConstructionQueue.submit(player,new RailPackets.Command(710,0,h.getLevel().dimension().location(),req),built->{
            h.assertTrue(built.success(),"vegetation queued build failed: "+built.message());
            h.assertTrue(h.getLevel().getBlockState(root).isAir()&&h.getLevel().getBlockState(crown).isAir(),"queued build missed whole tree");
            h.assertTrue(h.getLevel().getBlockState(neighbor).is(Blocks.OAK_LOG)&&h.getLevel().getBlockState(wet).is(Blocks.WATER),"neighbor or root water changed");
            h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(711,1,h.getLevel().dimension().location(),null),undo->{
                h.assertTrue(undo.success(),"vegetation undo failed: "+undo.message());
                h.assertTrue(h.getLevel().getBlockState(root).is(Blocks.OAK_LOG)&&h.getLevel().getBlockState(crown).is(Blocks.OAK_LEAVES)&&h.getLevel().getBlockState(wet).is(Blocks.MANGROVE_ROOTS),"undo failed to restore roots/crown");
                h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(712,2,h.getLevel().dimension().location(),null),redo->{
                    h.assertTrue(redo.success()&&h.getLevel().getBlockState(root).isAir(),"vegetation redo failed: "+redo.message());
                    h.runAfterDelay(30,()->{
                        // A protected bounding constraint fails during scanning, before any plan block is written.
                        var failReq=request(h,650);var failPlan=new RailPlan(failReq);var end=BlockPos.containing(RailPlan.vec(failPlan.path.at(0)));
                        for(int y=-80;y<=120;y++)if(!h.getLevel().isOutsideBuildHeight(end.above(y)))set(h,end.above(y),Blocks.OAK_LOG.defaultBlockState());
                        RailConstructionQueue.submit(player,new RailPackets.Command(713,0,h.getLevel().dimension().location(),failReq),failure->{
                            h.assertTrue(!failure.success()&&h.getLevel().getBlockState(end).is(Blocks.OAK_LOG),"oversized tree queue failure wrote a partial route");
                            h.runAfterDelay(130,h::succeed);
                        });
                    });
                }));
            }));
        });
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void vegetationEnvelopeFollowsGradesAndTerrainTemplates(GameTestHelper h) {
        var req=request(h,1000);var r=new RailRequest(req.controls(),req.base(),null,16,0,false,true,40,0,false,true,false).clearing(req.vegetation());
        var plan=new RailPlan(r);var a=BlockPos.containing(RailPlan.vec(plan.path.offset(30,2,8)));set(h,a,Blocks.FERN.defaultBlockState());scan(h,plan);
        h.assertTrue(plan.vegetationBefore.containsKey(a),"grade vegetation envelope missed its upper end");
        var terrainReq=RailTerrainGameTests.request(h,1600).clearing(req.vegetation());var reference=new RailPlan(terrainReq);RailTerrainGameTests.world(h,terrainReq,reference);
        var terrainScan=new RailTerrain.Scan(terrainReq,reference,RailTerrainGameTests.config());while(!terrainScan.done())terrainScan.read(h.getLevel());
        var mixed=new RailPlan(terrainReq,terrainScan.selection());var flower=BlockPos.containing(RailPlan.vec(mixed.path.offset(45,4,2)));set(h,flower,Blocks.DANDELION.defaultBlockState());scan(h,mixed);
        h.assertTrue(mixed.vegetationBefore.containsKey(flower),"mixed bridge/tunnel envelope missed side vegetation");
        var hole=BlockPos.containing(RailPlan.vec(mixed.path.offset(80,0,4)));h.assertTrue(mixed.blocks.get(hole).isAir(),"vegetation planning damaged tunnel air mask");h.succeed();
    }
}
