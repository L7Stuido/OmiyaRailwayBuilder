package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.pole.ConcretePoleBlock;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailConcretePoleGameTests {
    private static BlockState cee(String id) {return BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:"+id)).defaultBlockState();}
    @GameTest(template="empty",timeoutTicks=180)
    public static void realConcretePoleCombinedTemplate(GameTestHelper h) {concretePole(h,false);}
    @GameTest(template="empty",timeoutTicks=180)
    public static void realConcretePoleIndependentTemplate(GameTestHelper h) {concretePole(h,true);}

    private static void concretePole(GameTestHelper h,boolean separate) {
        var level=h.getLevel();var start=RailPlan.point(h.absolutePos(new BlockPos(16,8,16)).getCenter());
        var base=new ArrayList<RailRequest.Seed>();var pole=new ArrayList<RailRequest.Seed>();
        base.add(new RailRequest.Seed(1,1,0,AllBlocks.TRACK.getDefaultState()));
        for(int x=0;x<3;x++)for(int z=0;z<36;z++)base.add(new RailRequest.Seed(x,0,z,Blocks.STONE.defaultBlockState()));
        pole.add(new RailRequest.Seed(1,6,0,cee("catenary_holder")));
        pole.add(new RailRequest.Seed(5,7,0,cee("connector").setValue(BlockStateProperties.FACING,Direction.EAST)));
        for(int y=0;y<=8;y++)pole.add(new RailRequest.Seed(4,y,0,cee("concrete_pole").setValue(ConcretePoleBlock.TOP,false).setValue(ConcretePoleBlock.BOTTOM,false)));
        var all=new ArrayList<>(base);all.addAll(pole);
        var request=new RailRequest(List.of(start,start.add(new V(0,0,72))),
            new RailTemplate("Base",separate?base:all,6,36,List.of()),separate?new RailTemplate("Concrete pole",pole,6,1,List.of()):null,36,separate?2:0,false,false,0,0,true);
        var plan=new RailPlan(request);plan.validatePlacement();
        var poles=plan.blocks.entrySet().stream().filter(e->e.getValue().getBlock() instanceof ConcretePoleBlock).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
        h.assertTrue(poles.size()==27,"real CEE pole columns were lost or stretched");
        h.assertTrue(plan.holders.size()==3&&plan.wires.size()==2&&plan.terminalWires.size()==2,"pole support created extra automatic wires");
        int endBlocks=0;
        for(var p:poles) {
            var state=plan.blocks.get(p);boolean bottom=!poles.contains(p.below()),top=!poles.contains(p.above());
            h.assertTrue(state.getValue(ConcretePoleBlock.BOTTOM)==bottom&&state.getValue(ConcretePoleBlock.TOP)==top,"pole caps retained stale clipboard state");
            h.assertTrue(plan.electricalNodes.containsKey(p),"concrete pole electrical data is outside transaction");
            if(bottom||top) {endBlocks++;h.assertTrue(!plan.electricalNodes.get(p).isEmpty(),"native pole endpoint missing");}
            h.assertTrue(plan.clearsTarget(p),"all template blocks must overwrite terrain");
        }
        h.assertTrue(endBlocks==6,"pole end count changed");
        String name=separate?"ACL_RealPoleSeparate":"ACL_RealPoleCombined";
        var profile=new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),name);var player=FakePlayerFactory.get(level,profile);
        player.setPos(RailPlan.vec(start));player.setGameMode(GameType.SPECTATOR);level.getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));RailServer.forget(profile.getId());
        var footprint=new HashSet<>(plan.blocks.keySet());footprint.addAll(plan.fakeTracks);
        for(var p:footprint){level.getChunk(p.getX()>>4,p.getZ()>>4);level.setBlock(p,Blocks.AIR.defaultBlockState(),2|16);}
        var dim=level.dimension().location();RailServer.handle(player,0,dim,request);
        h.runAfterDelay(25,()->{
            var sd=InfrastructureSavedData.load(level);
            for(var p:poles) {
                h.assertTrue(level.getBlockState(p).equals(plan.blocks.get(p)),"pole cap or axis changed after native ticks");
                h.assertTrue(sd.getNodesAt(p).size()==plan.electricalNodes.get(p).size(),"native pole nodes differ after ticks");
            }
            RailServer.handle(player,1,dim,null);
            for(var p:footprint)h.assertTrue(level.getBlockState(p).isAir()&&sd.getNodesAt(p).isEmpty(),"undo left concrete pole or electrical nodes");
            h.runAfterDelay(25,()->{
                RailServer.handle(player,2,dim,null);
                var own=poles.stream().filter(p->!plan.electricalNodes.get(p).isEmpty()).findFirst().orElseThrow();
                var outside=own.east(3);level.setBlock(outside,cee("connector"),2|16);
                ((ElectricalDeviceBlock<?>)cee("connector").getBlock()).ensureNodesExist(level,outside,cee("connector"));
                var a=new InWorldNode(plan.electricalNodes.get(own).keySet().iterator().next(),own);var b=sd.getNodesAt(outside).getFirst().node;
                sd.connect(a,b,CEEWireTypes.COPPER.get());
                h.runAfterDelay(25,()->{
                    boolean refused=false;try{RailServer.handle(player,1,dim,null);}catch(IllegalArgumentException expected){refused=true;}
                    h.assertTrue(refused&&sd.isConnected(a,b),"undo destroyed a new external wire on the pole itself");h.succeed();
                });
            });
        });
    }

    @GameTest(template="empty",timeoutTicks=40)
    public static void unsupportedCeeNamesExactBlockAndLocalPosition(GameTestHelper h) {
        var block=BuiltInRegistries.BLOCK.stream().filter(b->b instanceof ElectricalDeviceBlock<?> && !(b instanceof ConcretePoleBlock)&&!RailStructures.isElectrical(b.defaultBlockState())&&!b.defaultBlockState().hasBlockEntity()).findFirst().orElseThrow();
        String id=BuiltInRegistries.BLOCK.getKey(block).toString();String message="";
        try{RailStructures.validateSeed(new RailRequest.Seed(2,3,4,block.defaultBlockState()));}catch(IllegalArgumentException expected){message=expected.getMessage();}
        h.assertTrue(message.contains(id)&&message.contains("2, 3, 4"),"unsupported device diagnostic omits exact ID or local coordinates: "+message);
        h.succeed();
    }
}
