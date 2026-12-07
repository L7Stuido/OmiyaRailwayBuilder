package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity;
import com.omiyaplus.railx.height.FlexiTrackHeightAccess;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.ITrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailGameTests {
    @GameTest(template="empty",timeoutTicks=400)
    public static void placementWiresUndoRedo(GameTestHelper h) {
        placementWiresUndoRedo(h,GameType.CREATIVE,"ACL_Creative");
    }
    @GameTest(template="empty",timeoutTicks=400)
    public static void spectatorPlacementWiresUndoRedo(GameTestHelper h) {
        placementWiresUndoRedo(h,GameType.SPECTATOR,"ACL_Spectator");
    }
    private static void placementWiresUndoRedo(GameTestHelper h,GameType mode,String name) {
        var level=h.getLevel();
        var base=h.absolutePos(new BlockPos(4,6,4));
        var profile=new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),name);
        var player=FakePlayerFactory.get(level,profile);
        player.setPos(base.getCenter());player.setGameMode(mode);
        level.getServer().getPlayerList().getOps().add(new ServerOpListEntry(player.getGameProfile(),2,false));
        var holder=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
        h.assertTrue(!holder.isAir(),"CEE holder registry missing");
        List<RailRequest.Seed> seeds=List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),
            new RailRequest.Seed(0,6,0,holder),new RailRequest.Seed(3,0,0,Blocks.IRON_BLOCK.defaultBlockState()),
            new RailRequest.Seed(3,1,0,Blocks.IRON_BLOCK.defaultBlockState()));
        // width 5 centers the track at lateral -2. Curved, graded and canted in one native transaction.
        List<V> controls=List.of(new V(base.getX()+.5,base.getY()+.5,base.getZ()+.5),
            new V(base.getX()+.5,base.getY()+.5,base.getZ()+32.5),
            new V(base.getX()+24.5,base.getY()+.5,base.getZ()+64.5));
        var request=separate(controls,seeds,5,1,16,false,true,25,4,true);
        var buffer=new FriendlyByteBuf(Unpooled.buffer());
        try {
            request.write(buffer);h.assertTrue(buffer.readableBytes()<30000,"request exceeds packet limit");
            h.assertTrue(request.equals(RailRequest.read(buffer)),"request codec changed geometry");
        } finally {buffer.release();}
        var plan=new RailPlan(request);
        Set<BlockPos> footprint=new HashSet<>(plan.blocks.keySet());footprint.addAll(plan.fakeTracks);
        for(var p:footprint){level.getChunk(p.getX()>>4,p.getZ()>>4);level.setBlock(p,Blocks.AIR.defaultBlockState(),2|16);}
        var dimension=level.dimension().location();
        RailServer.forget(player.getUUID());
        String result=RailServer.handle(player,0,dimension,request);
        h.assertTrue(result.contains("已铺设"),"placement failed");
        h.runAfterDelay(25,()->{
            Set<Object> graphs=new HashSet<>();
            List<TrackNodeLocation> locations=new ArrayList<>();
            for(var c:plan.curves) {
                var be=(TrackBlockEntity)level.getBlockEntity(c.bePositions.getFirst());
                h.assertTrue(be!=null&&be.getConnections().containsKey(c.bePositions.getSecond()),"curve lost after ticks");
                var saved=be.saveWithFullMetadata(level.registryAccess());
                h.assertTrue(saved.contains("Connections")||saved.contains("Turns"),"curve was not serialized");
                var restored=(FlexiTrackBlockEntity)BlockEntity.loadStatic(be.getBlockPos(),level.getBlockState(be.getBlockPos()),saved,level.registryAccess());
                h.assertTrue(restored!=null&&restored.getConnections().get(c.bePositions.getSecond()).equalsSansMaterial(c),"curve did not reload");
                h.assertTrue(((FlexiTrackHeightAccess)restored).railxOmiyaPlus$getOffsetX()==((FlexiTrackHeightAccess)be).railxOmiyaPlus$getOffsetX(),"offset did not reload");
                h.assertTrue(((FlexiTrackBlockEntity)be).getState().write().equals(restored.getState().write()),"grade/cant did not reload");
                // OmiyaPlus v5 encodes Y through the native discovery API.
                var ends=((ITrackBlock)level.getBlockState(be.getBlockPos()).getBlock()).getConnected(level,be.getBlockPos(),level.getBlockState(be.getBlockPos()),false,null)
                    .stream().filter(l->l.connectedViaTurn()&&l.getTurn().equalsSansMaterial(c)).distinct().toList();
                h.assertTrue(ends.size()==2,"native discovery did not return both curve ends");
                var start=ends.get(0);var end=ends.get(1);
                locations.addAll(ends);
                var graph=Create.RAILWAYS.getGraph(level,start);
                h.assertTrue(graph!=null&&graph.locateNode(end)!=null,"curve missing from native railway graph; networks="+Create.RAILWAYS.trackNetworks.size());
                h.assertTrue(graph.getConnectionsFrom(graph.locateNode(start)).containsKey(graph.locateNode(end)),"native graph edge missing");
                graphs.add(graph);
            }
            h.assertTrue(graphs.size()==1,"adjacent curve segments are not in one connected graph");
            var sd=InfrastructureSavedData.load(level);
            h.assertTrue(sd.getAllCatenaryConnections().stream().filter(c->plan.holders.contains(c.pos1())||plan.holders.contains(c.pos2())).count()==plan.wires.size(),"catenary missing after ticks");
            h.assertTrue(sd.save(new net.minecraft.nbt.CompoundTag(),level.registryAccess()).getList("Catenary",10).size()>0,"catenary not persisted");
            RailServer.handle(player,1,dimension,null);
            for(var p:footprint)h.assertTrue(level.getBlockState(p).isAir(),"undo left a block at "+p);
            h.assertTrue(sd.getAllCatenaryConnections().stream().noneMatch(c->plan.holders.contains(c.pos1())||plan.holders.contains(c.pos2())),"undo left CEE wire");
            h.runAfterDelay(25,()->{
                for(var location:locations)h.assertTrue(Create.RAILWAYS.getGraph(level,location)==null,"undo left a railway graph node");
                for(var pos:plan.holders)h.assertTrue(sd.getNodesAt(pos).isEmpty(),"undo left a CEE node");
                RailServer.handle(player,2,dimension,null);
                h.assertTrue(sd.getAllCatenaryConnections().stream().filter(c->plan.holders.contains(c.pos1())||plan.holders.contains(c.pos2())).count()==plan.wires.size(),"redo missing CEE wire");
                h.runAfterDelay(25,()->{
                    var pos=plan.blocks.keySet().stream().filter(p->!plan.nodes.containsKey(p)&&!plan.holders.contains(p)).findFirst().orElseThrow();
                    level.setBlock(pos,Blocks.GOLD_BLOCK.defaultBlockState(),2|16);
                    boolean rejected=false;
                    try{RailServer.handle(player,1,dimension,null);}catch(IllegalArgumentException expected){rejected=expected.getMessage().contains("已被修改");}
                    h.assertTrue(rejected,"undo overwrote an external edit");
                    h.assertTrue(level.getBlockState(pos).is(Blocks.GOLD_BLOCK),"external edit lost");
                    h.assertTrue(player.gameMode.getGameModeForPlayer()==mode,"construction changed player game mode");
                    h.succeed();
                });
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void railwayPermissionsStillEnforced(GameTestHelper h) {
        var level=h.getLevel();
        var profile=new GameProfile(UUID.nameUUIDFromBytes("ACL_Permissions".getBytes(StandardCharsets.UTF_8)),"ACL_Permissions");
        var player=FakePlayerFactory.get(level,profile);
        var ops=level.getServer().getPlayerList().getOps();
        ops.remove(profile);
        for(var mode:List.of(GameType.CREATIVE,GameType.SPECTATOR)) {
            player.setGameMode(mode);
            h.assertTrue(!player.hasPermissions(2),"test player unexpectedly has operator permissions");
            for(int action=0;action<=2;action++)assertDenied(h,player,action,"管理员权限");
        }
        ops.add(new ServerOpListEntry(profile,2,false));
        for(var mode:List.of(GameType.SURVIVAL,GameType.ADVENTURE)) {
            player.setGameMode(mode);
            for(int action=0;action<=2;action++)assertDenied(h,player,action,"创造模式或旁观者模式");
        }
        ops.remove(profile);
        h.succeed();
    }
    private static void assertDenied(GameTestHelper h,net.minecraft.server.level.ServerPlayer player,int action,String message) {
        boolean denied=false;
        try {RailServer.handle(player,action,player.serverLevel().dimension().location(),null);}
        catch(IllegalArgumentException expected){denied=expected.getMessage().contains(message);}
        h.assertTrue(denied,"permission check failed for action "+action+" in "+player.gameMode.getGameModeForPlayer());
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void quantizedDoubleTrackAndLimits(GameTestHelper h) {
        var seeds=List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(4,0,0,AllBlocks.TRACK.getDefaultState()));
        var controls=List.of(new V(.5,64.5,.5),new V(-48.3,64.5,-63.5));
        var plan=new RailPlan(new RailRequest(controls,seeds,5,1,16,true,true,-20,-5,false));
        h.assertTrue(plan.nodes.size()>=6&&plan.wires.isEmpty(),"double track planning failed");
        for(var n:plan.nodes.values()) {
            double theta=Math.atan2(-n.tangent().z(),n.tangent().x())/(Math.PI/128);
            h.assertTrue(Math.abs(theta-Math.rint(theta))<1e-7,"heading not quantized");
            h.assertTrue(n.tangent().x()<0&&n.tangent().z()<0,"reverse heading flipped");
            h.assertTrue(Math.abs(n.tangent().y()/n.tangent().horizontal()+.020)<1e-7,"grade changed");
            h.assertTrue(Math.abs(n.tangent().dot(n.normal()))<1e-7,"cant normal not orthogonal");
        }
        boolean rejected=false;
        try {new RailPlan(new RailRequest(controls,List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(1,0,0,Blocks.CHEST.defaultBlockState())),3,1,16,false,false,0,0,true));}
        catch(IllegalArgumentException expected){rejected=expected.getMessage().contains("方块实体");}
        h.assertTrue(rejected,"unsupported block entity silently lost NBT");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void identicalStructureSeamsMerge(GameTestHelper h) {
        var level=h.getLevel();
        var base=h.absolutePos(new BlockPos(12,6,12));
        V start=RailPlan.point(base.getCenter());
        var holder=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
        List<RailRequest.Seed> seeds=new ArrayList<>();
        seeds.add(new RailRequest.Seed(1,1,0,AllBlocks.TRACK.getDefaultState()));
        seeds.add(new RailRequest.Seed(1,7,8,holder));
        for(int x=0;x<3;x++)for(int z=0;z<17;z++)seeds.add(new RailRequest.Seed(x,0,z,Blocks.STONE.defaultBlockState()));
        var request=new RailRequest(List.of(start,start.add(new V(0,0,32))),seeds,3,17,4,false,false,0,0,true);
        var plan=new RailPlan(request);
        plan.validatePlacement();
        h.assertTrue(plan.blocks.values().stream().filter(b->b.is(Blocks.STONE)).count()==3*33,"template-period roadbed is not continuous");
        h.assertTrue(plan.holders.size()==2&&plan.wires.size()==1,"full template period or holder phase changed");
        var curved=new RailPlan(new RailRequest(List.of(start,start.add(new V(0,0,32)),start.add(new V(24,0,64))),seeds,3,17,4,false,false,0,0,true));
        curved.validatePlacement();
        h.assertTrue(curved.blocks.values().stream().filter(b->b.is(Blocks.STONE)).count()>180,"curved roadbed was not lofted continuously");
        var profile=new GameProfile(UUID.nameUUIDFromBytes("ACL_Seams".getBytes(StandardCharsets.UTF_8)),"ACL_Seams");
        var player=FakePlayerFactory.get(level,profile);
        player.setPos(base.getCenter());player.setGameMode(GameType.SPECTATOR);
        level.getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));
        Set<BlockPos> footprint=new HashSet<>(plan.blocks.keySet());footprint.addAll(plan.fakeTracks);
        for(var pos:footprint){level.getChunk(pos.getX()>>4,pos.getZ()>>4);level.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);}
        RailServer.forget(profile.getId());
        RailServer.handle(player,0,level.dimension().location(),request);
        for(var e:plan.blocks.entrySet())h.assertTrue(level.getBlockState(e.getKey()).getBlock()==e.getValue().getBlock(),"merged preview differs from placement");
        h.runAfterDelay(25,()->{
            RailServer.handle(player,1,level.dimension().location(),null);
            for(var pos:footprint)h.assertTrue(level.getBlockState(pos).isAir(),"seam undo left a block at "+pos);
            var sd=InfrastructureSavedData.load(level);
            for(var pos:plan.holders)h.assertTrue(sd.getNodesAt(pos).isEmpty(),"seam undo left a CEE node");
            h.assertTrue(sd.getAllCatenaryConnections().stream().noneMatch(c->plan.holders.contains(c.pos1())||plan.holders.contains(c.pos2())),"seam undo left a wire");
            h.succeed();
        });
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void conflictsRetainPreviewAndRejectPlacement(GameTestHelper h) {
        var level=h.getLevel();
        var base=h.absolutePos(new BlockPos(12,6,12));
        V start=RailPlan.point(base.getCenter());
        var controls=List.of(start,start.add(new V(0,0,32)));
        var track=new RailRequest.Seed(1,1,0,AllBlocks.TRACK.getDefaultState());
        var holder=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
        var log=Blocks.OAK_LOG.defaultBlockState();
        // Distinct states of one material, structure vs track, and identical functional nodes.
        var variants=List.of(
            List.of(track,new RailRequest.Seed(1,7,2,holder),new RailRequest.Seed(0,0,0,log),new RailRequest.Seed(0,0,4,log.setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,net.minecraft.core.Direction.Axis.X))),
            List.of(track,new RailRequest.Seed(1,7,2,holder),new RailRequest.Seed(1,0,2,Blocks.IRON_BLOCK.defaultBlockState())),
            List.of(track,new RailRequest.Seed(1,7,2,holder),new RailRequest.Seed(0,7,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState()),new RailRequest.Seed(0,7,4,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState())));
        var profile=new GameProfile(UUID.nameUUIDFromBytes("ACL_Conflicts".getBytes(StandardCharsets.UTF_8)),"ACL_Conflicts");
        var player=FakePlayerFactory.get(level,profile);
        player.setPos(base.getCenter());player.setGameMode(GameType.SPECTATOR);
        level.getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));
        for(var seeds:variants) {
            var request=separate(controls,seeds,3,5,4,false,false,0,0,true);
            var plan=new RailPlan(request);
            h.assertTrue(plan.hasConflicts(),"true overlap was silently merged");
            h.assertTrue(!plan.curves.isEmpty()&&!plan.blocks.isEmpty(),"conflict discarded preview geometry");
            h.assertTrue(plan.conflictMessage().contains(plan.conflicts().iterator().next().pos().toShortString()),"diagnostic omitted the conflict coordinate");
            h.assertTrue(plan.wires.stream().noneMatch(w->w.from().equals(w.to())),"invalid preview contains a self wire");
            Set<BlockPos> footprint=new HashSet<>(plan.blocks.keySet());footprint.addAll(plan.fakeTracks);
            Map<BlockPos,net.minecraft.world.level.block.state.BlockState> before=new HashMap<>();
            for(var pos:footprint){level.getChunk(pos.getX()>>4,pos.getZ()>>4);level.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);before.put(pos,level.getBlockState(pos));}
            // Leave an existing block at one rejected target to check preservation as well.
            var occupied=plan.conflicts().iterator().next().pos();
            level.setBlock(occupied,Blocks.GOLD_BLOCK.defaultBlockState(),2|16);before.put(occupied,level.getBlockState(occupied));
            var sd=InfrastructureSavedData.load(level);
            var wiresBefore=new HashSet<>(sd.getAllCatenaryConnections());
            RailServer.forget(profile.getId());
            boolean rejected=false;
            try{RailServer.handle(player,0,level.dimension().location(),request);}
            catch(IllegalArgumentException expected){rejected=expected.getMessage().equals(plan.conflictMessage());}
            h.assertTrue(rejected,"server accepted invalid preview or mutated world before overlap validation");
            for(var e:before.entrySet())h.assertTrue(level.getBlockState(e.getKey()).equals(e.getValue()),"rejected plan changed a block");
            for(var pos:plan.holders)h.assertTrue(sd.getNodesAt(pos).isEmpty(),"rejected plan created a CEE node");
            h.assertTrue(wiresBefore.equals(new HashSet<>(sd.getAllCatenaryConnections())),"rejected plan changed CEE wires");
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=160)
    public static void fourTrackCatenaryNetworksStaySeparate(GameTestHelper h) {
        var level=h.getLevel();
        var base=h.absolutePos(new BlockPos(16,6,12));
        V start=RailPlan.point(base.getCenter());
        var holder=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
        List<RailRequest.Seed> seeds=new ArrayList<>();
        for(int x:new int[]{2,6,12,16}) {
            seeds.add(new RailRequest.Seed(x,0,0,AllBlocks.TRACK.getDefaultState()));
            seeds.add(new RailRequest.Seed(x,6,0,holder));
        }
        for(int x:new int[]{0,18})for(int y=0;y<=7;y++)seeds.add(new RailRequest.Seed(x,y,0,Blocks.IRON_BLOCK.defaultBlockState()));
        for(int x=1;x<18;x++)seeds.add(new RailRequest.Seed(x,7,0,Blocks.IRON_BLOCK.defaultBlockState()));
        var request=separate(List.of(start,start.add(new V(0,0,32)),start.add(new V(24,0,64))),seeds,19,1,16,false,true,25,4,true);
        var plan=new RailPlan(request);
        plan.validatePlacement();
        h.assertTrue(plan.holders.size()==4*plan.poleCount&&plan.wires.size()==4*(plan.poleCount-1),"four-line catenary count incorrect");
        var profile=new GameProfile(UUID.nameUUIDFromBytes("ACL_FourTrack".getBytes(StandardCharsets.UTF_8)),"ACL_FourTrack");
        var player=FakePlayerFactory.get(level,profile);
        player.setPos(base.getCenter());player.setGameMode(GameType.SPECTATOR);
        level.getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));
        Set<BlockPos> footprint=new HashSet<>(plan.blocks.keySet());footprint.addAll(plan.fakeTracks);
        for(var pos:footprint){level.getChunk(pos.getX()>>4,pos.getZ()>>4);level.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);}
        RailServer.forget(profile.getId());
        RailServer.handle(player,0,level.dimension().location(),request);
        h.runAfterDelay(25,()->{
            Map<com.simibubi.create.content.trains.track.BezierConnection,Object> curveGraphs=new HashMap<>();
            for(var c:plan.curves) {
                var pos=c.bePositions.getFirst();var state=level.getBlockState(pos);
                var ends=((ITrackBlock)state.getBlock()).getConnected(level,pos,state,false,null).stream()
                    .filter(l->l.connectedViaTurn()&&l.getTurn().equalsSansMaterial(c)).distinct().toList();
                h.assertTrue(ends.size()==2,"four-line curve lost native endpoints");
                var graph=Create.RAILWAYS.getGraph(level,ends.get(0));
                h.assertTrue(graph!=null&&graph.locateNode(ends.get(1))!=null,"four-line curve is not connected");
                curveGraphs.put(c,graph);
            }
            h.assertTrue(new HashSet<>(curveGraphs.values()).size()==4,"parallel lines merged or a line fragmented in native graphs");
            // Associate each real holder with the nearest actual native curve, not source seed order.
            Map<BlockPos,Object> holderGraphs=new HashMap<>();
            for(var pos:plan.holders) {
                double best=Double.POSITIVE_INFINITY;Object nearest=null;
                var p=new V(pos.getX()+.5,0,pos.getZ()+.5);
                for(var entry:curveGraphs.entrySet()) {
                    var c=entry.getKey();int samples=(int)Math.ceil(c.getLength()*4);
                    for(int i=0;i<=samples;i++) {
                        var v=c.getPosition((double)i/samples);
                        double distance=p.distance(new V(v.x,0,v.z));
                        if(distance<best){best=distance;nearest=entry.getValue();}
                    }
                }
                h.assertTrue(best<1.1,"holder is not above its track");holderGraphs.put(pos,nearest);
            }
            h.assertTrue(new HashSet<>(holderGraphs.values()).size()==4,"catenary omitted a track");
            var sd=InfrastructureSavedData.load(level);
            var actual=sd.getAllCatenaryConnections().stream().filter(c->plan.holders.contains(c.pos1())||plan.holders.contains(c.pos2())).toList();
            h.assertTrue(actual.size()==plan.wires.size(),"four-line catenary connection missing");
            for(var wire:actual)h.assertTrue(holderGraphs.get(wire.pos1())!=null&&holderGraphs.get(wire.pos1())==holderGraphs.get(wire.pos2()),"wire crosses between parallel track networks");
            RailServer.handle(player,1,level.dimension().location(),null);
            for(var pos:footprint)h.assertTrue(level.getBlockState(pos).isAir(),"four-line undo left a block");
            h.assertTrue(sd.getAllCatenaryConnections().stream().noneMatch(c->plan.holders.contains(c.pos1())||plan.holders.contains(c.pos2())),"four-line undo left wires");
            h.succeed();
        });
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void diagonalArmsRemainConnected(GameTestHelper h) {
        List<RailRequest.Seed> seeds=new ArrayList<>();
        seeds.add(new RailRequest.Seed(3,0,0,AllBlocks.TRACK.getDefaultState()));
        seeds.add(new RailRequest.Seed(3,6,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState()));
        for(int x=3;x<=6;x++)seeds.add(new RailRequest.Seed(x,7,0,Blocks.IRON_BLOCK.defaultBlockState()));
        for(int y=0;y<7;y++)seeds.add(new RailRequest.Seed(6,y,0,Blocks.IRON_BLOCK.defaultBlockState()));
        for(double angle:new double[]{25,45,65,135,225}) {
            double a=Math.toRadians(angle);
            var plan=new RailPlan(separate(List.of(new V(.5,64.5,.5),new V(.5+16*Math.sin(a),64.5,.5+16*Math.cos(a))),seeds,7,1,48,false,false,0,0,false));
            Set<BlockPos> remaining=new HashSet<>();
            plan.blocks.forEach((p,b)->{if(b.is(Blocks.IRON_BLOCK))remaining.add(p);});
            int groups=0;
            while(!remaining.isEmpty()) {
                groups++;var queue=new ArrayDeque<BlockPos>();var first=remaining.iterator().next();queue.add(first);remaining.remove(first);
                while(!queue.isEmpty()) {
                    var p=queue.removeFirst();
                    for(var d:net.minecraft.core.Direction.values()){var next=p.relative(d);if(remaining.remove(next))queue.addLast(next);}
                }
            }
            h.assertTrue(groups==2,"arm became disconnected at angle "+angle+"; groups="+groups);
        }
        h.succeed();
    }
    private static RailRequest separate(List<V> controls,List<RailRequest.Seed> seeds,int width,int depth,double span,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires) {
        var base=new RailTemplate("Track",seeds.stream().filter(s->s.state().getBlock() instanceof ITrackBlock).toList(),width,depth,List.of());
        var pole=new RailTemplate("Pole",seeds.stream().filter(s->!(s.state().getBlock() instanceof ITrackBlock)).toList(),width,depth,List.of());
        return new RailRequest(controls,base,pole,span,0,snap,overrideGrade,grade,cant,wires);
    }
}
