package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailSlopeGameTests {
    @GameTest(template="empty",timeoutTicks=180)
    public static void slopeSliderControlsEveryRowAndMirrorsCutAndFill(GameTestHelper h) {
        var req=RailCivilGameTests.request(h,5900,12);var ref=new RailPlan(req);var origin=BlockPos.containing(RailPlan.vec(ref.path.at(0)));
        for(int ratio:new int[]{1,2,4,16})for(boolean fill:new boolean[]{true,false}) {
            var c=config();c=new RailTerrain.Config(c.bridge(),c.tunnel(),c.clearance(),c.earthworks(),null,null,24,2,64,2,ratio);
            var buffer=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try{c.write(buffer);h.assertTrue(c.equals(RailTerrain.Config.read(buffer)),"slope ratio lost in survey packet");}finally{buffer.release();}
            var selection=new RailTerrain.Selection(c,List.of(new RailTerrain.Segment(fill?RailTerrain.Kind.FILL:RailTerrain.Kind.CUT,0,12)),RailCivilGameTests.surface(ref,1,fill?-12:12));
            var plan=new RailPlan(req,selection);plan.validatePlacement();var block=fill?Blocks.BLUE_CONCRETE:Blocks.ORANGE_CONCRETE;
            var generated=new HashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();var tiler=new RailEarthworks(req,ref.path,selection);
            while(!tiler.done()){h.assertTrue(tiler.missing(p->selection.surface().at(p.x(),p.z())!=null).isEmpty(),"slider expanded outside surveyed coverage");tiler.step(selection.surface(),(p,state,y)->generated.putIfAbsent(p,state));}
            for(int progress=0;progress<10;progress++)for(int side:new int[]{-1,1}) {
                int y=origin.getY()+(fill?-progress:progress+1),z=origin.getZ()+6;
                int expected=(fill?2:3)+progress/ratio;
                var cells=generated.entrySet().stream().filter(e->e.getValue().is(block)&&e.getKey().getY()==y&&e.getKey().getZ()==z&&(e.getKey().getX()-origin.getX())*side>0).toList();
                int actual=(fill?cells.stream().mapToInt(e->Math.abs(e.getKey().getX()-origin.getX())).max():cells.stream().mapToInt(e->Math.abs(e.getKey().getX()-origin.getX())).min()).orElse(-1);
                h.assertTrue(actual==expected,"slope ratio "+ratio+" fill="+fill+" row="+progress+" side="+side+" expected="+expected+" actual="+actual);
            }
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void verticalSlopeTemplateDefaultsToOutwardSteps(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();seeds.add(new RailRequest.Seed(5,2,0,AllBlocks.TRACK.getDefaultState()));
        for(int y=0;y<2;y++)seeds.add(new RailRequest.Seed(8,y,0,Blocks.BLUE_CONCRETE.defaultBlockState()));
        for(int y=2;y<4;y++)seeds.add(new RailRequest.Seed(2,y,0,Blocks.ORANGE_CONCRETE.defaultBlockState()));
        var unit=new RailTemplate("Vertical selected unit",seeds,11,1,List.of());var req=RailCivilGameTests.request(h,6100,12);var ref=new RailPlan(req);
        for(boolean fill:new boolean[]{true,false}) {
            var c=RailCivilGameTests.config(unit,null,null,2,64,2);var selection=new RailTerrain.Selection(c,List.of(new RailTerrain.Segment(fill?RailTerrain.Kind.FILL:RailTerrain.Kind.CUT,0,12)),RailCivilGameTests.surface(ref,1,fill?-9:9));
            var plan=new RailPlan(req,selection);plan.validatePlacement();var origin=BlockPos.containing(RailPlan.vec(plan.path.at(0)));var block=fill?Blocks.BLUE_CONCRETE:Blocks.ORANGE_CONCRETE;
            h.assertTrue(plan.blocks.entrySet().stream().anyMatch(e->e.getValue().is(block)&&Math.abs(e.getKey().getX()-origin.getX())>=10),"vertical unit stayed a wall instead of moving out");
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void missingFillUnitCannotSilentlyLeaveUnsupportedBed(GameTestHelper h) {
        var req=RailCivilGameTests.request(h,5100,16);var ref=new RailPlan(req);var t=unit();
        var cutOnly=new RailTemplate("No fill half",t.seeds().stream().filter(s->s.y()>=3).toList(),t.width(),t.depth(),List.of());
        var selection=new RailTerrain.Selection(RailCivilGameTests.config(cutOnly,null,null,2,64,2),List.of(new RailTerrain.Segment(RailTerrain.Kind.FILL,0,16)),RailCivilGameTests.surface(ref,1,-5));
        String error="";try{new RailPlan(req,selection);}catch(IllegalArgumentException ex){error=ex.getMessage();}
        h.assertTrue(error.contains("缺少")&&error.contains("填方"),"missing half silently accepted: "+error);h.succeed();
    }
    static RailTemplate unit() {
        var seeds=new ArrayList<RailRequest.Seed>();seeds.add(new RailRequest.Seed(6,3,0,AllBlocks.TRACK.getDefaultState()));
        for(int y=0;y<3;y++)for(int x=6;x<=10-y;x++)seeds.add(new RailRequest.Seed(x,y,0,Blocks.BLUE_CONCRETE.defaultBlockState()));
        for(int y=3;y<6;y++)for(int x=1;x<=6-y;x++)seeds.add(new RailRequest.Seed(x,y,0,Blocks.ORANGE_CONCRETE.defaultBlockState()));
        return new RailTemplate("One cut and fill tier",seeds,13,1,List.of());
    }
    static RailTerrain.Config config(){return RailCivilGameTests.config(unit(),null,null,2,64,2);}
    @GameTest(template="empty",timeoutTicks=120)
    public static void shortUnitsRepeatBothSidesAndStopAtGround(GameTestHelper h) {
        var req=RailCivilGameTests.request(h,4000,24);var ref=new RailPlan(req);var origin=BlockPos.containing(RailPlan.vec(ref.path.at(0)));
        for(int height:new int[]{-11,11}) {
            var selection=new RailTerrain.Selection(config(),List.of(new RailTerrain.Segment(height<0?RailTerrain.Kind.FILL:RailTerrain.Kind.CUT,0,24)),RailCivilGameTests.surface(ref,1,height));
            var plan=new RailPlan(req,selection);plan.validatePlacement();var block=height<0?Blocks.BLUE_CONCRETE:Blocks.ORANGE_CONCRETE;
            for(int side:new int[]{-1,1})h.assertTrue(plan.blocks.entrySet().stream().anyMatch(e->e.getValue().is(block)&&e.getKey().getY()==origin.getY()+height&&(e.getKey().getX()-origin.getX())*side>8),"short slope did not repeat to outer terrain on both sides");
            h.assertTrue(plan.blocks.entrySet().stream().noneMatch(e->e.getValue().is(block)&&(height<0?e.getKey().getY()<origin.getY()+height:e.getKey().getY()>origin.getY()+height)),"slope passed its ground stop");
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void curvedGradedMixedSidesHaveCompleteSurveyCoverage(GameTestHelper h) {
        var original=RailCivilGameTests.request(h,4300,40);var start=original.controls().getFirst();
        var req=new RailRequest(List.of(start,start.add(new V(3,1,20)),start.add(new V(12,2,40))),original.base(),null,16,0,true,false,0,0,false,true,false);
        var ref=new RailPlan(req);var cols=new HashMap<Long,RailTerrainSurface.Column>();
        for(var p:RailTerrainSurface.probes(ref.path,-45,45,-25,25)) {
            var center=ref.path.at(p.station());var t=ref.path.frame(p.station(),0,0,false,0).tangent();
            double side=(p.x()+.5-center.x())*t.z()-(p.z()+.5-center.z())*t.x();
            int top=(int)Math.floor(center.y())+(side<0?10:-10);
            cols.put(RailTerrainSurface.key(p.x(),p.z()),new RailTerrainSurface.Column(p.x(),p.z(),p.low(),p.high(),top));
        }
        var selection=new RailTerrain.Selection(config(),List.of(new RailTerrain.Segment(RailTerrain.Kind.CUT,0,ref.path.length())),new RailTerrainSurface(cols));
        var plan=new RailPlan(req,selection);plan.validatePlacement();
        h.assertTrue(plan.blocks.values().stream().anyMatch(s->s.is(Blocks.BLUE_CONCRETE))&&plan.blocks.values().stream().anyMatch(s->s.is(Blocks.ORANGE_CONCRETE)),"mixed cut/fill lost a side");
        var tiler=new RailEarthworks(req,ref.path,selection);int steps=0;
        while(!tiler.done()){h.assertTrue(tiler.missing(p->cols.containsKey(RailTerrainSurface.key(p.x(),p.z()))).isEmpty(),"raster requested an unsurveyed corner");tiler.step(selection.surface(),null);steps++;}
        h.assertTrue(steps>4&&tiler.layers>=3,"slope never repeated");h.succeed();
    }
    @GameTest(template="empty",batch="slopeQueued",timeoutTicks=1800)
    public static void expandingSlopeSurveyClearsTreesBuildsAndUndoesWithoutResurvey(GameTestHelper h) {
        var req=RailCivilGameTests.request(h,4800,16).clearing(new RailVegetation.Options(true,0,5));var ref=new RailPlan(req);var o=BlockPos.containing(RailPlan.vec(ref.path.at(0)));
        var player=RailTemplateGameTests.prepare(h,ref,"ACL_Slope23");var level=h.getLevel();
        // Only one side covers the route: classification is CUT, not TUNNEL.
        for(int x=-22;x<=22;x++)for(int z=-3;z<=19;z++)for(int y=-18;y<=20;y++)level.setBlock(o.offset(x,y,z),(y<=(x<0?11:-1)?Blocks.DIRT:Blocks.AIR).defaultBlockState(),2|16);
        var trunk=o.offset(-13,12,8);for(int y=0;y<4;y++)level.setBlock(trunk.above(y),Blocks.OAK_LOG.defaultBlockState(),2|16);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)level.setBlock(trunk.offset(x,4,z),Blocks.OAK_LEAVES.defaultBlockState(),2|16);
        RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2301,level.dimension().location(),req,config()),result->{
            h.assertTrue(result.token()!=null,"expanded slope survey failed: "+result.message());
            var selected=new RailTerrain.Selection(config(),result.segments(),result.surface());var plan=new RailPlan(req,selected);plan.validatePlacement();
            h.assertTrue(selected.at(8)==RailTerrain.Kind.CUT&&result.surface().at(trunk.getX(),trunk.getZ())!=null,"outer slope was not surveyed");
            var outer=plan.blocks.entrySet().stream().filter(e->e.getValue().is(Blocks.ORANGE_CONCRETE)&&e.getKey().getY()>=o.getY()+10).findFirst().orElseThrow().getKey();
            // Submission must still use the saved vegetation list and snapshot live state.
            level.setBlock(trunk,Blocks.BIRCH_LOG.defaultBlockState(),2|16);
            h.runAfterDelay(1,()->{
                RailTerrainQueue.build(player,new RailTerrainPackets.Build(2302,result.token(),level.dimension().location()),built->{
                    h.assertTrue(built.success()&&level.getBlockState(outer).is(Blocks.ORANGE_CONCRETE)&&level.getBlockState(trunk).isAir(),"expanded slope or complete tree clearing failed: "+built.message());
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(2303,1,level.dimension().location(),null),undo->{
                        h.assertTrue(undo.success()&&level.getBlockState(trunk).is(Blocks.BIRCH_LOG)&&level.getBlockState(outer).is(Blocks.DIRT),"expanded slope undo did not restore live blocks");h.runAfterDelay(100,h::succeed);
                    }));
                });
                h.assertTrue(!RailTerrainQueue.busy(),"submission restarted terrain survey");
            });
        });
    }
}
