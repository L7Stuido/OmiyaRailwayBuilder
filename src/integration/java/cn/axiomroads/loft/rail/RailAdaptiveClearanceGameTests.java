package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailAdaptiveClearanceGameTests {
    @GameTest(template="empty",timeoutTicks=180)
    public static void adaptiveClearanceDoesNotRequireTunnelCheckbox(GameTestHelper h) {
        for(int grade:new int[]{-35,0,35})for(int dx:new int[]{0,32}) {
            var start=new V(1000.5,180.5,1000.5);
            var base=RailTerrainGameTests.template("Bed",false,false,false);
            var req=new RailRequest(List.of(start,start.add(new V(dx,0,96))),base,null,16,0,false,true,grade,0,false,true,false);
            var c=RailTerrainGameTests.config();
            double length=RailPlan.createPath(req).length();
            var sections=List.of(new RailTerrain.Segment(RailTerrain.Kind.BED,0,32),new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,32,64),new RailTerrain.Segment(RailTerrain.Kind.TUNNEL,64,length));
            var plan=new RailPlan(req,new RailTerrain.Selection(c,sections));plan.validatePlacement();
            // Dense sampling catches diagonal elbows and the rows formerly skipped
            // because the clipboard cell held a functional track marker.
            for(double s=1;s<length-1;s+=.25)for(double x=-1;x<=1;x+=.5)for(int y=2;y<=7;y++) {
                var pos=BlockPos.containing(RailPlan.vec(plan.path.offset(s,x,y)));
                var state=plan.blocks.get(pos);
                h.assertTrue(state!=null&&(state.isAir()||y==2&&plan.nodes.containsKey(pos)),"adaptive clearance hole at "+pos+", station="+s+", grade="+grade+", dx="+dx+": "+state);
            }
            for(double s:new double[]{10,45,80}) {
                var floor=BlockPos.containing(RailPlan.vec(plan.path.offset(s,0,0)));
                h.assertTrue(plan.blocks.get(floor)!=null&&!plan.blocks.get(floor).isAir(),"air mask erased roadbed at "+s);
            }
            var roof=BlockPos.containing(RailPlan.vec(plan.path.offset(80,0,10)));
            h.assertTrue(plan.blocks.get(roof).is(Blocks.STONE_BRICKS),"air mask erased tunnel roof");
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=100)
    public static void adaptiveAirHonorsStructureVoidAndOrdinaryModeRemainsOptIn(GameTestHelper h) {
        var source=RailTerrainGameTests.template("Bed",false,false,false);
        var seeds=new ArrayList<>(source.seeds());
        for(int z=0;z<source.depth();z++)seeds.add(new RailRequest.Seed(0,5,z,Blocks.STRUCTURE_VOID.defaultBlockState()));
        var base=new RailTemplate("Void",seeds,source.width(),source.depth(),List.of(),Map.of(),8);
        var req=new RailRequest(List.of(new V(1000.5,180.5,1000.5),new V(1000.5,180.5,1048.5)),base,null,16,0,false,false,0,0,false,true,false);
        var ordinary=new RailPlan(req);
        var adaptive=new RailPlan(req,new RailTerrain.Selection(RailTerrainGameTests.config(),List.of(new RailTerrain.Segment(RailTerrain.Kind.BED,0,48))));
        var reserved=BlockPos.containing(RailPlan.vec(adaptive.path.offset(8,-3,5)));
        var clear=BlockPos.containing(RailPlan.vec(adaptive.path.offset(8,0,5)));
        h.assertTrue(!ordinary.blocks.containsKey(clear),"ordinary non-tunnel sweep unexpectedly excavates");
        h.assertTrue(adaptive.blocks.get(clear).isAir(),"adaptive bed did not clear obstacle volume");
        h.assertTrue(!adaptive.blocks.containsKey(reserved),"explicit structure void did not preserve reserved cell");
        h.succeed();
    }
}
