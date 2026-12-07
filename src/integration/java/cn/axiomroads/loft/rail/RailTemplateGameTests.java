package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.cake.struts.content.block.StrutBlock;
import com.cake.struts.content.block.StrutBlockEntity;
import com.cake.struts.content.structure.GirderStrutStructureShapes;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.*;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.*;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailTemplateGameTests {
    static BlockState cee(String id) {return BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:"+id)).defaultBlockState();}
    private static List<V> line(GameTestHelper h,double length) {var p=RailPlan.point(h.absolutePos(new BlockPos(16,8,16)).getCenter());return List.of(p,p.add(new V(0,0,length)));}
    private static RailTemplate template(List<RailRequest.Seed> seeds,int w,int d) {return new RailTemplate("Test",seeds,w,d,List.of());}
    private static RailRequest request(List<V> path,RailTemplate base,RailTemplate pole,int height) {return new RailRequest(path,base,pole,16,height,false,false,0,0,true);}
    private static Set<BlockPos> footprint(RailPlan plan) {var p=new HashSet<>(plan.blocks.keySet());p.addAll(plan.fakeTracks);p.addAll(plan.strutFootprint);return p;}
    static ServerPlayer prepare(GameTestHelper h,RailPlan plan,String name) {
        var level=h.getLevel();var profile=new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),name);
        var player=FakePlayerFactory.get(level,profile);player.setPos(RailPlan.vec(plan.path.at(0)));player.setGameMode(GameType.SPECTATOR);
        level.getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));RailServer.forget(profile.getId());
        for(var p:footprint(plan)){level.getChunk(p.getX()>>4,p.getZ()>>4);level.setBlock(p,Blocks.AIR.defaultBlockState(),2|16);}
        return player;
    }
    private static void act(ServerPlayer player,int action,RailRequest request) {RailServer.handle(player,action,player.serverLevel().dimension().location(),request);}
    private static void denied(GameTestHelper h,Runnable action,String message) {
        boolean rejected=false;try{action.run();}catch(IllegalArgumentException expected){rejected=true;}
        h.assertTrue(rejected,message);
    }

    @GameTest(template="empty",timeoutTicks=40)
    public static void fullTemplatePeriodFourTracksOffsetsAndPersistence(GameTestHelper h) {
        List<RailRequest.Seed> seeds=new ArrayList<>();
        for(int x:new int[]{0,4,10,14}) {
            seeds.add(new RailRequest.Seed(x,1,0,AllBlocks.TRACK.getDefaultState(),.25,.2));
            seeds.add(new RailRequest.Seed(x,7,5,cee("catenary_holder")));
        }
        seeds.add(new RailRequest.Seed(0,7,10,cee("connector")));
        // Even width, with empty last X/Z cells. Bounds must survive both codecs.
        var base=template(seeds,16,20);var request=request(line(h,64),base,null,0);var plan=new RailPlan(request);plan.validatePlacement();
        h.assertTrue(base.equals(RailTemplate.load(base.save())),"stored template lost empty bounds or fine offsets");
        var buf=new FriendlyByteBuf(Unpooled.buffer());try{request.write(buf);h.assertTrue(request.equals(RailRequest.read(buf)),"request changed after network round trip");}finally{buf.release();}
        h.assertTrue(plan.holders.size()==12&&plan.wires.size()==8,"four-line template period includes/excludes air incorrectly");
        h.assertTrue(plan.wires.stream().allMatch(w->plan.holders.contains(w.from())&&plan.holders.contains(w.to()))&&plan.terminalWires.size()==2,"mixed CEE device types in one X/Y column were cross-connected");
        var origin=plan.path.at(0);
        var zs=plan.holders.stream().map(p->p.getZ()-(int)Math.floor(origin.z())).collect(java.util.stream.Collectors.toSet());
        h.assertTrue(zs.equals(Set.of(5,25,45)),"template source Z phase was lost");
        for(int x:new int[]{0,4,10,14})h.assertTrue(plan.nodes.values().stream().anyMatch(n->Math.abs(n.center().z()-origin.z())<1e-7&&Math.abs(n.center().x()-(origin.x()+x-7+.25))<1e-7&&Math.abs(n.center().y()-(origin.y()+.7))<1e-7),"clipboard track location was recentered or lost fine offset");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=80)
    public static void strutAnchorsSurviveDelayedConnectionStage(GameTestHelper h) {
        var a=new BlockPos(0,8,0);var b=new BlockPos(12,8,0);
        var seeds=List.of(new RailRequest.Seed(6,0,0,AllBlocks.TRACK.getDefaultState()),
            new RailRequest.Seed(0,8,0,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.EAST)),
            new RailRequest.Seed(12,8,0,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.WEST)));
        var base=new RailTemplate("Delayed portal",seeds,13,36,List.of(new RailTemplate.Strut(a,b)));
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,140,32)).getCenter());
        var req=request(List.of(start,start.add(new V(12,0,60))),base,null,0);var plan=new RailPlan(req);plan.validatePlacement();
        var player=prepare(h,plan,"ACL_StrutDelay");var level=h.getLevel();var before=RailServer.preflight(player,plan);
        for(var e:plan.blocks.entrySet())RailServer.placeBlock(level,plan,e.getKey(),e.getValue());
        h.runAfterDelay(4,()->{
            RailServer.finishApply(level,plan);RailStruts.check(level,plan);
            h.runAfterDelay(4,()->{RailStruts.check(level,plan);RailServer.remove(level,plan,before);h.succeed();});
        });
    }

    @GameTest(template="empty",timeoutTicks=80)
    public static void repairChecksCompleteCatenarySpans(GameTestHelper h) {
        var holder=cee("catenary_holder");int fixed=0;var failures=new ArrayList<String>();
        for(int degrees=5;degrees<90;degrees+=5) {
            // A solid template shoulder competes for the same quantized cell as the holder.
            var base=template(List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(0,6,0,Blocks.STONE.defaultBlockState()),new RailRequest.Seed(1,6,0,holder)),2,36);
            var start=RailPlan.point(h.absolutePos(new BlockPos(32,120,32)).getCenter());double angle=Math.toRadians(degrees);
            var middle=start.add(new V(72*Math.sin(angle),0,72*Math.cos(angle)));
            var end=start.add(new V(144*Math.sin(angle)+32*Math.cos(angle),0,144*Math.cos(angle)-32*Math.sin(angle)));
            var req=new RailRequest(List.of(start,middle,end),base,null,36,0,false,false,0,0,true,true,false);var plan=new RailPlan(req);
            if(plan.hasConflicts())failures.add(degrees+": "+plan.conflictMessage());else if(plan.repaired>0)fixed++;
            if(!plan.hasConflicts())for(int i=0;i<plan.wires.size();i++) {
                var wire=plan.wires.get(i);
                // A holder can move along the track by one cell. Check endpoint lateral
                // alignment separately; nominal station endpoints need not lie on this span.
                for(int endpoint=0;endpoint<2;endpoint++) {
                    double station=(i+endpoint)*36;var target=plan.path.offset(station,1,6);var t=plan.path.frame(station,0,0,false,0).tangent();
                    var pos=endpoint==0?wire.from():wire.to();var original=BlockPos.containing(target.x(),target.y(),target.z());
                    h.assertTrue(Math.abs(pos.getX()-original.getX())<=1&&Math.abs(pos.getZ()-original.getZ())<=1&&pos.getY()==original.getY(),"holder moved beyond its neighbouring cells");
                    h.assertTrue(Math.abs((pos.getX()+.5-target.x())*t.z()-(pos.getZ()+.5-target.z())*t.x())/t.horizontal()<=.75,"holder endpoint misses its track");
                }
                for(int j=2;j<=62;j++) {
                    var target=plan.path.offset(i*36+36*j/64.0,1,0);
                    double error=cn.axiomroads.loft.core.RailPath.distanceToSegment(new V(target.x(),0,target.z()),new V(wire.from().getX()+.5,0,wire.from().getZ()+.5),new V(wire.to().getX()+.5,0,wire.to().getZ()+.5));
                    h.assertTrue(error<=.751,"repaired CEE wire still misses track: "+error);
                }
            }
        }
        h.assertTrue(failures.isEmpty(),"repair left avoidable contact-line errors: "+failures);
        h.assertTrue(fixed>0,"fixture did not exercise repaired holders");System.out.println("ACL CEE span-aware repair: "+fixed+" repaired directions");h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void largeTemplatesPersistTransmitAndPlan(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=0;x<17;x++)for(int z=0;z<96;z++)seeds.add(new RailRequest.Seed(x,0,z,Blocks.STONE.defaultBlockState()));
        seeds.add(new RailRequest.Seed(8,1,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("Large trackbed",seeds,17,96,List.of());
        var req=request(line(h,96),base,null,0);
        h.assertTrue(base.seeds().size()>1024&&base.equals(RailTemplate.load(base.save())),"large template persistence failed");
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try {req.write(buf);h.assertTrue(req.equals(RailRequest.read(buf)),"large template transmission failed");}finally{buf.release();}
        var plan=new RailPlan(req);plan.validatePlacement();h.assertTrue(plan.blocks.size()>1024,"large template was truncated");
        System.out.println("ACL unlimited template count: "+seeds.size()+" source blocks, "+plan.blocks.size()+" planned blocks");h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=100)
    public static void separateDoubleTrackSinglePoleHeightAndUndo(GameTestHelper h) {
        var base=template(List.of(new RailRequest.Seed(1,1,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(7,1,0,AllBlocks.TRACK.getDefaultState())),10,13);
        var pole=template(List.of(new RailRequest.Seed(4,6,0,cee("catenary_holder")),new RailRequest.Seed(6,0,0,Blocks.IRON_BLOCK.defaultBlockState())),8,1);
        var zero=new RailPlan(request(line(h,32),base,pole,0));var req=request(line(h,32),base,pole,3);var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.nodes.equals(zero.nodes)&&plan.curves.size()==zero.curves.size(),"pole height changed track geometry");
        h.assertTrue(plan.holders.size()==6&&plan.wires.size()==4,"single pole was not replicated per lane");
        for(var p:zero.holders)h.assertTrue(plan.holders.contains(p.above(3)),"height slider failed to move entire pole module");
        var start=plan.path.at(0);
        h.assertTrue(plan.holders.stream().allMatch(p->p.getX()==(int)Math.floor(start.x()-3)||p.getX()==(int)Math.floor(start.x()+3)),"independent holder did not align to base track markers");
        var player=prepare(h,plan,"ACL_DoublePole");act(player,0,req);
        h.runAfterDelay(25,()->{act(player,1,null);for(var p:footprint(plan))h.assertTrue(h.getLevel().getBlockState(p).isAir(),"combined undo left base or independent pole");h.succeed();});
    }

    @GameTest(template="empty",timeoutTicks=160)
    public static void allConnectorPortsClearTunnelUndoRedo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();seeds.add(new RailRequest.Seed(4,0,0,AllBlocks.TRACK.getDefaultState()));
        seeds.add(new RailRequest.Seed(4,6,0,cee("catenary_holder")));
        String[] types={"connector","double_connector","triple_connector","quad_connector","insulator"};
        int portCount=0;
        for(int i=0;i<types.length;i++) {
            var state=cee(types[i]).setValue(BlockStateProperties.FACING,Direction.EAST);
            h.assertTrue(!state.isAir(),"connector registry missing");
            portCount+=((ElectricalDeviceBlock<?>)state.getBlock()).getNodePositions(null,BlockPos.ZERO,state).size();
            seeds.add(new RailRequest.Seed(i*2,8,0,state));
        }
        var req=request(line(h,32),template(seeds,9,16),null,0);var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.terminalWires.size()==2*portCount&&portCount>=4,"connector port mapping lost terminals");
        var player=prepare(h,plan,"ACL_Tunnel");var level=h.getLevel();
        for(var p:footprint(plan))if(plan.clearsTarget(p))level.setBlock(p,Blocks.STONE.defaultBlockState(),2|16);
        Map<BlockPos,BlockState> before=new HashMap<>();for(var p:footprint(plan))before.put(p,level.getBlockState(p));
        act(player,0,req);var sd=InfrastructureSavedData.load(level);
        h.runAfterDelay(25,()->{
            for(var wire:plan.terminalWires) {
                h.assertTrue(wire.fromId()==wire.toId()&&wire.from().getX()==wire.to().getX(),"ordinary wire crossed a port or parallel run");
                var edge=new InWorldNodeConnection(new InWorldNode(wire.fromId(),wire.from()),new InWorldNode(wire.toId(),wire.to()));
                h.assertTrue(sd.getConnectionData(edge)!=null&&sd.getConnectionData(edge).wireType()==CEEWireTypes.STANDARD.get(),"native insulated wire missing after ticks");
            }
            var saved=sd.save(new CompoundTag(),level.registryAccess());
            h.assertTrue(saved.getList("Nodes",10).stream().anyMatch(t->!((CompoundTag)t).getList("ConnectedNodes",10).isEmpty()),"ordinary wires not serialized");
            act(player,1,null);
            for(var e:before.entrySet())h.assertTrue(level.getBlockState(e.getKey()).equals(e.getValue()),"tunnel undo did not restore replaced stone");
            for(var p:plan.electricalNodes.keySet())h.assertTrue(sd.getNodesAt(p).isEmpty(),"undo left terminal node data");
            h.runAfterDelay(25,()->{act(player,2,null);h.assertTrue(plan.electricalNodes.keySet().stream().allMatch(p->level.getBlockState(p).equals(plan.blocks.get(p))),"redo did not replace tunnel blocks");h.succeed();});
        });
    }

    @GameTest(template="empty",timeoutTicks=100)
    public static void ordinaryExternalWiresProtectUndo(GameTestHelper h) {
        var base=template(List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(0,8,0,cee("connector"))),1,16);
        var req=request(line(h,32),base,null,0);var plan=new RailPlan(req);var player=prepare(h,plan,"ACL_ExternalWire");act(player,0,req);
        var level=h.getLevel();var sd=InfrastructureSavedData.load(level);var own=plan.terminalWires.getFirst();var external=own.from().east(3);
        level.setBlock(external,cee("connector"),2|16);((ElectricalDeviceBlock<?>)cee("connector").getBlock()).ensureNodesExist(level,external,cee("connector"));
        var node=new InWorldNode(own.fromId(),own.from());int id=sd.getNodesAt(external).getFirst().node.id();
        var other=new InWorldNode(id,external);sd.connect(node,other,CEEWireTypes.COPPER.get());
        h.runAfterDelay(25,()->{
            denied(h,()->act(player,1,null),"undo removed an external ordinary wire");h.assertTrue(sd.isConnected(node,other),"external wire changed");h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=160)
    public static void strutPortalNativeGraphPersistenceAndUndo(GameTestHelper h) {
        var tracks=template(List.of(new RailRequest.Seed(2,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(8,0,0,AllBlocks.TRACK.getDefaultState())),11,1);
        var a=new BlockPos(0,8,0);var b=new BlockPos(10,8,0);
        var pole=new RailTemplate("Portal",List.of(new RailRequest.Seed(2,6,0,cee("catenary_holder")),new RailRequest.Seed(8,6,0,cee("catenary_holder")),new RailRequest.Seed(0,8,0,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.EAST)),new RailRequest.Seed(10,8,0,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.WEST))),11,1,List.of(new RailTemplate.Strut(a,b)));
        h.assertTrue(pole.equals(RailTemplate.load(pole.save())),"strut template graph was not persisted");
        var req=request(line(h,32),tracks,pole,2);var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.struts.size()==3&&plan.strutFootprint.size()>plan.strutNodes.size(),"beam helper footprint not planned");
        var player=prepare(h,plan,"ACL_Strut");act(player,0,req);var level=h.getLevel();
        h.runAfterDelay(25,()->{
            RailStruts.check(level,plan);
            for(var pos:plan.strutNodes) {
                var be=(StrutBlockEntity)level.getBlockEntity(pos);var saved=be.saveWithFullMetadata(level.registryAccess());
                var restored=(StrutBlockEntity)BlockEntity.loadStatic(pos,level.getBlockState(pos),saved,level.registryAccess());
                h.assertTrue(restored!=null&&restored.getConnectionsCopy().equals(be.getConnectionsCopy()),"native beam connections did not reload");
            }
            h.assertTrue(plan.strutFootprint.stream().anyMatch(p->RailTemplate.isStrutProxy(level.getBlockState(p).getBlock())),"native beam helper blocks missing");
            act(player,1,null);
            for(var p:footprint(plan))h.assertTrue(level.getBlockState(p).isAir()&&!GirderStrutStructureShapes.hasPositionData(level,p),"strut undo left helpers or shape data");
            h.runAfterDelay(25,()->{
                act(player,2,null);RailStruts.check(level,plan);
                var own=plan.struts.getFirst().from();var other=own.east(8).south(6);
                level.setBlock(other,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.WEST),2|16);
                ((StrutBlockEntity)level.getBlockEntity(own)).addConnection(other,Direction.WEST);
                ((StrutBlockEntity)level.getBlockEntity(other)).addConnection(own,Direction.EAST);
                h.runAfterDelay(25,()->{denied(h,()->act(player,1,null),"undo removed an external beam connection");h.assertTrue(level.getBlockEntity(other) instanceof StrutBlockEntity,"external beam anchor removed");h.succeed();});
            });
        });
    }

    @GameTest(template="empty",timeoutTicks=40)
    public static void occupiedDevicesOverwrittenAndInvalidPortalRejected(GameTestHelper h) {
        var base=template(List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(0,6,0,cee("catenary_holder"))),1,16);
        var req=request(line(h,32),base,null,0);var plan=new RailPlan(req);var player=prepare(h,plan,"ACL_Occupied");var pos=plan.holders.iterator().next();var level=h.getLevel();
        level.setBlock(pos,cee("connector"),2|16);
        act(player,0,req);
        h.assertTrue(level.getBlockState(pos).getBlock()==cee("catenary_holder").getBlock(),"existing device was not overwritten");
        var four=template(List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(6,0,0,AllBlocks.TRACK.getDefaultState())),7,1);
        var wrong=template(List.of(new RailRequest.Seed(0,6,0,cee("catenary_holder")),new RailRequest.Seed(4,6,0,cee("catenary_holder"))),5,1);
        denied(h,()->new RailPlan(request(line(h,32),four,wrong,0)),"portal with wrong spacing silently stretched");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void widerRepairKeepsCEEEndpointsAndWireAligned(GameTestHelper h) {
        var base=template(List.of(new RailRequest.Seed(2,0,0,AllBlocks.TRACK.getDefaultState())),5,16);
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,180,32)).getCenter());
        var plan=new RailPlan(new RailRequest(List.of(start,start.add(new V(0,0,32))),base,null,16,0,false,false,0,0,true,true,false));
        var repair=new RailCatenaryRepair();var originals=new ArrayList<BlockPos>();var moved=new ArrayList<BlockPos>();var holder=cee("catenary_holder");
        for(int i=0;i<2;i++) {
            double station=i*16;var target=plan.path.at(station).add(new V(0,8,0));var origin=BlockPos.containing(target.x(),target.y(),target.z());originals.add(origin);
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)plan.blocks.put(origin.offset(dx,0,dz),Blocks.STONE.defaultBlockState());
            var pos=plan.resolvePosition(origin,holder,p->p.getY()==origin.getY());
            h.assertTrue(Math.max(Math.abs(pos.getX()-origin.getX()),Math.abs(pos.getZ()-origin.getZ()))>=3,"functional node stayed inside the blocked repair neighbourhood");
            // Enclose the sampled span with its two endpoints, while all nearby cells
            // around the original positions remain occupied by template structure.
            pos=i==0?origin.north(3):origin.south(3);moved.add(pos);plan.blocks.put(pos,holder);plan.holders.add(pos);
            plan.electricalNodes.put(pos,Map.copyOf(((ElectricalDeviceBlock<?>)holder.getBlock()).getNodePositions(null,pos,holder)));
            repair.add("wire",pos,origin,target,station);
        }
        plan.wires.add(new RailPlan.Wire(moved.getFirst(),moved.getLast()));repair.finish(plan,true,true);plan.validatePlacement();
        h.assertTrue(plan.holders.size()==2&&plan.wires.size()==1,"wider search lost CEE nodes or wire");
        for(var wire:plan.wires)h.assertTrue(plan.holders.contains(wire.from())&&plan.holders.contains(wire.to()),"wire retained a displaced endpoint");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=180)
    public static void overwrittenStrutPortalCanBeRestored(GameTestHelper h) {
        var tracks=template(List.of(new RailRequest.Seed(2,0,0,AllBlocks.TRACK.getDefaultState())),11,1);
        var a=new BlockPos(0,8,0);var b=new BlockPos(10,8,0);
        var pole=new RailTemplate("Portal overwrite",List.of(new RailRequest.Seed(2,6,0,cee("catenary_holder")),new RailRequest.Seed(0,8,0,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.EAST)),new RailRequest.Seed(10,8,0,cee("concrete_pole_strut").setValue(StrutBlock.FACING,Direction.WEST))),11,1,List.of(new RailTemplate.Strut(a,b)));
        var req=request(line(h,32),tracks,pole,2);var plan=new RailPlan(req);var player=prepare(h,plan,"ACL_StrutOverwrite6");act(player,0,req);
        h.runAfterDelay(25,()->{act(player,0,req);h.runAfterDelay(25,()->{act(player,1,null);RailStruts.check(h.getLevel(),plan);h.runAfterDelay(25,()->{act(player,1,null);for(var pos:footprint(plan))h.assertTrue(h.getLevel().getBlockState(pos).isAir(),"strut overwrite undo left blocks");h.succeed();});});});
    }

}
