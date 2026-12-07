package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailTerrainGameTests {
    static RailTemplate template(String name,boolean tunnel,boolean bridge,boolean electrical) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int z=0;z<16;z++)for(int x=0;x<7;x++)seeds.add(new RailRequest.Seed(x,0,z,(bridge?Blocks.BRICKS:Blocks.STONE).defaultBlockState()));
        seeds.add(new RailRequest.Seed(3,1,0,AllBlocks.TRACK.getDefaultState()));
        if(tunnel)for(int z=0;z<16;z++){for(int x:new int[]{0,6})for(int y=1;y<=10;y++)seeds.add(new RailRequest.Seed(x,y,z,Blocks.STONE_BRICKS.defaultBlockState()));for(int x=1;x<6;x++)seeds.add(new RailRequest.Seed(x,10,z,Blocks.STONE_BRICKS.defaultBlockState()));}
        if(electrical)seeds.add(new RailRequest.Seed(3,7,0,net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState()));
        return new RailTemplate(name,seeds,7,16,List.of());
    }
    static RailRequest request(GameTestHelper h,int off) {var start=RailPlan.point(h.absolutePos(new BlockPos(1500+off,180,1500)).getCenter());return new RailRequest(List.of(start,start.add(new V(0,0,96))),template("Bed",false,false,true),null,16,0,false,false,0,0,true,true,false);}
    static RailTerrain.Config config(){return new RailTerrain.Config(template("Bridge",false,true,false),template("Tunnel",true,false,false),8);}
    static void world(GameTestHelper h,RailRequest req,RailPlan plan) {
        var scan=new RailTerrain.Scan(req,plan,config());var start=BlockPos.containing(RailPlan.vec(plan.path.at(0)));
        for(int x=-8;x<=8;x++)for(int z=-2;z<=98;z++)for(int y=-17;y<=15;y++) {
            var pos=start.offset(x,y,z);var state=Blocks.AIR.defaultBlockState();
            if(z<32&&y<0||z>=64)state=Blocks.STONE.defaultBlockState();h.getLevel().setBlock(pos,state,2|16);
        }
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void terrainClassifiesAllWidthsInheritsUnknownAndCodecs(GameTestHelper h) {
        var req=request(h,0);var plan=new RailPlan(req);world(h,req,plan);
        for(int coordinate:new int[]{-20_000_000,-2015886,2015886,20_000_000}) {
            var start=new V(coordinate+.5,120.5,coordinate+.5);
            var far=new RailRequest(List.of(start,start.add(new V(0,0,96))),req.base(),null,16,0,false,false,0,0,true,true,false);
            var coverage=new RailTerrain.Scan(far,new RailPlan(far),config());
            for(int i=0;i<coverage.count;i++){coverage.index=i;h.assertTrue(coverage.position().getZ()==coordinate+i+1,"metre survey skipped a large-coordinate boundary cell: "+coordinate+" station="+i);}
        }
        var scan=new RailTerrain.Scan(req,plan,config());while(!scan.done())scan.read(h.getLevel());
        var selection=scan.selection();selection.validate();
        h.assertTrue(selection.at(10)==RailTerrain.Kind.BED&&selection.at(45)==RailTerrain.Kind.BRIDGE&&selection.at(80)==RailTerrain.Kind.TUNNEL,"bed/bridge/tunnel classification wrong: "+selection.summary());
        var buffer=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {var packet=new RailTerrainPackets.Survey(5,h.getLevel().dimension().location(),req,config());RailTerrainPackets.Survey.CODEC.encode(buffer,packet);h.assertTrue(packet.equals(RailTerrainPackets.Survey.CODEC.decode(buffer)),"terrain template packet lost data");}finally{buffer.release();}
        var p=BlockPos.containing(RailPlan.vec(plan.path.offset(10,-3,3)));h.getLevel().setBlock(p,Blocks.CHEST.defaultBlockState(),2|16);
        var changed=new RailTerrain.Scan(req,plan,config());while(!changed.done())changed.read(h.getLevel());
        h.assertTrue(scan.hash!=changed.hash&&changed.kinds.contains(RailTerrain.Kind.UNKNOWN)&&changed.selection().at(10)==RailTerrain.Kind.BED&&changed.selection().segments().stream().noneMatch(s->s.kind()==RailTerrain.Kind.UNKNOWN),"special block was not scanned or failed to inherit adjacent bed");
        h.succeed();
    }
    @GameTest(template="empty",batch="terrainQueued",timeoutTicks=1200)
    public static void terrainSurveySavedResultCombinedBuildUndoRedoAndCancel(GameTestHelper h) {
        var req=request(h,500);var ref=new RailPlan(req);var p=RailTemplateGameTests.prepare(h,ref,"ACL_Terrain14");world(h,req,ref);
        var alignedConfig=new RailTerrain.Config(RailTerrainAlignmentGameTests.shifted(template("Bridge frame",false,true,true),3,7,4),RailTerrainAlignmentGameTests.shifted(template("Tunnel frame",true,false,true),2,4,5),8);
        RailTerrainQueue.survey(p,new RailTerrainPackets.Survey(601,h.getLevel().dimension().location(),req,alignedConfig),result->{
            h.assertTrue(result.token()!=null,"survey failed: "+result.message());
            var selection=new RailTerrain.Selection(alignedConfig,result.segments());selection.validate();var plan=new RailPlan(req,selection);plan.validatePlacement();
            var hole=BlockPos.containing(RailPlan.vec(plan.path.offset(80,0,4)));
            var bedObstacle=BlockPos.containing(RailPlan.vec(plan.path.offset(10,0,4)));
            var bridgeObstacle=BlockPos.containing(RailPlan.vec(plan.path.offset(45,0,4)));
            var pier=BlockPos.containing(RailPlan.vec(plan.path.offset(45,0,0)));
            h.assertTrue(plan.blocks.get(hole).isAir(),"tunnel air mask missing");h.assertTrue(plan.blocks.get(pier).is(Blocks.BRICKS),"bridge template missing");
            h.assertTrue(plan.curves.size()==ref.curves.size()&&plan.wires.size()==ref.wires.size(),"template seams duplicated rail/electrical graph");
            var change=BlockPos.containing(RailPlan.vec(ref.path.offset(10,0,-2)));h.getLevel().setBlock(change,Blocks.DIRT.defaultBlockState(),2|16);
            // Change a surveyed column after preview. Build must consume the
            // saved result immediately, not start a second terrain scan.
            h.getLevel().setBlock(hole,Blocks.GOLD_BLOCK.defaultBlockState(),2|16);
            h.getLevel().setBlock(bedObstacle,Blocks.DIAMOND_BLOCK.defaultBlockState(),2|16);
            h.getLevel().setBlock(bridgeObstacle,Blocks.EMERALD_BLOCK.defaultBlockState(),2|16);
            h.runAfterDelay(1,()->{
                RailTerrainQueue.build(p,new RailTerrainPackets.Build(603,result.token(),h.getLevel().dimension().location()),built->{
                    h.assertTrue(built.success(),"terrain build failed: "+built.message());
                    h.assertTrue(h.getLevel().getBlockState(hole).isAir()&&h.getLevel().getBlockState(pier).is(Blocks.BRICKS),"terrain construction differs from preview");
                    h.assertTrue(h.getLevel().getBlockState(bedObstacle).isAir()&&h.getLevel().getBlockState(bridgeObstacle).isAir(),"adaptive bed/bridge obstacles remained without tunnel checkbox");
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(p,new RailPackets.Command(604,1,h.getLevel().dimension().location(),null),undo->{
                        h.assertTrue(undo.success()&&h.getLevel().getBlockState(hole).is(Blocks.GOLD_BLOCK)&&h.getLevel().getBlockState(change).is(Blocks.DIRT),"terrain undo did not retain the live pre-construction state");
                        h.assertTrue(h.getLevel().getBlockState(bedObstacle).is(Blocks.DIAMOND_BLOCK)&&h.getLevel().getBlockState(bridgeObstacle).is(Blocks.EMERALD_BLOCK),"adaptive obstacle clearing was not included in undo");
                        h.runAfterDelay(30,()->RailConstructionQueue.submit(p,new RailPackets.Command(605,2,h.getLevel().dimension().location(),null),redo->{
                            h.assertTrue(redo.success()&&h.getLevel().getBlockState(hole).isAir(),"terrain redo failed");
                            h.runAfterDelay(30,()->{
                                RailTerrainQueue.survey(p,new RailTerrainPackets.Survey(606,h.getLevel().dimension().location(),req,config()),unused->{throw new IllegalStateException("cancelled survey replied");});
                                RailTerrainQueue.cancel(p.getUUID(),606);h.assertTrue(!RailTerrainQueue.busy(),"cancel retained active job");
                                // Let native generation references drain before GameTestServer
                                // immediately shuts down and enters its chunk-unload loop.
                                h.runAfterDelay(100,h::succeed);
                            });
                        }));
                    }));
                });
                h.assertTrue(!RailTerrainQueue.busy()&&RailConstructionQueue.busy(),"build started a resurvey instead of construction");
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void footprintEnclosesMovedBlocksAndExpandedRepairReachesEight(GameTestHelper h) {
        var req=request(h,1000);var plan=new RailPlan(req);var far=BlockPos.containing(RailPlan.vec(plan.path.offset(32,12,15)));
        plan.blocks.put(far,Blocks.IRON_BLOCK.defaultBlockState());var bounds=RailFootprint.bounds(plan);var lines=RailFootprint.lines(plan);
        h.assertTrue(bounds.right()>=12.5-1e-7&&bounds.top()>=15.5-1e-7&&lines.size()==4,"footprint missed relocated support/height: left="+bounds.left()+" right="+bounds.right()+" bottom="+bounds.bottom()+" top="+bounds.top()+" lines="+lines.size());
        var center=far.above(10);for(int x=-7;x<=7;x++)for(int y=-4;y<=4;y++)for(int z=-7;z<=7;z++)plan.blocks.put(center.offset(x,y,z),Blocks.STONE.defaultBlockState());
        var repaired=plan.resolvePosition(center,Blocks.BRICKS.defaultBlockState(),q->true);
        h.assertTrue(Math.max(Math.abs(repaired.getX()-center.getX()),Math.abs(repaired.getZ()-center.getZ()))==8,"repair did not reach new outer ring");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=200)
    public static void radius200AndLargerFourTrackCEERepairMatrix(GameTestHelper h) {
        int cases=0;
        for(int radius:new int[]{200,300,1000})for(int heading:new int[]{0,21,43,87})for(int direction:new int[]{-1,1}) {
            var q=RailAlignmentGameTests.request(h,110,RailAlignmentGameTests.spec(heading,List.of(RailAlignmentGameTests.arc(radius,direction*40,24)),List.of()),4);
            var holder=net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
            var pole=new RailTemplate("CEE",List.of(new RailRequest.Seed(0,6,0,holder)),1,1,List.of());
            var req=new RailRequest(q.controls(),q.base(),pole,48,0,false,false,0,6,true,true,false).aligned(q.alignment());
            new RailPlan(req).validatePlacement();cases++;
        }
        System.out.println("ACL radius >=200 CEE four-track matrix: "+cases);h.succeed();
    }
}
