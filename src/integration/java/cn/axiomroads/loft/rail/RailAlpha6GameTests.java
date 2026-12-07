package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailAlpha6GameTests {
    static RailRequest line(GameTestHelper h,RailTemplate base,boolean repair,boolean tunnel) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,100,32)).getCenter());
        return new RailRequest(List.of(start,start.add(new V(0,0,32))),base,null,16,0,false,false,0,0,true,repair,tunnel);
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void tunnelFullHeightAndContainerOverwriteUndo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=0;x<5;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
        seeds.add(new RailRequest.Seed(2,1,0,AllBlocks.TRACK.getDefaultState()));
        var template=new RailTemplate("Tunnel",seeds,5,1,List.of(),Map.of(),8);
        h.assertTrue(RailTemplate.load(template.save()).height()==8,"template top air was lost");
        var req=line(h,template,false,true);var p=new RailPlan(req);p.validatePlacement();
        var player=RailTemplateGameTests.prepare(h,p,"ACL_Tunnel6");var l=h.getLevel();
        for(var pos:p.blocks.keySet())l.setBlock(pos,Blocks.DEEPSLATE.defaultBlockState(),2|16);
        var chest=p.blocks.entrySet().stream().filter(e->e.getValue().is(Blocks.STONE)).map(Map.Entry::getKey).findFirst().orElseThrow();
        l.setBlock(chest,Blocks.CHEST.defaultBlockState(),2|16);((ChestBlockEntity)l.getBlockEntity(chest)).setItem(0,new ItemStack(Items.DIAMOND,7));
        RailServer.handle(player,0,l.dimension().location(),req);
        var top=p.blocks.entrySet().stream().filter(e->e.getValue().isAir()).map(Map.Entry::getKey).max(Comparator.comparingInt(BlockPos::getY)).orElseThrow();
        h.assertTrue(top.getY()==(int)req.controls().getFirst().y()+7&&l.getBlockState(top).isAir(),"explicit top air did not excavate");
        h.assertTrue(l.getBlockState(chest).is(Blocks.STONE),"ordinary template did not replace container");
        h.runAfterDelay(25,()->{
            RailServer.handle(player,1,l.dimension().location(),null);
            h.assertTrue(l.getBlockState(top).is(Blocks.DEEPSLATE),"undo did not refill tunnel");
            h.assertTrue(l.getBlockEntity(chest) instanceof ChestBlockEntity c&&c.getItem(0).is(Items.DIAMOND)&&c.getItem(0).getCount()==7,"container contents lost on undo");
            h.runAfterDelay(25,()->{RailServer.handle(player,2,l.dimension().location(),null);h.assertTrue(l.getBlockState(top).isAir(),"redo did not excavate");h.succeed();});
        });
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void overwriteExistingCEEWireAndRestoreItsType(GameTestHelper h) {
        var connector=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState();
        var template=new RailTemplate("Overwrite",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(0,6,0,Blocks.STONE.defaultBlockState())),1,16,List.of());
        var req=line(h,template,false,false);var p=new RailPlan(req);var player=RailTemplateGameTests.prepare(h,p,"ACL_CEEOverwrite6");var l=h.getLevel();
        var own=p.blocks.entrySet().stream().filter(e->e.getValue().is(Blocks.STONE)).map(Map.Entry::getKey).findFirst().orElseThrow();var outside=own.east(8);
        l.getChunk(outside.getX()>>4,outside.getZ()>>4);
        for(var pos:List.of(own,outside)){l.setBlock(pos,connector,2|16);((ElectricalDeviceBlock<?>)connector.getBlock()).ensureNodesExist(l,pos,connector);}
        var sd=InfrastructureSavedData.load(l);var a=new InWorldNode(0,own);var b=new InWorldNode(0,outside);sd.connect(a,b,CEEWireTypes.COPPER.get());
        RailServer.handle(player,0,l.dimension().location(),req);h.assertTrue(!sd.isConnected(a,b),"old wire survived overwrite");
        h.runAfterDelay(25,()->{RailServer.handle(player,1,l.dimension().location(),null);h.assertTrue(sd.isConnected(a,b),"old wire not restored");h.assertTrue(sd.getConnectionData(new com.george_vi.electroenergetics.foundation.nodes.InWorldNodeConnection(a,b)).wireType()==CEEWireTypes.COPPER.get(),"old wire type changed");h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void conflictRepairMovesNodesAndPreservesNativeConnections(GameTestHelper h) {
        // Two adjacent source columns round to the same diagonal cell.
        var holder=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
        var seeds=List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(0,6,0,Blocks.STONE.defaultBlockState()),new RailRequest.Seed(1,6,0,holder));
        var base=new RailTemplate("Repair",seeds,2,16,List.of());
        RailRequest repaired=null;RailPlan plan=null;var start=RailPlan.point(h.absolutePos(new BlockPos(32,100,32)).getCenter());
        for(int angle=10;angle<80;angle++) {
            var end=start.add(new V(32*Math.sin(Math.toRadians(angle)),0,32*Math.cos(Math.toRadians(angle))));
            var controls=List.of(start,end);var raw=new RailRequest(controls,base,null,16,0,false,false,0,0,true,false,false);
            if(!new RailPlan(raw).hasConflicts())continue;
            var req=new RailRequest(controls,base,null,16,0,false,false,0,0,true,true,false);var candidate=new RailPlan(req);
            if(!candidate.hasConflicts()&&candidate.repaired>0){repaired=req;plan=candidate;break;}
        }
        h.assertTrue(plan!=null,"repair regression fixture did not produce a repairable collision");
        var finalPlan=plan;var player=RailTemplateGameTests.prepare(h,plan,"ACL_Repair6");
        RailServer.handle(player,0,h.getLevel().dimension().location(),repaired);
        for(var w:plan.wires)h.assertTrue(plan.holders.contains(w.from())&&plan.holders.contains(w.to()),"repaired wire retained old coordinates");
        h.runAfterDelay(25,()->{RailServer.handle(player,1,h.getLevel().dimension().location(),null);for(var pos:finalPlan.blocks.keySet())h.assertTrue(h.getLevel().getBlockState(pos).isAir(),"repair undo missed moved block");h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void partialRailOverwriteKeepsConnectionsBeyondExternalEndpoint(GameTestHelper h) {
        var base=new RailTemplate("External tracks",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState())),1,1,List.of());
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,210,32)).getCenter());
        var old=new RailRequest(List.of(start,start.add(new V(0,0,128))),base,null,16,0,false,false,0,0,false);
        var plan=new RailPlan(old);var player=RailTemplateGameTests.prepare(h,plan,"ACL_ExternalRail6");var l=h.getLevel();
        var chunks=new HashSet<net.minecraft.world.level.ChunkPos>();for(var pos:plan.blocks.keySet())chunks.add(new net.minecraft.world.level.ChunkPos(pos));for(var pos:plan.fakeTracks)chunks.add(new net.minecraft.world.level.ChunkPos(pos));
        for(var chunk:chunks)l.setChunkForced(chunk.x,chunk.z,true);
        RailServer.handle(player,0,l.dimension().location(),old);
        h.runAfterDelay(25,()->{
            var replacement=new RailRequest(List.of(start.add(new V(0,0,64)),start.add(new V(0,0,96))),base,null,16,0,false,false,0,2,false);
            RailServer.handle(player,0,l.dimension().location(),replacement);
            h.runAfterDelay(25,()->{RailServer.handle(player,1,l.dimension().location(),null);
                for(var curve:plan.curves)for(var end:List.of(curve,curve.secondary()))h.assertTrue(l.getBlockEntity(end.bePositions.getFirst()) instanceof com.simibubi.create.content.trains.track.TrackBlockEntity be&&be.getConnections().get(end.bePositions.getSecond())!=null&&be.getConnections().get(end.bePositions.getSecond()).equalsSansMaterial(end),"external rail segment was severed by restoration");
                h.runAfterDelay(25,()->{RailServer.handle(player,1,l.dimension().location(),null);for(var chunk:chunks)l.setChunkForced(chunk.x,chunk.z,false);h.succeed();});
            });
        });
    }

}
