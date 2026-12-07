package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailBlockConnectionsGameTests {
    @GameTest(template="empty",batch="connections26",timeoutTicks=600)
    public static void barsPanesFencesAndWallsConnectAfterQueuedPlacementAndUndo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();for(int x=0;x<9;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
        seeds.add(new RailRequest.Seed(4,1,0,AllBlocks.TRACK.getDefaultState()));
        for(var e:Map.of(0,Blocks.IRON_BARS,2,Blocks.GLASS_PANE,6,Blocks.OAK_FENCE,8,Blocks.COBBLESTONE_WALL).entrySet())seeds.add(new RailRequest.Seed(e.getKey(),1,0,e.getValue().defaultBlockState()));
        var base=new RailTemplate("Connected rail bridge",seeds,9,1,List.of());var start=RailPlan.point(h.absolutePos(new BlockPos(14000,150,6000)).getCenter());
        var req=new RailRequest(List.of(start,start.add(new V(16,0,64))),base,null,16,0,false,true,0,0,false,true,false);var plan=new RailPlan(req);plan.validatePlacement();
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_Connect26");var level=h.getLevel();
        var first=plan.blocks.entrySet().stream().filter(e->e.getValue().is(Blocks.IRON_BARS)).min(Comparator.comparingInt(e->e.getKey().getZ())).orElseThrow().getKey();
        var external=first.north();var before=Blocks.IRON_BARS.defaultBlockState();level.setBlock(external, before,2|16);
        RailConstructionQueue.submit(player,new RailPackets.Command(260,0,level.dimension().location(),req),reply->h.runAfterDelay(30,()->{
            h.assertTrue(reply.success(),reply.message());int connected=0;
            for(var e:plan.blocks.entrySet())if(RailBlockConnections.connects(e.getValue())){var state=level.getBlockState(e.getKey());h.assertTrue(state.equals(Block.updateFromNeighbourShapes(state,level,e.getKey())),"unresolved neighbour state at "+e.getKey());if(state.hasProperty(BlockStateProperties.NORTH)&&state.getValue(BlockStateProperties.NORTH))connected++;}
            h.assertTrue(connected>20,"fixture did not connect continuous railside barriers");h.assertTrue(level.getBlockState(external).getValue(BlockStateProperties.SOUTH),"existing adjoining bars were not connected");
            RailConstructionQueue.submit(player,new RailPackets.Command(261,1,level.dimension().location(),null),undo->h.runAfterDelay(30,()->{
                h.assertTrue(undo.success(),undo.message());h.assertTrue(level.getBlockState(external).equals(before),"undo did not restore outside connection state");
                RailConstructionQueue.submit(player,new RailPackets.Command(262,2,level.dimension().location(),null),redo->h.runAfterDelay(30,()->{h.assertTrue(redo.success(),redo.message());h.assertTrue(level.getBlockState(external).getValue(BlockStateProperties.SOUTH),"redo lost outside connection");h.succeed();}));
            }));
        }));
    }
}
