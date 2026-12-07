package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailLongBuildTests {
    @GameTest(template="empty",timeoutTicks=160)
    public static void longCurvedDoubleLineCivilTemplateBuildAndUndo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=0;x<13;x++)for(int z=0;z<36;z++)seeds.add(new RailRequest.Seed(x,0,z,Blocks.STONE.defaultBlockState()));
        for(int x:new int[]{3,9}){
            seeds.add(new RailRequest.Seed(x,1,0,AllBlocks.TRACK.getDefaultState()));
            seeds.add(new RailRequest.Seed(x,7,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState()));
            seeds.add(new RailRequest.Seed(x,10,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState()));
        }
        for(int x:new int[]{0,12})for(int y=1;y<=9;y++)seeds.add(new RailRequest.Seed(x,y,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:concrete_pole")).defaultBlockState()));
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,180,32)).getCenter());
        var req=new RailRequest(List.of(start,start.add(new V(0,0,110)),start.add(new V(50,0,230)),start.add(new V(80,0,330))),seeds,13,36,36,false,false,0,0,true);
        long began=System.nanoTime();var plan=new RailPlan(req);plan.validatePlacement();long planning=(System.nanoTime()-began)/1_000_000;
        h.assertTrue(plan.path.length()>339&&plan.blocks.size()>4000&&plan.wires.size()>=18,"long build fixture is too small");
        var player=RailPWGameTests.prepare(h,plan,"ACL_LongBuild");
        var chunks=new HashSet<net.minecraft.world.level.ChunkPos>();for(var pos:plan.blocks.keySet())chunks.add(new net.minecraft.world.level.ChunkPos(pos));for(var pos:plan.fakeTracks)chunks.add(new net.minecraft.world.level.ChunkPos(pos));
        for(var c:chunks)h.getLevel().setChunkForced(c.x,c.z,true);
        began=System.nanoTime();RailPWGameTests.act(player,0,req);long apply=(System.nanoTime()-began)/1_000_000;
        System.out.println("ACL long curved double-line build: length="+plan.path.length()+", template="+seeds.size()+", blocks="+plan.blocks.size()+", planning="+planning+" ms, server="+apply+" ms");
        h.runAfterDelay(25,()->{RailPWGameTests.act(player,1,null);for(var p:plan.blocks.keySet())h.assertTrue(h.getLevel().getBlockState(p).isAir(),"long build undo left blocks");for(var c:chunks)h.getLevel().setChunkForced(c.x,c.z,false);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=3000)
    public static void fourKilometresFourTracksQueuedAndUndo(GameTestHelper h) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,280,1000)).getCenter());
        var seeds=new ArrayList<RailRequest.Seed>();for(int x:new int[]{0,6,12,18})seeds.add(new RailRequest.Seed(x,0,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("4000m",seeds,19,1,List.of());
        var req=new RailRequest(List.of(start,start.add(new V(0,0,4000))),base,null,32,0,false,false,0,0,false);
        long started=System.nanoTime();var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.curves.size()==500&&plan.nodes.size()==504,"4000m four-track plan was truncated");
        System.out.println("ACL 4000m four-track plan: "+((System.nanoTime()-started)/1_000_000)+" ms, nodes="+plan.nodes.size());
        var profile=new com.mojang.authlib.GameProfile(UUID.nameUUIDFromBytes("ACL_4000".getBytes(java.nio.charset.StandardCharsets.UTF_8)),"ACL_4000");
        var player=net.neoforged.neoforge.common.util.FakePlayerFactory.get(h.getLevel(),profile);player.setPos(RailPlan.vec(start));player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
        h.getLevel().getServer().getPlayerList().getOps().add(new net.minecraft.server.players.ServerOpListEntry(profile,2,false));RailServer.forget(player.getUUID());
        RailConstructionQueue.submit(player,new RailPackets.Command(1,0,h.getLevel().dimension().location(),req),reply->{
            h.assertTrue(reply.success(),"4000m queued construction failed: "+reply.message());
            h.runAfterDelay(30,()->{RailConstructionQueue.submit(player,new RailPackets.Command(2,1,h.getLevel().dimension().location(),null),undo->{
                h.assertTrue(undo.success(),"4000m undo failed: "+undo.message());
                for(var pos:plan.nodes.keySet())h.assertTrue(h.getLevel().getBlockState(pos).isAir(),"4000m undo left a rail node");
                h.runAfterDelay(30,()->denseQueuedBuildOverExistingRail(h));
            });});
        });
    }

    /** Exercise the actual packet queue across many ticks, including restoration of old rails. */
    private static void denseQueuedBuildOverExistingRail(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=0;x<13;x++)for(int y=-2;y<=0;y++)for(int z=0;z<36;z++)
            seeds.add(new RailRequest.Seed(x,y,z,Blocks.STONE.defaultBlockState()));
        for(int x:new int[]{3,9}) {
            seeds.add(new RailRequest.Seed(x,1,0,AllBlocks.TRACK.getDefaultState()));
            seeds.add(new RailRequest.Seed(x,7,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState()));
            seeds.add(new RailRequest.Seed(x,10,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState()));
        }
        var insulator=RailPWGameTests.paw("insulator_brown");
        seeds.add(new RailRequest.Seed(1,12,1,insulator));
        var support=new BlockPos(1,12,1).offset(RailPW.supportOffset(insulator));
        seeds.add(new RailRequest.Seed(support.getX(),support.getY(),support.getZ(),Blocks.IRON_BLOCK.defaultBlockState()));
        var strut=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:concrete_pole_strut")).defaultBlockState();
        for(int x:new int[]{0,12})seeds.add(new RailRequest.Seed(x,9,0,strut.setValue(com.cake.struts.content.block.StrutBlock.FACING,x==0?Direction.EAST:Direction.WEST)));
        seeds.replaceAll(s->new RailRequest.Seed(s.x(),s.y()+2,s.z(),s.state()));
        var edges=List.of(new RailTemplate.Strut(new BlockPos(0,11,0),new BlockPos(12,11,0)));
        var base=new RailTemplate("Dense queued regression",seeds,13,36,edges);
        var start=new V(h.absolutePos(BlockPos.ZERO).getX()+1000.5,-59.5,h.absolutePos(BlockPos.ZERO).getZ()+32.5);
        var controls=List.of(start,start.add(new V(0,1,75)),start.add(new V(15,2,150)),start.add(new V(30,3,225)));
        var paving=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.RED_SANDSTONE.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),1);
        var req=new RailRequest(controls,base,null,36,0,true,false,0,2.521,true,true,false,paving);
        var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.blocks.size()>5000&&!plan.pavingMaterials.isEmpty()&&!plan.pwWires.isEmpty(),"dense queue fixture must span many ticks and include paving/wires");
        var oldBase=new RailTemplate("Old rails and portals",seeds.stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock||RailTemplate.isStrut(s.state().getBlock())).toList(),13,36,edges);
        var oldRequest=new RailRequest(controls,oldBase,null,36,0,true,false,0,2.521,false);
        var oldPlan=new RailPlan(oldRequest);var player=RailPWGameTests.prepare(h,plan,"ACL_DenseQueue");var level=h.getLevel();
        // Fake players do not retain chunks. Direct post-delay shape assertions
        // run after the queue releases its tickets, so keep both fixture versions
        // resident until all native checks finish (as in the other portal tests).
        var pinned=RailAlignmentGameTests.pin(h,oldPlan,new HashSet<>());RailAlignmentGameTests.pin(h,plan,pinned);
        RailServer.handle(player,0,level.dimension().location(),oldRequest);
        h.runAfterDelay(30,()->{
            long began=level.getGameTime();
            RailConstructionQueue.submit(player,new RailPackets.Command(10,0,level.dimension().location(),req),reply->{
                h.assertTrue(reply.success(),"dense queued construction failed: "+reply.message());
                h.assertTrue(level.getGameTime()-began>8,"dense build did not exercise delayed entity loading");
                System.out.println("ACL dense queued regression: "+seeds.size()+" source blocks, "+plan.blocks.size()+" blocks, "+(level.getGameTime()-began)+" ticks, "+plan.struts.size()+" struts, native rails/CEE/PW/paving");
                h.runAfterDelay(30,()->{
                    RailServer.checkConnections(level,RailServer.historyAction(player,1,level.dimension().location()).plan());
                    RailConstructionQueue.submit(player,new RailPackets.Command(11,1,level.dimension().location(),null),undo->{
                        h.assertTrue(undo.success(),"dense queued undo failed: "+undo.message());
                        h.runAfterDelay(30,()->{
                            RailServer.checkConnections(level,oldPlan);
                            RailConstructionQueue.submit(player,new RailPackets.Command(12,2,level.dimension().location(),null),redo->{
                                h.assertTrue(redo.success(),"dense queued redo failed: "+redo.message());
                                h.runAfterDelay(30,()->{RailServer.checkConnections(level,RailServer.historyAction(player,1,level.dimension().location()).plan());RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
                            });
                        });
                    });
                });
            });
        });
    }

}
