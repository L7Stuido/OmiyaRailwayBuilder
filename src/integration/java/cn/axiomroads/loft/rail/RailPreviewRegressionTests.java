package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.george_vi.electroenergetics.content.pole.ConcretePoleBlock;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailPreviewRegressionTests {
    @GameTest(template="empty",timeoutTicks=80)
    public static void longDiagonalPoleConnectorCollisionKeepsSafePreview(GameTestHelper h) {
        var pole=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:concrete_pole")).defaultBlockState();
        var connector=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState();
        int conflicts=0;long began=System.nanoTime();
        for(double angle:new double[]{30,45,60}) {
            var seeds=new ArrayList<RailRequest.Seed>();
            for(int x:new int[]{1,7,13,19})seeds.add(new RailRequest.Seed(x,0,0,AllBlocks.TRACK.getDefaultState()));
            for(int y=5;y<=9;y++)seeds.add(new RailRequest.Seed(4,y,0,pole));
            seeds.add(new RailRequest.Seed(5,7,0,connector));
            double radians=Math.toRadians(angle);
            var plan=new RailPlan(new RailRequest(List.of(new V(.5,10.5,.5),new V(.5+340*Math.sin(radians),10.5,.5+340*Math.cos(radians))),seeds,21,36,36,false,false,0,0,true));
            conflicts+=plan.conflicts().size();
            for(var w:plan.terminalWires)h.assertTrue(plan.terminalPosition(w.from(),w.fromId())!=null&&plan.terminalPosition(w.to(),w.toId())!=null,"preview contains a dangling electrical port");
            for(var e:plan.electricalNodes.entrySet())h.assertTrue(plan.blocks.get(e.getKey()).getBlock() instanceof com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock<?>,"electrical metadata disagrees with retained preview block");
            if(plan.hasConflicts()) {boolean refused=false;try{plan.validatePlacement();}catch(IllegalArgumentException expected){refused=true;}h.assertTrue(refused,"conflicting preview was accepted");}
        }
        h.assertTrue(conflicts>0,"fixture must exercise rounded pole/connector collisions");
        System.out.println("ACL long 340-block four-track preview regression: "+((System.nanoTime()-began)/1_000_000)+" ms");
        h.succeed();
    }
}
