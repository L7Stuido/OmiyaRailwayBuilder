package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;
import static cn.axiomroads.loft.rail.RailTerrain.Kind.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailTerrainRulesGameTests {
    private static List<RailTerrain.Kind> kinds(Object... runs) {
        var result=new ArrayList<RailTerrain.Kind>();
        for(int i=0;i<runs.length;i+=2)result.addAll(Collections.nCopies((Integer)runs[i+1],(RailTerrain.Kind)runs[i]));
        return result;
    }
    private static RailTerrain.Kind at(List<RailTerrain.Segment> segments,double station) {return segments.stream().filter(s->station<s.end()).findFirst().orElseThrow().kind();}
    @GameTest(template="empty",timeoutTicks=40)
    public static void unknownInheritsLongerNeighbourTiesAndAllUnknown(GameTestHelper h) {
        var source=kinds(UNKNOWN,8,BED,8,UNKNOWN,6,BRIDGE,12,UNKNOWN,9);
        var result=RailTerrain.segments(source,source.size());
        h.assertTrue(result.size()==2&&at(result,2)==BED&&at(result,19)==BRIDGE&&at(result,42)==BRIDGE,"unknown head/tail/interior inheritance failed");
        var tie=kinds(CUT,8,UNKNOWN,6,FILL,8);var tied=RailTerrain.segments(tie,tie.size());
        h.assertTrue(at(tied,10)==CUT,"equal neighbours did not choose predecessor");
        h.assertTrue(RailTerrain.segments(kinds(UNKNOWN,30),30).equals(List.of(new RailTerrain.Segment(BED,0,30))),"all-unknown route did not fall back to ordinary bed");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void shortRunsMergeAtFiveMetresAndWaterStaysBridge(GameTestHelper h) {
        for(var kind:List.of(BED,FILL,BRIDGE,CUT,TUNNEL)) {
            var adjacent=kind==BED?FILL:BED;
            var source=kinds(adjacent,10,kind,4,adjacent,10);
            var merged=RailTerrain.segments(source,24);
            h.assertTrue(merged.equals(List.of(new RailTerrain.Segment(adjacent,0,24))),"short style was not merged: "+kind);
            source=kinds(adjacent,10,kind,5,adjacent,10);
            h.assertTrue(RailTerrain.segments(source,25).size()==3,"exactly five metres was merged: "+kind);
        }
        var fractional=kinds(BED,10,CUT,5,BED,10);
        h.assertTrue(RailTerrain.segments(fractional,24.9).size()==1,"fractional metre threshold used sample count");
        var source=kinds(BED,8,UNKNOWN,1,CUT,2,BED,8);var water=new BitSet();water.set(8);
        var result=RailTerrain.segments(source,19,water);
        h.assertTrue(at(result,8.5)==BRIDGE&&result.stream().noneMatch(s->s.kind()==UNKNOWN),"water bridge was erased by short-run or unknown repair");
        var alternating=kinds(BED,1,CUT,1,FILL,1,TUNNEL,1,BRIDGE,1,BED,1);
        h.assertTrue(RailTerrain.segments(alternating,6).size()==1,"adjacent short runs did not converge");
        h.assertTrue(RailTerrain.segments(kinds(TUNNEL,4),4).getFirst().kind()==TUNNEL,"single short route without neighbours changed");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void shallowWaterAndWaterloggedCellsForceBridgeOnlyBelowRoute(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,2500,40);var reference=new RailPlan(request);var origin=BlockPos.containing(RailPlan.vec(reference.path.at(0)));
        for(int x=-5;x<=5;x++)for(int z=-1;z<=41;z++)for(int y=-17;y<=16;y++)h.getLevel().setBlock(origin.offset(x,y,z),(y< -1?Blocks.STONE:Blocks.AIR).defaultBlockState(),2|16);
        for(int z=1;z<=40;z++)for(int x=-3;x<=3;x++)h.getLevel().setBlock(origin.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2|16);
        h.getLevel().setBlock(origin.offset(0,-1,10),Blocks.WATER.defaultBlockState(),2|16);
        h.getLevel().setBlock(origin.offset(0,-1,20),Blocks.OAK_SLAB.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED,true),2|16);
        h.getLevel().setBlock(origin.offset(1,3,10),Blocks.CHEST.defaultBlockState(),2|16);
        h.getLevel().setBlock(origin.offset(0,6,30),Blocks.WATER.defaultBlockState(),2|16);
        var scan=new RailTerrain.Scan(request,reference,RailTerrainGameTests.config());while(!scan.done())scan.read(h.getLevel());
        h.assertTrue(scan.selection().at(9.5)==BRIDGE&&scan.selection().at(19.5)==BRIDGE,"shallow/waterlogged water did not force protected bridge");
        h.assertTrue(scan.selection().at(29.5)!=BRIDGE,"water above the route incorrectly forced a bridge");
        var plan=new RailPlan(request,scan.selection());plan.validatePlacement();
        h.assertTrue(plan.blocks.get(origin.offset(0,0,10)).is(Blocks.BRICKS),"water bridge template was not used");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=160)
    public static void earthworksClearAboveBothSidesPreservingPlannedStructures(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,2800,32);var reference=new RailPlan(request);var origin=BlockPos.containing(RailPlan.vec(reference.path.at(0)));
        for(int ground:new int[]{-3,4}) {
            var surface=RailCivilGameTests.surface(reference,1,ground);
            var kind=ground<0?FILL:CUT;
            var plan=new RailPlan(request,new RailTerrain.Selection(RailCivilGameTests.config(RailCivilGameTests.earth(),null,null,2,64,2),List.of(new RailTerrain.Segment(kind,0,32)),surface));
            plan.validatePlacement();
            for(int side:new int[]{-1,1}) {
                h.assertTrue(plan.blocks.get(origin.offset(side*4,15,16)).isAir(),"slope overhead not cleared on both sides");
                var material=ground<0?Blocks.BLUE_CONCRETE:Blocks.ORANGE_CONCRETE;
                h.assertTrue(plan.blocks.entrySet().stream().anyMatch(e->e.getKey().getX()==origin.getX()+side*4&&e.getKey().getZ()==origin.getZ()+16&&e.getValue().is(material)),"new slope was erased");
            }
            h.assertTrue(plan.blocks.get(origin.offset(0,15,16)).isAir(),"corridor overhead not cleared");
            h.assertTrue(plan.blocks.get(origin.offset(0,0,16)).is(Blocks.STONE),"ordinary bed was erased");
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void overheadBeyondTemplateIsSurveyedRecheckedAndNotUsedAsGround(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,3100,16);var reference=new RailPlan(request);var origin=BlockPos.containing(RailPlan.vec(reference.path.at(0)));
        var config=RailCivilGameTests.config(RailCivilGameTests.earth(),null,null,2,64,2);
        for(int x=-11;x<=11;x++)for(int z=-1;z<=17;z++)for(int y=-17;y<=46;y++)h.getLevel().setBlock(origin.offset(x,y,z),(y<=-3?Blocks.STONE:Blocks.AIR).defaultBlockState(),2|16);
        var obstacle=origin.offset(4,30,8);h.getLevel().setBlock(obstacle,Blocks.IRON_BLOCK.defaultBlockState(),2|16);
        var leaves=origin.offset(-4,34,8);h.getLevel().setBlock(leaves,Blocks.OAK_LEAVES.defaultBlockState(),2|16);
        var first=new RailTerrain.Scan(request,reference,config);while(!first.done())first.read(h.getLevel());
        var selection=first.selection();var column=selection.surface().at(obstacle.getX(),obstacle.getZ());
        h.assertTrue(column.high()>=obstacle.getY()&&column.top()==origin.getY()-3,"high ceiling was missed or mistaken for ground");
        var plan=new RailPlan(request,selection);plan.validatePlacement();
        h.assertTrue(plan.blocks.get(obstacle).isAir()&&plan.blocks.get(leaves).isAir(),"high solid/leaves above slopes were not cleared");
        h.getLevel().setBlock(obstacle.above(12),Blocks.GLASS.defaultBlockState(),2|16);
        var changed=new RailTerrain.Scan(request,reference,config);while(!changed.done())changed.read(h.getLevel());
        h.assertTrue(changed.hash!=first.hash&&changed.selection().surface().at(obstacle.getX(),obstacle.getZ()).high()>=obstacle.getY()+12,"new higher obstruction escaped resurvey");
        h.succeed();
    }
}
