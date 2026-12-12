package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import de.mrjulsen.paw.block.abstractions.AbstractRotatableBlock;
import de.mrjulsen.paw.blockentity.CantileverBlockEntity;
import de.mrjulsen.paw.registry.ModWireRegistry;
import de.mrjulsen.wires.graph.*;
import de.mrjulsen.wires.graph.data.node.BlockConnectorNodeData;
import de.mrjulsen.wires.item.CustomData;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.*;
import org.apache.commons.lang3.mutable.MutableInt;
import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailPWGameTests {
    @GameTest(template="empty")
    public static void placedArmInheritsMastPose(GameTestHelper h){
        var level=h.getLevel();var mast=h.absolutePos(new BlockPos(42,25,24));
        level.setBlock(mast,paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST),2|16);
        var pivot=new RailPose(.25,.125,-.375,Math.PI/16);
        RailPoseStore.set(level,mast,pivot);
        var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"ACL_Arm55"));
        player.setPos(mast.east(3).getCenter());player.setYRot(90);
        var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
        var item=paw("cantilever_brown").getBlock().asItem();
        var stack=new net.minecraft.world.item.ItemStack(item);
        player.setItemInHand(hand,stack);
        var where=net.minecraft.world.phys.Vec3.atLowerCornerOf(mast).add(pivot.point(new net.minecraft.world.phys.Vec3(.8,.5,.5)));
        var hit=new net.minecraft.world.phys.BlockHitResult(where,Direction.EAST,mast,false);
        var context=new net.minecraft.world.item.context.BlockPlaceContext(player,hand,stack,hit);
        h.assertTrue(item instanceof de.mrjulsen.paw.item.CantileverBlockItem<?>,"wrong arm item "+item);
        h.assertTrue(((net.minecraft.world.item.BlockItem)item).place(context).consumesAction(),"P&W rejected arm");
        var arm=mast.east();var pose=RailPoseStore.get(level,arm);
        h.assertTrue(level.getBlockEntity(arm) instanceof CantileverBlockEntity&&pose!=null,"missing placed arm or pose");
        var expected=pivot.point(new net.minecraft.world.phys.Vec3(1.5,.5,.5));
        h.assertTrue(pose.point(new net.minecraft.world.phys.Vec3(.5,.5,.5)).add(1,0,0).distanceTo(expected)<1e-8
            &&pose.radians()==pivot.radians(),"arm rotated about its own block");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void nativeOcclusionNeverExtendsInputRay(GameTestHelper h){
        var from=new net.minecraft.world.phys.Vec3(500.222,-46,-1100.517);
        var end=from.add(0,0,4);
        for(var bad:List.of(new net.minecraft.world.phys.Vec3(20481032,127,20593672),
                end.add(0,0,2),from.add(0,0,-1),from.add(.25,0,2))){
            h.assertTrue(RailPickRay.bounded(from,end,bad).to().equals(from),"invalid native hit exposed a block behind it");
        }
        h.assertTrue(RailPickRay.bounded(from,end,null).to().equals(end),"miss shortened the ray");
        var wall=from.add(0,0,2);
        h.assertTrue(RailPickRay.bounded(from,end,wall).to().equals(wall),"foreground occlusion lost");
        var far=new net.minecraft.world.phys.Vec3(20481032,127,20593672);
        h.assertTrue(RailPickRay.bounded(far,far.add(0,0,4),far.add(0,0,3)).to().equals(far.add(0,0,3)),"short local ray in distant plot rejected");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void movedCantileverPicksBothArmsAndRespectsWalls(GameTestHelper h){
        var level=h.getLevel();var host=h.absolutePos(new BlockPos(25,16,16));
        var template=module(false,2);var seed=template.seeds().getFirst();var state=seed.state();
        level.setBlock(host.offset(RailPW.supportOffset(state)),Blocks.IRON_BLOCK.defaultBlockState(),2|16);
        level.setBlock(host,state,2|16);
        var arm=(CantileverBlockEntity)level.getBlockEntity(host);
        arm.loadWithComponents(template.pawData().get(seed.pos()),level.registryAccess());
        RailPoseStore.set(level,host,new RailPose(0,0,0));
        var before=List.of(arm.getCantileverInteractionShape(0),arm.getCantileverInteractionShape(1));
        var pose=new RailPose(8,.5,-1,Math.PI/6);RailPoseStore.set(level,host,pose);
        var origin=net.minecraft.world.phys.Vec3.atLowerCornerOf(host);
        for(int i=0;i<before.size();i++){
            var data=arm.getCantileverInteractionShape(i);
            var front=RailPWPicking.point(data.front());
            h.assertTrue(front.distanceTo(origin.add(pose.point(RailPWPicking.point(before.get(i).front()).subtract(origin))))<1e-7,"arm tip failed to move");
            var root=RailPWPicking.point(data.stayTubeRoot());
            var target=root.lerp(front,.75);var from=target.add(0,3,0);
            var ray=new net.minecraft.world.level.ClipContext(from,target.add(0,-.5,0),net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE,net.minecraft.world.phys.shapes.CollisionContext.empty());
            h.assertTrue(ray.getBlockShape(state,level,host).isEmpty(),"placeholder box still intercepts the pick");
            var hit=level.clip(ray);h.assertTrue(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK&&hit.getBlockPos().equals(host),"posed arm was not picked");
            var wall=BlockPos.containing(target.add(0,1.4,0));level.setBlock(wall,Blocks.STONE.defaultBlockState(),2|16);
            h.assertTrue(level.clip(ray).getBlockPos().equals(wall),"picked arm through foreground wall");
            level.removeBlock(wall,false);
        }
        level.removeBlock(host,false);level.removeBlock(host.offset(RailPW.supportOffset(state)),false);h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void combinedTemplateAddsContactFramesOnlyOnTightSpans(GameTestHelper h){
        var pole=module(false,1);var parts=new ArrayList<RailRequest.Seed>();
        for(var s:pole.seeds())parts.add(s.state().is(Blocks.IRON_BLOCK)?new RailRequest.Seed(s.x(),s.y(),s.z(),paw("h_beam_mast_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST)):s);
        var arm=parts.getFirst();var contact=RailPW.ports(arm.state(),RailPW.config(pole,arm)).getFirst().contact();
        double x=arm.x()+contact.x-.5;
        parts.add(new RailRequest.Seed((int)Math.floor(x),0,0,AllBlocks.TRACK.getDefaultState(),x-Math.floor(x),0));
        var template=new RailTemplate("36m contact module",parts,24,36,List.of(),pole.pawData());
        var start=new V(230.5,140.5,370.5);var req=new RailRequest(List.of(start,start.add(new V(0,0,144))),template,null,32,0,false,false,0,0,true);
        var straight=new RailPlan(req);straight.validatePlacement();h.assertTrue(straight.pwWires.size()==4,"straight spacing changed");
        var spec=RailAlignmentGameTests.spec(0,List.of(RailAlignmentGameTests.arc(100,100,0)),List.of());
        var curve=new RailPlan(req.aligned(spec));curve.validatePlacement();
        h.assertTrue(curve.pwNodes.size()==9&&curve.pwWires.size()==8,"tight spans did not receive complete intermediate frames");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=180,batch="waxed35")
    public static void waxedFreeEndSurvivesWithOneColumn(GameTestHelper h){
        var seeds=new ArrayList<RailRequest.Seed>();
        seeds.add(new RailRequest.Seed(5,0,0,AllBlocks.TRACK.getDefaultState()));
        for(int y=0;y<=7;y++)seeds.add(new RailRequest.Seed(0,y,0,paw("waxed_lattice_mast_weathered")));
        var wax=paw("waxed_power_line_bracket_oxidized");var plain=paw("power_line_bracket_galvanized");
        for(int x=1;x<=7;x++){
            var state=(x%2==1?wax:plain).setValue(AbstractRotatableBlock.FACING,x<=4?Direction.EAST:Direction.WEST)
                .setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==1||x==7?
                    de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE);
            seeds.add(new RailRequest.Seed(x,7,0,state));
        }
        var template=new RailTemplate("Mixed wax, missing opposite mast",seeds,9,16,List.of());
        var pos=RailPlan.point(h.absolutePos(new BlockPos(720,160,190)).getCenter());
        for(boolean precise:new boolean[]{false,true}){
            var start=pos.add(new V(precise?40:0,0,0));var request=new RailRequest(List.of(start,start.add(new V(0,0,32))),template,null,16,0,false,false,0,0,true,false,false);
            if(precise)request=request.placement(new RailPlacement(RailExistingRoute.EMPTY,new RailPlacement.Bridge(true,0,0,0,0,true,true)));
            var plan=new RailPlan(request);plan.validatePlacement();
            h.assertTrue(plan.blocks.values().stream().filter(s->s.is(wax.getBlock())).count()==12,"waxed material lost");
            h.assertTrue(plan.blocks.values().stream().filter(s->s.is(plain.getBlock())).count()==9,"plain material lost");
            var player=prepare(h,plan,precise?"ACL_WaxFine":"ACL_WaxNative");act(player,0,request);
            h.runAfterDelay(28,()->{
                for(var e:plan.blocks.entrySet())if(RailPW.bracket(e.getValue()))h.assertTrue(h.getLevel().getBlockState(e.getKey()).is(e.getValue().getBlock())
                    &&e.getValue().canSurvive(h.getLevel(),e.getKey()),"free end detached or wax changed");
            });
        }
        h.runAfterDelay(32,h::succeed);
    }
    @GameTest(template="empty",timeoutTicks=160,batch="ballastPortal33")
    public static void cobblestoneAndLatticePortalBuildInWorld(GameTestHelper h){
        var seeds=new ArrayList<RailRequest.Seed>();
        var mast=paw("lattice_mast_galvanized");
        var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
        for(int z=0;z<16;z++)for(int x=0;x<21;x++)if(z!=8||x!=3&&x!=17)
            seeds.add(new RailRequest.Seed(x,0,z,Blocks.COBBLESTONE.defaultBlockState()));
        for(int x:new int[]{7,13})seeds.add(new RailRequest.Seed(x,1,8,AllBlocks.TRACK.getDefaultState()));
        for(int x:new int[]{3,17})for(int y=0;y<=10;y++)
            seeds.add(new RailRequest.Seed(x,y,8,mast.setValue(AbstractRotatableBlock.FACING,x==3?Direction.EAST:Direction.WEST)));
        for(int x=4;x<17;x++)seeds.add(new RailRequest.Seed(x,8,8,beam.setValue(AbstractRotatableBlock.FACING,x<=10?Direction.EAST:Direction.WEST)
            .setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==4||x==16?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        for(int x:new int[]{7,13})seeds.add(new RailRequest.Seed(x,9,8,paw("insulator_green")));
        var origin=RailPlan.point(h.absolutePos(new BlockPos(120,190,100)).getCenter());
        var req=new RailRequest(List.of(origin,origin.add(new V(33,0,43))),new RailTemplate("圆石门架",seeds,21,16,List.of()),null,16,0,false,false,0,0,true,false,false);
        var plan=new RailPlan(req);plan.validatePlacement();
        var feet=plan.blocks.entrySet().stream().filter(e->e.getValue().is(mast.getBlock())&&Blocks.COBBLESTONE.defaultBlockState().equals(plan.blocks.get(e.getKey().below()))).map(Map.Entry::getKey).toList();
        h.assertTrue(!feet.isEmpty()&&!plan.pwWires.isEmpty(),"fixture must seat masts on ballast and generate wires");
        var player=prepare(h,plan,"ACL_Ballast33");var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());act(player,0,req);
        h.runAfterDelay(28,()->{
            for(var foot:feet)h.assertTrue(h.getLevel().getBlockState(foot).is(mast.getBlock())&&h.getLevel().getBlockState(foot.below()).is(Blocks.COBBLESTONE),"mast or ballast lost after native updates");
            RailServer.checkConnections(h.getLevel(),RailServer.historyAction(player,1,h.getLevel().dimension().location()).plan());
            act(player,1,null);h.runAfterDelay(26,()->{act(player,2,null);RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
        });
    }
    @GameTest(template="empty",timeoutTicks=160,batch="singleSide33")
    public static void independentMastsOnBothSidesCarryNativeWires(GameTestHelper h){
        var req=request(h,true,false,1);
        java.util.function.Consumer<RailPlacement.Side> buildSide=side->{
            var q=req.placement(new RailPlacement(RailExistingRoute.EMPTY,RailPlacement.Bridge.OFF,side));
            var plan=new RailPlan(q);plan.validatePlacement();var origin=plan.path.at(0);
            double lane=RailTerrain.center(q.base());
            for(var e:plan.blocks.entrySet())if(e.getValue().is(Blocks.IRON_BLOCK)){
                double lateral=e.getKey().getX()+.5-origin.x()-lane;
                h.assertTrue(side==RailPlacement.Side.LEFT?lateral>0:lateral<0,"mast ended up on the wrong side");
            }
            h.assertTrue(!plan.pwWires.isEmpty(),"no contact wires");var player=prepare(h,plan,"ACL_Side33");act(player,0,q);
            RailServer.checkConnections(h.getLevel(),RailServer.historyAction(player,1,h.getLevel().dimension().location()).plan());
            h.runAfterDelay(26,()->act(player,1,null));
        };
        buildSide.accept(RailPlacement.Side.LEFT);h.runAfterDelay(56,()->buildSide.accept(RailPlacement.Side.RIGHT));
        h.runAfterDelay(90,h::succeed);
    }
    @GameTest(template="empty",timeoutTicks=280,batch="pwFineSeam32")
    public static void continuedFineFrameUsesBothPosedEnds(GameTestHelper h){
        var source=module(false,1);var mast=paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        var parts=source.seeds().stream().map(s->s.state().is(Blocks.IRON_BLOCK)?new RailRequest.Seed(s.x(),s.y(),s.z(),mast):s).toList();
        var pole=new RailTemplate("Fine seam",parts,source.width(),1,List.of(),source.pawData());
        RailProjectGameTests.continuation(h,pole,176,true,new RailPlacement(RailExistingRoute.EMPTY,new RailPlacement.Bridge(true,0,.0625,0,-360.0/256,true,true)));
    }

    @GameTest(template="empty",timeoutTicks=180,batch="pwFine32")
    public static void preciseFrameUsesNativeWireShapeAndHistory(GameTestHelper h) throws java.io.IOException {
        var nativePole=module(false,1);var mast=paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        var members=nativePole.seeds().stream().map(s->s.state().is(Blocks.IRON_BLOCK)?new RailRequest.Seed(s.x(),s.y(),s.z(),mast):s).toList();
        var pole=new RailTemplate("Fine mast",members,nativePole.width(),1,List.of(),nativePole.pawData());
        var seed=members.getFirst();var nativeContact=RailPW.ports(seed.state(),RailPW.config(pole,seed)).getFirst().contact();
        double track=seed.x()+nativeContact.x-.5;var combined=new ArrayList<>(members);
        combined.add(new RailRequest.Seed((int)Math.floor(track),0,0,AllBlocks.TRACK.getDefaultState(),track-Math.floor(track),0));
        var base=new RailTemplate("Fine frame",combined,24,16,List.of(),pole.pawData());
        var origin=RailPlan.point(h.absolutePos(new BlockPos(6400,108,6400)).getCenter());
        var tuning=new RailPlacement.Bridge(true,0,.0625,.0625,360.0/256,true,true);
        var req=new RailRequest(List.of(origin,origin.add(new V(0,0,32))),base,null,16,0,false,false,0,0,true)
            .placement(new RailPlacement(RailExistingRoute.EMPTY,tuning));
        var trackBase=new RailTemplate("Track",combined.stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).toList(),24,1,List.of());
        var independent=new RailPlan(new RailRequest(req.controls(),trackBase,pole,16,0,false,false,0,0,true).placement(req.placement()));
        independent.validatePlacement();h.assertTrue(independent.poses.size()==30&&independent.pwWires.size()==2,"independent module lost fine poses");
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try{req.write(buf);h.assertTrue(req.equals(RailRequest.read(buf)),"fine request roundtrip");}finally{buf.release();}
        var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.poses.size()==30&&plan.pwWires.size()==2,"missing fine frame or spans");
        var node=plan.pwNodes.keySet().iterator().next();var foot=node.west().below(8);var pose=plan.poses.get(foot);
        h.assertTrue(pose!=null&&Math.abs(pose.dx()-.0625)<1e-8&&Math.abs(pose.dz()-.0625)<1e-8&&Math.abs(pose.radians()-Math.PI/128)<1e-8,"wrong frame pivot or step");
        var p=prepare(h,plan,"ACL_Pose32");var level=h.getLevel();var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());
        act(p,0,req);var built=RailServer.historyAction(p,1,level.dimension().location()).plan();
        RailServer.checkConnections(level,built);
        var port=built.receipt().ports().getFirst();
        h.assertTrue(port.pose()!=null&&RailSeam.load(built.receipt().save()).equals(built.receipt()),"seam lost pose");
        Set<net.minecraft.world.level.ChunkPos> checked=new HashSet<>();
        for(var entry:plan.poses.entrySet()){
            var cp=new net.minecraft.world.level.ChunkPos(entry.getKey());if(!checked.add(cp))continue;
            var chunk=level.getChunkAt(entry.getKey());
            var file=java.nio.file.Files.createTempFile(java.nio.file.Path.of("."),"pw-frame-", ".nbt");
            try{
                var tag=net.minecraft.world.level.chunk.storage.ChunkSerializer.write(level,chunk);
                NbtIo.writeCompressed(tag,file);
                var data=NbtIo.readCompressed(file,NbtAccounter.create(64L*1024*1024));
                var info=new net.minecraft.world.level.chunk.storage.RegionStorageInfo("rail-test",level.dimension(),"chunk");
                var loaded=net.minecraft.world.level.chunk.storage.ChunkSerializer.read(level,level.getPoiManager(),info,cp,data);
                var reloaded=((net.minecraft.world.level.chunk.ImposterProtoChunk)loaded).getWrapped();
                h.assertTrue(entry.getValue().equals(RailPoseStore.get(reloaded,entry.getKey())),"chunk reload lost pose");
            }finally{java.nio.file.Files.deleteIfExists(file);}
        }
        h.assertTrue(checked.size()>=2,"test did not cross a chunk boundary");
        var nativeShape=mast.getShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,foot);
        h.assertTrue(!net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(pose.shape(nativeShape),mast.getCollisionShape(level,foot),net.minecraft.world.phys.shapes.BooleanOp.NOT_SAME),"native collision used stale shape");
        h.runAfterDelay(25,()->{
            act(p,1,null);h.assertTrue(RailPoseStore.get(level,foot)==null,"undo left pose");
            h.runAfterDelay(25,()->{
                act(p,2,null);h.assertTrue(pose.equals(RailPoseStore.get(level,foot)),"redo lost pose");
                level.setBlock(foot,Blocks.AIR.defaultBlockState(),2|16);
                level.setBlock(foot,mast,2|16);h.assertTrue(RailPoseStore.get(level,foot)==null,"manual replacement inherited pose");
                RailAlignmentGameTests.unpin(h,pinned);h.succeed();
            });
        });
    }

    @GameTest(template="empty",timeoutTicks=160,batch="pwFine32")
    public static void rotatedPortalFootAndBeamRemainSelectableAcrossCells(GameTestHelper h){
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int z=0;z<16;z++)for(int x=0;x<21;x++)seeds.add(new RailRequest.Seed(x,0,z,Blocks.STONE_BRICKS.defaultBlockState()));
        seeds.add(new RailRequest.Seed(10,1,4,AllBlocks.TRACK.getDefaultState()));
        var mast=paw("lattice_mast_galvanized");var beam=paw("power_line_bracket_galvanized");
        for(int x:new int[]{2,18})for(int y=1;y<=8;y++)seeds.add(new RailRequest.Seed(x,y,4,mast));
        for(int x=3;x<18;x++)if(x!=9&&x!=10)seeds.add(new RailRequest.Seed(x,8,4,beam.setValue(AbstractRotatableBlock.FACING,x<=10?Direction.EAST:Direction.WEST)
            .setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==3||x==17?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        var origin=RailPlan.point(h.absolutePos(new BlockPos(7200,100,6400)).getCenter());
        var base=new RailTemplate("Fine bridge",seeds,21,16,List.of());
        var raw=new RailRequest(List.of(origin,origin.add(new V(0,0,32))),base,null,16,0,false,false,0,0,false);
        var options=new RailPlacement.Bridge(true,.125,0,0,4*360.0/256,true,true);
        var req=raw.placement(new RailPlacement(RailExistingRoute.EMPTY,options));var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.poses.keySet().stream().filter(pos->RailPW.bracket(plan.blocks.get(pos))).count()==30,"fine portal did not complete the two missing beam segments");
        var far=plan.poses.entrySet().stream().filter(e->plan.blocks.get(e.getKey()).is(mast.getBlock())).max(Comparator.comparingDouble(e->Math.abs(e.getValue().dz())+e.getKey().getY()*.001)).orElseThrow();
        var host=far.getKey();var pose=far.getValue();
        h.assertTrue(Math.abs(pose.dz()+16*Math.sin(Math.PI/32))<1e-8,"opposite column did not rotate about the left foot");
        var p=prepare(h,plan,"ACL_PoseBridge");var level=h.getLevel();var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());
        act(p,0,req);
        var point=host.getCenter().add(pose.dx(),0,pose.dz());
        var ray=new net.minecraft.world.level.ClipContext(point.add(0,2,0),point.add(0,-1,0),net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,net.minecraft.world.phys.shapes.CollisionContext.empty());
        h.assertTrue(level.clip(ray).getBlockPos().equals(host),"cross-cell pick missed the posed column");
        h.assertTrue(!level.noCollision(net.minecraft.world.phys.AABB.ofSize(point,.1,.1,.1)),"cross-cell collision missed the posed column");
        h.assertTrue(level.noCollision(net.minecraft.world.phys.AABB.ofSize(host.getCenter(),.1,.1,.1)),"ghost collision in native host");
        var impossible=new RailPlacement.Bridge(true,4,0,0,options.yaw(),true,true);
        var narrow=new RailPlan(raw.placement(new RailPlacement(RailExistingRoute.EMPTY,impossible)));
        narrow.validatePlacement();
        h.assertTrue(narrow.shortSetbackFrames==2,"missing nonblocking setback warning");
        var strips=new RailTemplate("Two narrow ledges",seeds.stream().filter(seed->seed.y()>0||seed.x()==2||seed.x()==18).toList(),21,16,List.of());
        var straight=new RailRequest(raw.controls(),strips,null,16,0,false,false,0,0,false);
        var centred=new RailPlan(straight.placement(new RailPlacement(RailExistingRoute.EMPTY,new RailPlacement.Bridge(true,0,0,0,0,true,true))));
        var recovered=new RailPlan(straight.placement(new RailPlacement(RailExistingRoute.EMPTY,new RailPlacement.Bridge(true,0,0,.75,0,true,true))));
        recovered.validatePlacement();
        h.assertTrue(centred.adjustedFrames==0&&recovered.adjustedFrames==2&&recovered.unsupportedFrames==0,"did not recover both feet on both narrow ledges");
        for(var e:centred.poses.entrySet()){
            var nativeHost=e.getKey();var adjusted=recovered.poses.get(nativeHost);
            h.assertTrue(adjusted!=null&&Math.abs(adjusted.dx()-e.getValue().dx())<.2&&adjusted.dz()==e.getValue().dz()
                &&adjusted.radians()==e.getValue().radians(),"foot correction split the portal or changed its heading");
        }
        h.runAfterDelay(25,()->{
            for(var pos:plan.poses.keySet())h.assertTrue(level.getBlockState(pos).getBlock()==plan.blocks.get(pos).getBlock()&&level.getBlockState(pos).canSurvive(level,pos),"posed portal lost a support");
            act(p,1,null);h.assertTrue(level.noCollision(net.minecraft.world.phys.AABB.ofSize(point,.1,.1,.1)),"undo left overhang collision");
            RailAlignmentGameTests.unpin(h,pinned);h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=200)
    public static void continuedPWHoldsAlternationAndNativeWireGraph(GameTestHelper h){RailProjectGameTests.continuation(h,module(true,1),185,true);}
    @GameTest(template="empty",timeoutTicks=140)
    public static void retrofitExistingRailWithPWUsesNativePorts(GameTestHelper h){
        var main=RailAlignmentGameTests.request(h,193,RailAlignmentGameTests.spec(0,List.of(RailAlignmentGameTests.straight(64)),List.of()),1);
        var first=new RailPlan(main);var p=prepare(h,first,"ACL_PWRetrofit");var pinned=RailAlignmentGameTests.pin(h,first,new HashSet<>());act(p,0,main);
        h.runAfterDelay(26,()->{
            var route=RailExistingRoute.between(h.getLevel(),first.curves.getFirst().bePositions.getFirst(),first.terminals.getFirst());
            var req=new RailRequest(main.controls(),main.base(),module(true,1),16,0,false,false,0,0,true,true,false).placement(new RailPlacement(route,RailPlacement.Bridge.OFF));
            var plan=new RailPlan(req);RailAlignmentGameTests.pin(h,plan,pinned);act(p,0,req);
            h.assertTrue(plan.curves.isEmpty()&&plan.pwWires.size()>4,"P&W retrofit missing native spans");route.verify(h.getLevel());
            h.runAfterDelay(26,()->{act(p,1,null);RailServer.checkConnections(h.getLevel(),first);route.verify(h.getLevel());RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
        });
    }
    @GameTest(template="empty",timeoutTicks=180,batch="pwCee28")
    public static void pwConnectorsWithCeeInterfaceSaveBuildAndUndo(GameTestHelper h) {
        boolean overlap=Boolean.getBoolean("axiom.loft.pwCeeOverlap");
        for(var id:List.of("cantilever_brown","cantilever_green","insulator_brown","insulator_green","u_insulator_brown","u_insulator_green","v_insulator_brown","v_insulator_green")) {
            var state=paw(id);
            if(overlap)h.assertTrue(state.getBlock() instanceof com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock<?>,"compatibility fixture did not add CEE interface: "+id);
            RailStructures.validateSeed(new RailRequest.Seed(12,30,4,state));
            h.assertTrue(RailStructures.isPWNode(state)&&!RailStructures.isElectrical(state),"P&W connector was classified as a CEE run");
        }
        // The same validation guards clipboard capture and server construction.
        var original=request(h,false,true,1);var template=original.base();
        var slots=new RailPresets.Data(Map.of("Base",template,"Bridge",template,"Tunnel",template,"Pole",module(true,1)),new CompoundTag());
        var saved=RailPresets.decode(RailPresets.encode(slots));h.assertTrue(saved.templates().equals(slots.templates()),"P&W preset lost block/design data");
        var req=new RailRequest(original.controls(),saved.templates().get("Bridge"),null,16,0,false,false,0,0,true);
        var buf=new FriendlyByteBuf(Unpooled.buffer());try{req.write(buf);req=RailRequest.read(buf);}finally{buf.release();}
        var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.pwNodes.size()==21&&plan.pwWires.size()==14,"P&W connector or wire was lost");
        h.assertTrue(plan.electricalNodes.isEmpty()&&plan.wires.isEmpty()&&plan.terminalWires.isEmpty(),"P&W created duplicate CEE runs");
        var unknown=BuiltInRegistries.BLOCK.stream().map(b->b.defaultBlockState()).filter(s->s.getBlock() instanceof com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock<?> && !RailStructures.isElectrical(s)&&!RailStructures.isPole(s)&&!RailStructures.isPWNode(s)).findFirst().orElseThrow();
        denied(h,()->RailStructures.validateSeed(new RailRequest.Seed(0,0,0,unknown)),"unsupported electrical device accepted");
        var player=prepare(h,plan,"ACL_PWCEE28");act(player,0,req);
        h.runAfterDelay(25,()->{
            // The server creates its own plan and populates native node/edge IDs on apply.
            var placed=RailServer.historyAction(player,1,h.getLevel().dimension().location()).plan();
            RailServer.checkConnections(h.getLevel(),placed);act(player,1,null);
            for(var pos:plan.blocks.keySet())h.assertTrue(h.getLevel().getBlockState(pos).isAir(),"P&W/CEE overlap undo left blocks");
            h.runAfterDelay(25,()->{act(player,2,null);h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),placed);System.out.println("ACL P&W/CEE overlap="+overlap+": 8 connector types validated; presets, packet, 21 nodes / 14 wires and undo/redo passed");h.succeed();});});
        });
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void bridgeSideMastsStayOnDeckAfterNativeUpdatesAndUndo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int z=0;z<16;z++)for(int x=0;x<17;x++)seeds.add(new RailRequest.Seed(x,0,z,Blocks.STONE_BRICKS.defaultBlockState()));
        var mast=paw("lattice_mast_galvanized");var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
        for(int x:new int[]{2,14}) {
            boolean left=x==2;var facing=left?Direction.WEST:Direction.EAST;
            for(int y=1;y<=10;y++)seeds.add(new RailRequest.Seed(x,y,0,mast.setValue(AbstractRotatableBlock.FACING,facing)));
            for(int n=1;n<=2;n++)seeds.add(new RailRequest.Seed(x+(left?-n:n),8,0,beam.setValue(AbstractRotatableBlock.FACING,facing).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,n==1?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
            seeds.add(new RailRequest.Seed(x+(left?-2:2),9,0,paw("insulator_green")));
            var arm=paw("cantilever_green").setValue(AbstractRotatableBlock.FACING,facing.getOpposite());
            int armX=x+(left?1:-1);seeds.add(new RailRequest.Seed(armX,6,0,arm));
            var contact=RailPW.ports(arm,RailPWConfig.sanitize(new CompoundTag())).getFirst().contact();double trackX=armX+contact.x-.5;
            seeds.add(new RailRequest.Seed((int)Math.floor(trackX),1,0,AllBlocks.TRACK.getDefaultState(),trackX-Math.floor(trackX),0));
        }
        var base=new RailTemplate("Bridge side masts",seeds,17,16,List.of());
        var start=RailPlan.point(h.absolutePos(new BlockPos(4200,190,5200)).getCenter());
        var req=new RailRequest(List.of(start,start.add(new V(20,0,64))),base,null,16,0,false,false,0,0,true,true,false);
        var c=new RailTerrain.Config(base,null,8);var selected=new RailTerrain.Selection(c,List.of(new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,0,RailPlan.createPath(req).length())));
        var plan=new RailPlan(req,selected);plan.validatePlacement();var p=prepare(h,plan,"ACL_Bridge24");
        var before=RailServer.preflight(p,plan);
        for(var e:plan.blocks.entrySet())RailServer.placeBlock(h.getLevel(),plan,e.getKey(),e.getValue());RailServer.finishApply(h.getLevel(),plan);
        h.runAfterDelay(30,()->{
            RailServer.checkConnections(h.getLevel(),plan);int feet=0;
            for(var e:plan.blocks.entrySet())if(RailPWConfig.isPW(e.getValue())) {
                h.assertTrue(h.getLevel().getBlockState(e.getKey()).equals(e.getValue())&&e.getValue().canSurvive(h.getLevel(),e.getKey()),"bridge side structure changed after native updates");
                if(e.getValue().getBlock()==mast.getBlock()&&plan.blocks.getOrDefault(e.getKey().below(),Blocks.AIR.defaultBlockState()).is(Blocks.STONE_BRICKS))feet++;
            }
            h.assertTrue(feet==2*((int)Math.floor(plan.path.length()/16)+1),"single-sided bridge masts lost their deck feet");
            RailServer.remove(h.getLevel(),plan,before);
            h.assertTrue(plan.blocks.keySet().stream().allMatch(pos->h.getLevel().getBlockState(pos).equals(before.get(pos))),"bridge undo did not restore cleared space");h.succeed();
        });
    }
    @GameTest(template="empty",timeoutTicks=200)
    public static void radius200BridgePortalsStayOnDeckWithinTemplateClearance(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int z=0;z<16;z++)for(int x=0;x<19;x++)seeds.add(new RailRequest.Seed(x,0,z,Blocks.STONE_BRICKS.defaultBlockState()));
        for(int x:new int[]{6,12})seeds.add(new RailRequest.Seed(x,1,0,AllBlocks.TRACK.getDefaultState()));
        var mast=paw("lattice_mast_galvanized");
        for(int x:new int[]{1,17})for(int y=1;y<=10;y++)seeds.add(new RailRequest.Seed(x,y,0,mast.setValue(AbstractRotatableBlock.FACING,x==1?Direction.EAST:Direction.WEST)));
        var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
        for(int x=2;x<=16;x++)seeds.add(new RailRequest.Seed(x,8,0,beam.setValue(AbstractRotatableBlock.FACING,x<=9?Direction.EAST:Direction.WEST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==2||x==16?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        for(int x:new int[]{6,12})seeds.add(new RailRequest.Seed(x,9,0,paw("insulator_green")));
        var base=new RailTemplate("Bridge deck portal",seeds,19,16,List.of());int cases=0;
        for(int heading:new int[]{0,7,16,22,32,43,64,86,107,128,171,213,255})for(int turn:new int[]{-1,1}) {
            var spec=RailAlignmentGameTests.spec(heading,List.of(RailAlignmentGameTests.arc(200,turn*20,24)),List.of());
            var req=new RailRequest(List.of(new V(2000.5,140.5,2000.5),new V(2000.5,140.5,2100.5)),base,null,16,0,false,false,0,0,true,true,false).aligned(spec);
            var plan=new RailPlan(req);plan.validatePlacement();
            int feet=0;
            for(var e:plan.blocks.entrySet())if(e.getValue().getBlock()==mast.getBlock()&&plan.blocks.get(e.getKey().below())!=null&&plan.blocks.get(e.getKey().below()).is(Blocks.STONE_BRICKS)) {
                feet++;var pos=e.getKey();double best=Double.POSITIVE_INFINITY,side=0;
                for(double s=0;s<=plan.path.length();s+=.25) {
                    var p=plan.path.at(s);var t=plan.path.frame(s,0,0,false,0).tangent();double dx=pos.getX()+.5-p.x(),dz=pos.getZ()+.5-p.z(),distance=Math.abs(dx*t.x()+dz*t.z());
                    if(distance<best){best=distance;side=dx*t.z()-dz*t.x();}
                }
                h.assertTrue(Math.abs(Math.abs(side)-8)<1.8,"mast left its template lateral envelope: "+side+" heading="+heading);
            }
            h.assertTrue(feet==2*((int)Math.floor(plan.path.length()/16)+1),"bridge mast feet detached from deck at heading="+heading+" feet="+feet);
            for(var e:plan.blocks.entrySet())if(RailPW.bracket(e.getValue()))h.assertTrue(RailPW.survives(plan,e.getKey(),e.getValue()),"bridge beam has unsupported end");
            h.assertTrue(plan.pwNodes.size()==feet&&!plan.pwWires.isEmpty(),"bridge electrical equipment lost during paired mast alignment");cases++;
        }
        // Put portals inside the deck ends so the setback can be measured on every side.
        var inset=new ArrayList<RailRequest.Seed>();
        for(var s:seeds)inset.add(s.y()==0?s:new RailRequest.Seed(s.x(),s.y(),4,s.state(),s.offsetX(),s.offsetY()));
        var bridge=new RailTemplate("Offset portal",inset,19,16,List.of());
        var raw=new RailRequest(List.of(new V(.5,120.5,.5),new V(.5,120.5,40.5)),bridge,null,16,0,false,false,0,0,true,true,false);
        var fine=new RailPlacement.Bridge(true,.125,1,-1,4,false);
        var adjusted=new RailPlan(raw.placement(new RailPlacement(RailExistingRoute.EMPTY,fine)));adjusted.validatePlacement();
        var original=new RailPlan(raw);
        var feet=original.blocks.entrySet().stream().filter(e->e.getValue().is(mast.getBlock())&&original.blocks.getOrDefault(e.getKey().below(),Blocks.AIR.defaultBlockState()).is(Blocks.STONE_BRICKS)).toList();
        h.assertTrue(adjusted.tunedFrames==3&&feet.size()==6,"bridge settings skipped a portal");
        for(var foot:feet)h.assertTrue(adjusted.blocks.getOrDefault(foot.getKey().offset(-1,0,1),Blocks.AIR.defaultBlockState()).is(mast.getBlock()),"requested bridge translation lost");
        h.assertTrue(adjusted.pwWires.size()==original.pwWires.size(),"adjusted beam lost electrical connections");
        var single=new ArrayList<RailRequest.Seed>();
        for(var s:inset)if(s.y()==0||s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock||s.x()==1||s.y()==8&&s.x()>=2&&s.x()<=6||s.x()==6&&s.y()==9)single.add(s);
        var cantilever=new RailTemplate("Single bridge arm",single,19,16,List.of());
        var side=new RailRequest(raw.controls(),cantilever,null,16,0,false,false,0,0,true,true,false);
        var rotated=new RailPlan(side.placement(new RailPlacement(RailExistingRoute.EMPTY,new RailPlacement.Bridge(true,.125,0,26.565,true))));
        rotated.validatePlacement();
        h.assertTrue(rotated.blocks.values().stream().filter(RailPW::bracket).anyMatch(s->Math.abs(AbstractRotatableBlock.signedRotationIndex(s))==1),"target angle did not rotate native beam");
        var impossible=new RailPlan(raw.placement(new RailPlacement(RailExistingRoute.EMPTY,new RailPlacement.Bridge(true,4,0,45,true))));
        h.assertTrue(impossible.hasConflicts(),"out-of-envelope portal accepted");
        System.out.println("ACL R200 bridge portal deck/clearance matrix: "+cases);h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void earthworkKeepsSlopeAndShortensMastWithoutMovingBeam(GameTestHelper h) {
        var req=RailCivilGameTests.request(h,5600,24);var plan=new RailPlan(req);var origin=h.absolutePos(new BlockPos(19600,190,5000));
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int y=0;y<=8;y++)seeds.add(new RailRequest.Seed(0,y,0,paw("h_beam_mast_galvanized")));
        for(int x=1;x<=6;x++)seeds.add(new RailRequest.Seed(x,8,0,paw("power_line_bracket_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST)
            .setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==1?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        var arm=paw("cantilever_green").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        seeds.add(new RailRequest.Seed(1,7,0,arm));
        var template=new RailTemplate("Mast on slope",seeds,7,1,List.of());
        for(int y=0;y<=4;y++){var pos=origin.above(y);plan.blocks.put(pos,Blocks.STONE_BRICKS.defaultBlockState());plan.earthworkBlocks.add(pos);}
        var moved=RailPW.brackets(plan,template,0,s->origin.offset(s.pos()));
        for(var s:seeds)if(!RailPW.bracket(s.state())&&!RailStructures.isPWNode(s.state())){
            var target=moved.containsKey(s.pos())?moved.get(s.pos()):origin.offset(s.pos());if(target!=null)plan.putRigidBlock(target,s.state());
        }
        var armPos=origin.offset(1,7,0);RailPW.add(plan,armPos,arm,RailPWConfig.sanitize(new CompoundTag()));RailPW.finish(plan);
        h.assertTrue(plan.pwNodes.containsKey(armPos),"cantilever moved from its original height");
        h.assertTrue(!plan.hasConflicts(),"slope still collided with truncated mast: "+plan.conflictMessage());
        for(int y=0;y<=4;y++)h.assertTrue(plan.blocks.get(origin.above(y)).is(Blocks.STONE_BRICKS),"slope was replaced by a buried mast");
        for(int y=5;y<=8;y++)h.assertTrue(plan.blocks.get(origin.above(y)).getBlock()==paw("h_beam_mast_galvanized").getBlock(),"upper mast shifted or lost a section");
        h.assertTrue(plan.blocks.entrySet().stream().filter(e->RailPW.bracket(e.getValue())).allMatch(e->e.getKey().getY()==origin.getY()+8&&RailPW.survives(plan,e.getKey(),e.getValue())),"beam height/support changed when trimming mast");
        var player=prepare(h,plan,"ACL_MastSlope23");var level=h.getLevel();var before=RailServer.preflight(player,plan);
        for(var e:plan.blocks.entrySet())RailServer.placeBlock(level,plan,e.getKey(),e.getValue());RailServer.finishApply(level,plan);
        h.runAfterDelay(25,()->{for(var e:plan.blocks.entrySet())if(RailPWConfig.isPW(e.getValue()))h.assertTrue(level.getBlockState(e.getKey()).equals(e.getValue())&&e.getValue().canSurvive(level,e.getKey()),"trimmed mast/beam fell after native updates");RailServer.remove(level,plan,before);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void earthworkAtElectricalHeightPreservesConnectedFrame(GameTestHelper h) {
        var raw=RailCivilGameTests.request(h,5800,16);
        var plan=new RailPlan(new RailRequest(raw.controls(),raw.base(),null,16,0,false,false,0,0,false));
        var origin=h.absolutePos(new BlockPos(19800,190,5000));
        var seeds=new ArrayList<RailRequest.Seed>();for(int y=0;y<=8;y++)seeds.add(new RailRequest.Seed(0,y,0,paw("h_beam_mast_galvanized")));
        seeds.add(new RailRequest.Seed(1,8,0,paw("power_line_bracket_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST)));
        plan.blocks.put(origin.above(8),Blocks.STONE_BRICKS.defaultBlockState());plan.earthworkBlocks.add(origin.above(8));
        RailPW.brackets(plan,new RailTemplate("Too high slope",seeds,2,1,List.of()),0,s->origin.offset(s.pos()));
        RailPWHosts.resolve(plan,null);RailPW.finish(plan);plan.validatePlacement();
        h.assertTrue(plan.blocks.get(origin.above(8)).is(Blocks.STONE_BRICKS),"lost civil block at beam height");
        h.assertTrue(plan.posedCells.get(origin.above(8)).stream().anyMatch(pos->RailPW.isMast(plan.blocks.get(pos))),"lost mast at beam height");
        h.succeed();
    }
    private static RailTemplate terrainVariant(RailTemplate t,String name,net.minecraft.world.level.block.Block support,int insulator) {
        var seeds=t.seeds().stream().map(s->new RailRequest.Seed(s.x(),s.y(),s.z(),s.state().is(Blocks.IRON_BLOCK)?support.defaultBlockState():s.state(),s.offsetX(),s.offsetY())).toList();
        var data=new HashMap<BlockPos,CompoundTag>();t.pawData().forEach((p,v)->{var copy=v.copy();copy.putInt("InsulatorType",insulator);data.put(p,copy);});
        return new RailTemplate(name,seeds,t.width(),t.depth(),t.struts(),data,t.height());
    }
    @GameTest(template="empty",batch="terrainPWQueued",timeoutTicks=1200)
    public static void ownTerrainPWFramesSeamsAndConfigSurviveQueuedUndoRedo(GameTestHelper h) {
        var base=request(h,false,true,1).base();
        var bridge=RailTerrainCatenaryGameTests.shift(terrainVariant(base,"Bridge PW",Blocks.GOLD_BLOCK,1),3,7,4);
        var tunnel=RailTerrainCatenaryGameTests.shift(terrainVariant(base,"Tunnel PW",Blocks.DIAMOND_BLOCK,0),2,4,5);
        var req=RailTerrainCatenaryGameTests.request(h,base,1000);var selection=RailTerrainCatenaryGameTests.selection(bridge,tunnel);
        selection.config().validate(req);var plan=new RailPlan(req,selection);plan.validatePlacement();
        h.assertTrue(plan.pwNodes.size()==49&&plan.pwWires.size()==42,"terrain PW local/seam wires missing");
        h.assertTrue(plan.notices.isEmpty(),"matching PW endpoints were not paired");
        var start=plan.path.at(0);
        for(var e:plan.pwNodes.entrySet())if(e.getValue().catenary()) {
            double station=e.getKey().getZ()+.5-start.z();boolean inBridge=station>=32&&station<64;
            h.assertTrue(e.getValue().config().getInt("InsulatorType")== (inBridge?1:0),"PW source template settings lost");
            var support=e.getKey().offset(RailPW.supportOffset(plan.blocks.get(e.getKey())));
            h.assertTrue(plan.blocks.get(support).is(inBridge?Blocks.GOLD_BLOCK:station>=64?Blocks.DIAMOND_BLOCK:Blocks.IRON_BLOCK),"frame support inherited from wrong segment");
        }
        var player=prepare(h,plan,"ACL_TerrainPW17");
        RailConstructionQueue.submitSurveyed(player,1701,req,plan,built->{
            h.assertTrue(built.success(),"PW terrain queue failed: "+built.message());
            h.runAfterDelay(30,()->{
                RailServer.checkConnections(h.getLevel(),plan);RailPW.check(h.getLevel(),plan);
                RailConstructionQueue.submit(player,new RailPackets.Command(1702,1,h.getLevel().dimension().location(),null),undo->{
                    h.assertTrue(undo.success(),"PW terrain undo failed: "+undo.message());
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(1703,2,h.getLevel().dimension().location(),null),redo->{
                        h.assertTrue(redo.success(),"PW terrain redo failed: "+redo.message());
                        h.runAfterDelay(30,()->{RailPW.check(h.getLevel(),plan);h.runAfterDelay(100,h::succeed);});
                    }));
                });
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void mixedCEEPWTerrainFramesRemainSeparateAndReportSeams(GameTestHelper h) {
        var pw=request(h,false,false,1).base();var rail=pw.seeds().stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).findFirst().orElseThrow();
        var cee=new RailTemplate("CEE",List.of(rail,new RailRequest.Seed(rail.x(),7,0,RailTerrainCatenaryGameTests.cee("catenary_holder"))),pw.width(),pw.depth(),List.of());
        var req=RailTerrainCatenaryGameTests.request(h,cee,1400);var selected=RailTerrainCatenaryGameTests.selection(pw,cee);
        var plan=new RailPlan(req,selected);plan.validatePlacement();
        h.assertTrue(plan.holders.size()==5&&plan.wires.size()==3&&plan.pwNodes.size()==2&&plan.pwWires.size()==1,"mixed systems inherited or crossed their section");
        h.assertTrue(plan.notices.size()==2,"CEE/PW boundary was silently left unconnected");
        h.succeed();
    }
    static BlockState paw(String id) {var s=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("pantographsandwires:"+id)).defaultBlockState();if(s.isAir())throw new IllegalArgumentException("Missing "+id);return s;}
    @GameTest(template="empty",timeoutTicks=350,batch="endpointTurnoutPW51")
    public static void surveyedTurnoutUsesNativePantographWires(GameTestHelper h){
        RailEndpointSurveyGameTests.turnout(h,209,module(false,1),true);
    }
    static RailTemplate module(boolean allInsulators,int subCount) {
        var state=paw("cantilever_brown").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        var data=RailPWConfig.sanitize(new CompoundTag());data.putFloat("Width",3.5f);data.putFloat("Height",2);data.putFloat("CatenaryHeight",1.5f);data.putFloat("YOffset",.25f);
        var subs=new ListTag();for(int i=0;i<subCount;i++){var t=new CompoundTag();t.putInt("RegistrationArmType",i);t.putInt("InsulatorPlacement",i%2);t.putBoolean("ShowBracing",true);subs.add(t);}data.put("SubCantileverSettings",subs);
        var seeds=new ArrayList<RailRequest.Seed>();
        seeds.add(new RailRequest.Seed(3,8,0,state));
        for(int y=0;y<=8;y++)seeds.add(new RailRequest.Seed(2,y,0,Blocks.IRON_BLOCK.defaultBlockState()));
        if(allInsulators) {
            String[] names={"insulator_brown","insulator_green","u_insulator_brown","u_insulator_green","v_insulator_brown","v_insulator_green"};
            for(int i=0;i<names.length;i++){
                var ins=paw(names[i]);int x=10+2*i;seeds.add(new RailRequest.Seed(x,8,0,ins));
                var support=new BlockPos(x,8,0).offset(RailPW.supportOffset(ins));seeds.add(new RailRequest.Seed(support.getX(),support.getY(),support.getZ(),Blocks.IRON_BLOCK.defaultBlockState()));
            }
        }
        return new RailTemplate("PW module",seeds,24,1,List.of(),Map.of(new BlockPos(3,8,0),data));
    }
    @GameTest(template="empty",timeoutTicks=220,batch="joinedOverhead48")
    public static void joinedRoutesWireOnceAndMoveOneMast(GameTestHelper h){
        var main=RailAlignmentGameTests.request(h,208,RailAlignmentGameTests.spec(0,List.of(RailAlignmentGameTests.straight(64)),List.of()),1);
        var track=new RailPlan(main);
        var player=RailTemplateGameTests.prepare(h,track,"ACL_Mast48");
        var chunks=RailAlignmentGameTests.pin(h,track,new HashSet<>());
        RailAlignmentGameTests.act(player,0,main);
        h.runAfterDelay(26,()->{
            var level=h.getLevel();
            var first=track.curves.getFirst();var last=track.curves.getLast();
            var left=RailExistingRoute.between(level,first.bePositions.getFirst(),first.bePositions.getSecond());
            var right=RailExistingRoute.between(level,last.bePositions.getSecond(),first.bePositions.getSecond());
            var routes=new ArrayList<>(List.of(left,right));
            RailExistingRoute.joinContinuations(routes,pos->true);
            h.assertTrue(routes.size()==2,"joined across an unselected turnout");
            RailExistingRoute.joinContinuations(routes,pos->RailExistingRoute.node(level,pos).getConnections().size()!=2);
            h.assertTrue(routes.size()==1,"reverse-drawn continuation left two wire runs");
            var route=routes.getFirst();route.verify(level);
            var group=new RailSpanGroup(List.of(),false,0);
            var req=new RailRequest(main.controls(),main.base(),module(false,1),16,0,false,false,0,0,true)
                .placement(new RailPlacement(route,RailPlacement.Bridge.OFF,RailPlacement.Side.TEMPLATE,group));
            var before=new RailPlan(req);before.validatePlacement();
            h.assertTrue(before.pwNodes.size()==5&&before.pwWires.size()==4,"expected one mast per station across the joint");
            var mast=before.masts.stream().filter(m->m.section()==2).findFirst().orElseThrow();
            var edit=new RailSpanGroup.Frame(false,0,0,3,true);
            group=new RailSpanGroup(List.of(),false,0,Map.of(RailSpanGroup.mastKey(2,mast.lane()),edit),0);
            h.assertTrue(group.equals(RailSpanGroup.load(group.save())),"mast adjustment lost in saved project");
            var moved=req.placement(new RailPlacement(route,RailPlacement.Bridge.OFF,RailPlacement.Side.TEMPLATE,group));
            var plan=new RailPlan(moved);plan.validatePlacement();
            var target=plan.masts.stream().filter(m->m.section()==2).findFirst().orElseThrow();
            h.assertTrue(Math.abs(target.station()-mast.station()-3)<1e-5&&Math.abs(target.foot().x()-mast.foot().x())>1,"mast did not move along and change sides");
            h.assertTrue(plan.masts.stream().filter(m->m.section()!=2).allMatch(before.masts::contains),"neighbouring mast moved");
            h.assertTrue(plan.pwNodes.size()==5&&plan.pwWires.size()==4,"wire run broken at flipped mast");
            RailAlignmentGameTests.pin(h,plan,chunks);RailAlignmentGameTests.act(player,0,moved);
            h.runAfterDelay(26,()->{
                RailPW.check(level,RailServer.historyAction(player,1,level.dimension().location()).plan());
                route.verify(level);RailAlignmentGameTests.act(player,1,null);route.verify(level);
                RailAlignmentGameTests.unpin(h,chunks);h.succeed();
            });
        });
    }
    static RailRequest request(GameTestHelper h,boolean separate,boolean all,int subs) {
        var pole=module(all,subs);var seeds=new ArrayList<RailRequest.Seed>();
        var seed=pole.seeds().getFirst();var point=RailPW.ports(seed.state(),RailPW.config(pole,seed)).getFirst().contact();
        double x=seed.x()+point.x-.5;int trackX=(int)Math.floor(x);
        seeds.add(new RailRequest.Seed(trackX,0,0,AllBlocks.TRACK.getDefaultState(),x-trackX,0));
        if(!separate)seeds.addAll(pole.seeds());
        var base=new RailTemplate("PW base",seeds,24,16,List.of(),separate?Map.of():pole.pawData());
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,12,32)).getCenter());
        return new RailRequest(List.of(start,start.add(new V(0,0,32))),base,separate?pole:null,16,0,false,false,0,0,true);
    }
    static ServerPlayer prepare(GameTestHelper h,RailPlan plan,String name) {
        var l=h.getLevel();var profile=new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),name);
        var p=FakePlayerFactory.get(l,profile);p.setPos(RailPlan.vec(plan.path.at(0)));p.setGameMode(GameType.SPECTATOR);
        l.getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));RailServer.forget(profile.getId());
        var footprint=new HashSet<>(plan.blocks.keySet());footprint.addAll(plan.fakeTracks);
        for(var pos:footprint){l.getChunk(pos.getX()>>4,pos.getZ()>>4);l.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);}
        return p;
    }
    static void act(ServerPlayer p,int action,RailRequest r){RailServer.handle(p,action,p.serverLevel().dimension().location(),r);}
    static void denied(GameTestHelper h,Runnable f,String why){boolean rejected=false;try{f.run();}catch(IllegalArgumentException e){rejected=true;}h.assertTrue(rejected,why);}

    @GameTest(template="empty",timeoutTicks=180)
    public static void combinedAllInsulatorsAndSubCantileversNativeUndoRedo(GameTestHelper h) {
        var req=request(h,false,true,3);var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.pwNodes.size()==21&&plan.pwWires.size()==18,"PW port/run counts changed");
        h.assertTrue(req.base().equals(RailTemplate.load(req.base().save())),"saved PW template lost design");
        var buf=new FriendlyByteBuf(Unpooled.buffer());try{req.write(buf);h.assertTrue(req.equals(RailRequest.read(buf)),"PW packet lost design");}finally{buf.release();}
        var p=prepare(h,plan,"ACL_PW_All");var l=h.getLevel();
        for(var pos:plan.pwNodes.keySet())l.setBlock(pos,Blocks.STONE.defaultBlockState(),2|16);
        act(p,0,req);
        var installed=RailServer.historyAction(p,1,l.dimension().location()).plan();
        h.runAfterDelay(25,()->{
            var graph=RailPW.graph(l);int count=0;
            for(var pos:plan.pwNodes.keySet())h.assertTrue(l.getBlockState(pos).is(Blocks.STONE),"PW erased an existing block");
            for(var edge:graph.getEdges())if(graph.getNode(edge.getNodeAId()).getData() instanceof BlockConnectorNodeData d&&installed.pwNodes.containsKey(d.getPos())) {
                count++;h.assertTrue(edge.getType()==(installed.pwNodes.get(d.getPos()).catenary()?ModWireRegistry.CATENARY_WIRE:ModWireRegistry.ENERGY_WIRE),"PW wrong native wire type");h.assertTrue(!graph.getCollisionById(edge.getId()).orElseThrow().blocksIn().isEmpty(),"PW edge has no native collision");
            }
            h.assertTrue(count==18,"PW native edges lost after ticks");
            var saved=graph.save(new CompoundTag(),l.registryAccess());
            var restored=new WireGraph(graph.getId(),l).load(l,saved);
            h.assertTrue(restored.getEdges().size()==graph.getEdges().size(),"PW saved network failed to reload");
            act(p,1,null);
            for(var pos:plan.pwNodes.keySet())h.assertTrue(l.getBlockState(pos).is(Blocks.STONE),"PW undo did not restore tunnel block");
            h.runAfterDelay(25,()->{act(p,2,null);h.runAfterDelay(25,()->{act(p,1,null);h.succeed();});});
        });
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void separatePWModuleAlignsContactPointAndProtectsExternalWire(GameTestHelper h) {
        var req=request(h,true,false,1);var plan=new RailPlan(req);plan.validatePlacement();
        var p=prepare(h,plan,"ACL_PW_Separate");act(p,0,req);
        h.runAfterDelay(25,()->{
            var own=plan.pwNodes.keySet().iterator().next();var l=h.getLevel();var outside=own.south(6);
            l.setBlock(outside,l.getBlockState(own),2|16);
            ((CantileverBlockEntity)l.getBlockEntity(outside)).loadWithComponents(((CantileverBlockEntity)l.getBlockEntity(own)).saveWithoutMetadata(l.registryAccess()),l.registryAccess());
            ((de.mrjulsen.wires.block.WireConnectorBlockEntity)l.getBlockEntity(outside)).setNodeId(null);
            var graph=RailPW.graph(l);var edge=graph.createEdge(ModWireRegistry.CATENARY_WIRE,new CustomData(new CompoundTag()),new BlockConnectorNodeData(own),new BlockConnectorNodeData(outside),new MutableInt(),true);
            h.assertTrue(edge.success(),"external PW test wire creation failed");
            denied(h,()->act(p,1,null),"undo removed external PW wiring");h.assertTrue(graph.hasEdge(edge.edge().orElseThrow().getId()),"external PW edge was removed");h.succeed();
        });
    }
    @GameTest(template="empty",timeoutTicks=60)
    public static void unsupportedPWSupportRefusesBeforeTrackWrites(GameTestHelper h) {
        var req=request(h,false,false,1);var seed=req.base().seeds().stream().filter(s->RailPWConfig.isCantilever(s.state())).findFirst().orElseThrow();
        var seeds=req.base().seeds().stream().filter(s->s.state().getBlock()!=Blocks.IRON_BLOCK).toList();
        var base=new RailTemplate("Floating",seeds,24,16,List.of(),req.base().pawData());
        var bad=new RailRequest(req.controls(),base,null,16,0,false,false,0,0,true);var plan=new RailPlan(bad);
        h.assertTrue(plan.hasConflicts(),"floating PW cantilever had no preview error");
        var player=prepare(h,plan,"ACL_PW_Floating");denied(h,()->act(player,0,bad),"floating cantilever accepted");
        for(var p:plan.nodes.keySet())h.assertTrue(h.getLevel().getBlockState(p).isAir(),"support rejection wrote tracks");h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=100)
    public static void rotatedFourTrackPWModulesStaySupportedAndAligned(GameTestHelper h) {
        var pole=module(false,1);
        var mast=paw("concrete_post").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        var seeds=pole.seeds().stream().map(s->s.state().is(Blocks.IRON_BLOCK)?new RailRequest.Seed(s.x(),s.y(),s.z(),mast):s).toList();
        pole=new RailTemplate(pole.name(),seeds,pole.width(),pole.depth(),List.of(),pole.pawData());
        var base=new RailTemplate("Four tracks",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(8,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(16,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(24,0,0,AllBlocks.TRACK.getDefaultState())),25,1,List.of());
        int iteration=0;var players=new ArrayList<ServerPlayer>();
        for(double yaw:new double[]{0,22.5,26.565051177,45,67.5,90,-45}) {
            double angle=Math.toRadians(yaw);var start=RailPlan.point(h.absolutePos(new BlockPos(32,70+iteration*12,32)).getCenter());
            var req=new RailRequest(List.of(start,start.add(new V(32*Math.sin(angle),0,32*Math.cos(angle)))),base,pole,16,0,false,false,0,0,true);
            var plan=new RailPlan(req);plan.validatePlacement();
            h.assertTrue(plan.pwNodes.size()==12&&plan.pwWires.size()==8,"four track PW module count wrong");
            var p=prepare(h,plan,"ACL_PW_Rot"+iteration);act(p,0,req);players.add(p);
            for(var pos:plan.pwNodes.keySet()) {
                h.assertTrue(h.getLevel().getBlockState(pos).canSurvive(h.getLevel(),pos),"rotated native PW support failed");
                var contact=plan.pwPosition(pos,0,false);double lateral=(contact.x-start.x())*Math.cos(angle)-(contact.z-start.z())*Math.sin(angle);
                double error=java.util.stream.DoubleStream.of(-12,-4,4,12).map(v->Math.abs(v-lateral)).min().orElseThrow();
                h.assertTrue(error<=.75,"rotated PW contact missed its track at "+yaw+" degrees: "+error);
            }
            iteration++;
        }
        h.runAfterDelay(25,()->{for(var player:players)act(player,1,null);h.succeed();});
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void curvedDoubleTrackPWUsesActualContactPoints(GameTestHelper h) {
        var template=module(false,1);var mast=paw("concrete_post").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        var seeds=template.seeds().stream().map(s->s.state().is(Blocks.IRON_BLOCK)?new RailRequest.Seed(s.x(),s.y(),s.z(),mast):s).toList();
        var pole=new RailTemplate("Curve poles",seeds,template.width(),1,List.of(),template.pawData());
        var base=new RailTemplate("Double",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(8,0,0,AllBlocks.TRACK.getDefaultState())),9,1,List.of());
        var p=RailPlan.point(h.absolutePos(new BlockPos(32,60,32)).getCenter());
        var req=new RailRequest(List.of(p,p.add(new V(0,0,60)),p.add(new V(20,0,110)),p.add(new V(50,0,160))),base,pole,32,0,false,false,0,0,true);
        var plan=new RailPlan(req);plan.validatePlacement();var player=prepare(h,plan,"ACL_PW_Curve");var pinned=new HashSet<net.minecraft.world.level.ChunkPos>();pin(h,plan,pinned);act(player,0,req);
        h.runAfterDelay(25,()->{act(player,1,null);for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,false);h.succeed();});
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void bracketsGrowFromMastWithNativeSegmentsOnCurve(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        seeds.add(new RailRequest.Seed(5,0,0,AllBlocks.TRACK.getDefaultState()));
        var mast=paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        for(int y=0;y<9;y++)seeds.add(new RailRequest.Seed(0,y,0,mast));
        var beam=paw("power_line_bracket_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST);
        for(int x=1;x<11;x++)seeds.add(new RailRequest.Seed(x,8,0,beam.setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==1?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        seeds.add(new RailRequest.Seed(5,7,0,paw("u_insulator_brown").setValue(AbstractRotatableBlock.FACING,Direction.EAST)));
        var base=new RailTemplate("Beam curve",seeds,11,16,List.of());
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,220,32)).getCenter());
        var req=new RailRequest(List.of(start,start.add(new V(30,0,50)),start.add(new V(90,0,100))),base,null,16,0,false,false,0,0,false);
        var plan=new RailPlan(req);plan.validatePlacement();var p=prepare(h,plan,"ACL_Beam6");act(p,0,req);
        h.assertTrue(plan.blocks.values().stream().anyMatch(s->RailPWConfig.isBracket(s)&&s.getValue(de.mrjulsen.paw.block.abstractions.AbstractRotatedConnectableBlock.MULTIPART_SEGMENT)==2),"fixture did not exercise alternating native beam segments");
        for(var e:plan.blocks.entrySet())if(RailPWConfig.isBracket(e.getValue()))h.assertTrue(e.getValue().canSurvive(h.getLevel(),e.getKey()),"beam lost its native predecessor");
        h.runAfterDelay(25,()->{for(var e:plan.blocks.entrySet())if(RailPWConfig.isBracket(e.getValue()))h.assertTrue(h.getLevel().getBlockState(e.getKey()).equals(e.getValue()),"beam fell after native ticks");act(p,1,null);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void opposingPortalHalvesUseOneContinuousNativeBeam(GameTestHelper h) {
        var built=new ArrayList<RailPlan>();var players=new ArrayList<ServerPlayer>();var pinned=new HashSet<net.minecraft.world.level.ChunkPos>();
        for(int scenario=0;scenario<3;scenario++) {
        var seeds=new ArrayList<RailRequest.Seed>();
        seeds.add(new RailRequest.Seed(4,0,0,AllBlocks.TRACK.getDefaultState()));
        seeds.add(new RailRequest.Seed(10,0,0,AllBlocks.TRACK.getDefaultState()));
        for(int x:new int[]{0,14})for(int y=0;y<=8;y++)seeds.add(new RailRequest.Seed(x,y,0,paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,x==0?Direction.EAST:Direction.WEST)));
        var beam=paw("power_line_bracket_galvanized");
        int begin=scenario==2?0:1,end=scenario==2?14:13,beamY=scenario==2?9:8;
        for(int x=begin;x<=end;x++) {
            if(scenario>0&&(x==6||x==7||x==8))continue;
            var connection=x==begin||x==end?(scenario==2?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.ON_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST):de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE;
            seeds.add(new RailRequest.Seed(x,beamY,0,beam.setValue(AbstractRotatableBlock.FACING,x<=7?Direction.EAST:Direction.WEST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,connection)));
        }
        for(int x:new int[]{4,10}) {
            seeds.add(new RailRequest.Seed(x,beamY-1,0,paw("u_insulator_brown").setValue(AbstractRotatableBlock.FACING,x==4?Direction.EAST:Direction.WEST)));
            seeds.add(new RailRequest.Seed(x,5,0,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState()));
        }
        var base=new RailTemplate("Two opposed halves",seeds,15,12,List.of());
        var start=RailPlan.point(h.absolutePos(new BlockPos(32+scenario*200,245,300)).getCenter());
        var pole=scenario==1?new RailTemplate("Independent portal",seeds.stream().filter(s->!(s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock)).toList(),15,1,List.of()):null;
        if(pole!=null)base=new RailTemplate("Track base",seeds.stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).toList(),15,12,List.of());
        var req=new RailRequest(List.of(start,start.add(new V(30,2,50)),start.add(new V(90,3,100))),base,pole,12,0,false,false,0,0,true,true,false);
        var plan=new RailPlan(req);plan.validatePlacement();
        var p=prepare(h,plan,"ACL_Portal8_"+scenario);
        for(var pos:plan.blocks.keySet())pinned.add(new net.minecraft.world.level.ChunkPos(pos));for(var pos:plan.fakeTracks)pinned.add(new net.minecraft.world.level.ChunkPos(pos));
        for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,true);
        act(p,0,req);built.add(plan);players.add(p);
        var beams=new HashMap<BlockPos,BlockState>();for(var e:plan.blocks.entrySet())if(RailPWConfig.isBracket(e.getValue()))beams.put(e.getKey(),e.getValue());
        int roots=0;
        for(var e:beams.entrySet()) {
            var parent=e.getKey().offset(RailPW.bracketSupport(e.getValue()));
            h.assertTrue(e.getValue().canSurvive(h.getLevel(),e.getKey()),"portal segment has no support");
            if(beams.containsKey(parent)) {
                var a=(AbstractRotatableBlock)e.getValue().getBlock();
                h.assertTrue(Math.abs(Math.IEEEremainder(a.getYRotation(e.getValue())-a.getYRotation(beams.get(parent)),180))<.001,"opposed halves still meet with different native axes");
            } else roots++;
        }
        int expected=pole==null?(int)Math.floor(plan.path.length()/base.depth())+1:plan.poleCount;
        h.assertTrue(roots==expected*2,"each portal must have two supported beam endpoints, found "+roots+" for "+expected+" portals");
        System.out.println("ACL paired portal scenario "+scenario+": "+roots+" continuous beams");
        }
        h.runAfterDelay(30,()->{for(int i=0;i<built.size();i++){for(var e:built.get(i).blocks.entrySet())if(RailPWConfig.isBracket(e.getValue()))h.assertTrue(h.getLevel().getBlockState(e.getKey()).equals(e.getValue()),"portal changed after native updates");act(players.get(i),1,null);}for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,false);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void singleArmsAlternateAndMaterialWidthFitsTrack(GameTestHelper h) {
        var req=request(h,true,false,1);var plan=new RailPlan(req);plan.validatePlacement();
        int previous=-1;for(var node:plan.pwNodes.values()) {
            int arm=node.config().getList("SubCantileverSettings",10).getCompound(0).getInt("RegistrationArmType");
            h.assertTrue(arm==1||arm==2,"center arm was not converted to zigzag");if(previous!=-1)h.assertTrue(previous!=arm,"successive arms did not alternate");previous=arm;
        }
        var p=prepare(h,plan,"ACL_Alternate6");act(p,0,req);
        var lateral=new ArrayList<Double>();for(var pos:plan.pwNodes.keySet())lateral.add(plan.pwPosition(pos,0,false).x);
        h.assertTrue(Math.abs(lateral.get(0)-lateral.get(1))>.3&&Math.abs(lateral.get(0)-lateral.get(2))<.1,"native contact line did not zigzag");
        h.runAfterDelay(25,()->{act(p,1,null);h.succeed();});
    }

    @GameTest(template="empty",timeoutTicks=180)
    public static void offsetBracketsRespectPartialTemplatePeriod(GameTestHelper h) {
        var failures=new ArrayList<String>();int cases=0;
        for(int sourceZ:new int[]{0,18,35})for(double degrees:new double[]{0,26.565,45,90,121,180,225,270,333.435}) {
            var seeds=new ArrayList<RailRequest.Seed>();
            seeds.add(new RailRequest.Seed(4,0,0,AllBlocks.TRACK.getDefaultState()));
            seeds.add(new RailRequest.Seed(10,0,0,AllBlocks.TRACK.getDefaultState()));
            for(int x:new int[]{0,14})for(int y=0;y<=8;y++)seeds.add(new RailRequest.Seed(x,y,sourceZ,paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,x==0?Direction.EAST:Direction.WEST)));
            for(int x=1;x<14;x++)seeds.add(new RailRequest.Seed(x,8,sourceZ,paw("power_line_bracket_galvanized")
                .setValue(AbstractRotatableBlock.FACING,x<=7?Direction.EAST:Direction.WEST)
                .setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==1||x==13?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
            for(int x:new int[]{4,10})seeds.add(new RailRequest.Seed(x,7,sourceZ,paw("u_insulator_brown")));
            var base=new RailTemplate("Offset 36m portal",seeds,15,36,List.of());
            var start=RailPlan.point(h.absolutePos(new BlockPos(32,150,32)).getCenter());double yaw=Math.toRadians(degrees);
            var req=new RailRequest(List.of(start,start.add(new V(243.8*Math.sin(yaw),0,243.8*Math.cos(yaw)))),base,null,36,0,true,false,0,0,true,true,false);
            try {var plan=new RailPlan(req);plan.validatePlacement();RailPW.preflight(h.getLevel(),plan);}
            catch(IllegalArgumentException failure) {failures.add("Z="+sourceZ+", yaw="+degrees+": "+failure.getMessage());}
            cases++;
        }
        h.assertTrue(failures.isEmpty(),"partial period beam failures: "+failures);
        System.out.println("ACL shifted portal support matrix: "+cases+" cases");h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=80)
    public static void bracketModuleRepairKeepsMastAndBeamTogether(GameTestHelper h) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,180,32)).getCenter());
        var base=new RailTemplate("Track",List.of(new RailRequest.Seed(4,0,0,AllBlocks.TRACK.getDefaultState())),5,36,List.of());
        var plan=new RailPlan(new RailRequest(List.of(start,start.add(new V(0,0,36))),base,null,36,0,false,false,0,0,false,true,false));
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int y=0;y<=8;y++)seeds.add(new RailRequest.Seed(0,y,0,paw("lattice_mast_galvanized")));
        for(int x=1;x<=8;x++)seeds.add(new RailRequest.Seed(x,8,0,paw("power_line_bracket_galvanized").setValue(AbstractRotatableBlock.FACING,Direction.EAST)
            .setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==1?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        var pole=new RailTemplate("Obstructed root",seeds,9,1,List.of());var origin=h.absolutePos(new BlockPos(32,195,32));
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-2;y<=10;y++)plan.blocks.put(origin.offset(x,y,z),Blocks.STONE.defaultBlockState());
        var mapped=RailPW.brackets(plan,pole,0,s->origin.offset(s.pos()));
        for(var seed:seeds)if(!RailPW.bracket(seed.state()))plan.putBlock(mapped.getOrDefault(seed.pos(),origin.offset(seed.pos())),seed.state());
        plan.validatePlacement();RailPW.preflight(h.getLevel(),plan);
        h.assertTrue(plan.repaired>0,"obstructed root was not repaired");
        var shift=mapped.get(BlockPos.ZERO).subtract(origin);h.assertTrue(Math.max(Math.abs(shift.getX()),Math.abs(shift.getZ()))>=3,"repair did not search beyond the adjacent two cells");
        var mastPositions=plan.blocks.entrySet().stream().filter(e->e.getValue().getBlock()==paw("lattice_mast_galvanized").getBlock()).map(Map.Entry::getKey).toList();
        h.assertTrue(mastPositions.size()==9&&mastPositions.stream().allMatch(p->p.getX()==mastPositions.getFirst().getX()&&p.getZ()==mastPositions.getFirst().getZ()),"mast was bent by individual block repair");
        var player=prepare(h,plan,"ACL_RigidPW9");var level=h.getLevel();var before=RailServer.preflight(player,plan);
        for(var e:plan.blocks.entrySet())RailServer.placeBlock(level,plan,e.getKey(),e.getValue());RailServer.finishApply(level,plan);
        h.runAfterDelay(25,()->{
            for(var e:plan.blocks.entrySet())if(RailPWConfig.isPW(e.getValue()))h.assertTrue(level.getBlockState(e.getKey()).equals(e.getValue())&&e.getValue().canSurvive(level,e.getKey()),"rigid PW module lost support after native ticks");
            RailServer.remove(level,plan,before);System.out.println("ACL rigid PW repair: root and 9 mast blocks remain supported after 25 ticks");h.succeed();
        });
    }

    @GameTest(template="empty",timeoutTicks=180)
    public static void overwritePWAndRailwayRestoresOriginalNativeGraphs(GameTestHelper h) {
        var req=request(h,false,false,1);var plan=new RailPlan(req);var player=prepare(h,plan,"ACL_PWOverwrite6");act(player,0,req);
        h.runAfterDelay(25,()->{
            var oldEdges=new HashSet<UUID>();for(var edge:RailPW.graph(h.getLevel()).getEdges())if(RailPW.graph(h.getLevel()).getNode(edge.getNodeAId()).getData() instanceof BlockConnectorNodeData d&&plan.pwNodes.containsKey(d.getPos()))oldEdges.add(edge.getId());
            var changed=new RailRequest(req.controls(),req.base(),req.pole(),req.span(),req.poleHeight(),false,false,0,2,true);
            act(player,0,changed);
            h.runAfterDelay(25,()->{act(player,1,null);
                for(var id:oldEdges)h.assertTrue(RailPW.graph(h.getLevel()).getEdge(id)!=null,"old PW edge identity was not restored");
                for(var curve:plan.curves)h.assertTrue(h.getLevel().getBlockEntity(curve.bePositions.getFirst()) instanceof com.simibubi.create.content.trains.track.TrackBlockEntity be&&be.getConnections().get(curve.bePositions.getSecond()).equalsSansMaterial(curve),"old native rail curve lost");
                h.runAfterDelay(25,()->{act(player,1,null);h.succeed();});
            });
        });
    }

    @GameTest(template="empty",timeoutTicks=180)
    public static void fullBlockSupportsAcceptRotatedPWEquipment(GameTestHelper h) {
        var failures=new ArrayList<String>();var plans=new ArrayList<RailPlan>();var players=new ArrayList<ServerPlayer>();var pinned=new HashSet<net.minecraft.world.level.ChunkPos>();
        for(boolean repair:new boolean[]{false,true})for(int degrees:new int[]{0,26,45,67,121}) {
            var req=request(h,false,true,1);var base=req.base();
            base=new RailTemplate("Solid supports",base.seeds().stream().map(s->s.state().is(Blocks.IRON_BLOCK)?new RailRequest.Seed(s.x(),s.y(),s.z(),Blocks.STONE.defaultBlockState()):s).toList(),base.width(),base.depth(),base.struts(),base.pawData());
            var start=RailPlan.point(h.absolutePos(new BlockPos(400+degrees*5+(repair?0:1200),180,400)).getCenter());double angle=Math.toRadians(degrees);
            var rotated=new RailRequest(List.of(start,start.add(new V(32*Math.sin(angle),0,32*Math.cos(angle)))),base,null,16,0,false,false,0,0,false,repair,false);
            try {
                var plan=new RailPlan(rotated);plan.validatePlacement();RailPW.preflight(h.getLevel(),plan);
                var player=prepare(h,plan,"ACL_Cube10_"+degrees+"_"+repair);pin(h,plan,pinned);act(player,0,rotated);plans.add(plan);players.add(player);
            }catch(IllegalArgumentException failure){failures.add(degrees+", repair="+repair+": "+failure.getMessage());}
        }
        h.assertTrue(failures.isEmpty(),"full cube support rejected: "+failures);
        h.runAfterDelay(25,()->{for(int i=0;i<plans.size();i++){for(var pos:plans.get(i).pwNodes.keySet())h.assertTrue(h.getLevel().getBlockState(pos).equals(plans.get(i).blocks.get(pos))&&h.getLevel().getBlockState(pos).canSurvive(h.getLevel(),pos),"full-block PW support fell after native ticks");act(players.get(i),1,null);}for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,false);h.succeed();});
    }

    @GameTest(template="empty",timeoutTicks=180)
    public static void multilevelPortalSharesColumnsAndTerminalTransforms(GameTestHelper h) {
        var plans=new ArrayList<RailPlan>();var players=new ArrayList<ServerPlayer>();var pinned=new HashSet<net.minecraft.world.level.ChunkPos>();
        for(int degrees:new int[]{31,59,121}) {
            var seeds=new ArrayList<RailRequest.Seed>();
            for(int x:new int[]{6,12})seeds.add(new RailRequest.Seed(x,0,0,AllBlocks.TRACK.getDefaultState()));
            for(int x:new int[]{2,16})for(int y=0;y<=12;y++)seeds.add(new RailRequest.Seed(x,y,0,paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,x==2?Direction.EAST:Direction.WEST)));
            var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
            for(int x=3;x<=15;x++)seeds.add(new RailRequest.Seed(x,10,0,beam.setValue(AbstractRotatableBlock.FACING,x<=9?Direction.EAST:Direction.WEST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==3||x==15?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
            for(int x:new int[]{0,1,17,18})seeds.add(new RailRequest.Seed(x,7,0,beam.setValue(AbstractRotatableBlock.FACING,x<2?Direction.WEST:Direction.EAST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==1||x==17?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
            for(int x:new int[]{5,7,9,11,13,15})seeds.add(new RailRequest.Seed(x,11,0,paw("insulator_green")));
            for(int x:new int[]{0,18})seeds.add(new RailRequest.Seed(x,8,0,paw("insulator_green")));
            for(int x:new int[]{3,15})seeds.add(new RailRequest.Seed(x,5,0,paw("cantilever_green").setValue(AbstractRotatableBlock.FACING,x==3?Direction.EAST:Direction.WEST)));
            var base=new RailTemplate("Multi-level portal",seeds,19,36,List.of());
            var start=RailPlan.point(h.absolutePos(new BlockPos(700+degrees*5,150,600)).getCenter());double angle=Math.toRadians(degrees);
            var req=new RailRequest(List.of(start,start.add(new V(73*Math.sin(angle),0,73*Math.cos(angle)))),base,null,36,0,false,false,0,0,false,true,false);
            var plan=new RailPlan(req);plan.validatePlacement();RailPW.preflight(h.getLevel(),plan);
            long mastCount=plan.blocks.values().stream().filter(s->s.getBlock()==paw("lattice_mast_galvanized").getBlock()).count();
            h.assertTrue(mastCount==78,"portal duplicated its columns: "+mastCount+" instead of 78 at "+degrees);
            h.assertTrue(plan.pwNodes.size()==30,"portal lost electrical equipment");
            for(var pos:plan.pwNodes.keySet()) {
                var state=plan.blocks.get(pos);var support=plan.blocks.get(pos.offset(RailPW.supportOffset(state)));
                if(RailPW.cantilever(state))h.assertTrue(support!=null&&support.getBlock()==paw("lattice_mast_galvanized").getBlock(),"cantilever remained on the obsolete column");
                else {
                    h.assertTrue(support!=null&&RailPW.bracket(support),"standing terminal detached from beam");
                    h.assertTrue(state.getValue(AbstractRotatableBlock.FACING)==support.getValue(AbstractRotatableBlock.FACING)&&state.getValue(AbstractRotatableBlock.ROTATION).equals(support.getValue(AbstractRotatableBlock.ROTATION))&&state.getValue(de.mrjulsen.paw.block.AbstractPlaceableInsulatorBlock.MULTIPART_SEGMENT).equals(support.getValue(de.mrjulsen.paw.block.abstractions.AbstractRotatedConnectableBlock.MULTIPART_SEGMENT)),"terminal model is offset from its native beam segment");
                }
            }
            long joints=plan.blocks.values().stream().filter(RailPW::bracket).filter(s->s.getValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE)==de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST&&s.getValue(de.mrjulsen.paw.block.PowerLineBracketBlock.POST_TYPE)==de.mrjulsen.paw.block.abstractions.IHorizontalExtensionConnectable.EPostType.LATTICE).count();
            h.assertTrue(joints==12,"portal is missing native mast connection collars: "+joints);
            var player=prepare(h,plan,"ACL_Portal10_"+degrees);pin(h,plan,pinned);act(player,0,req);plans.add(plan);players.add(player);
        }
        h.runAfterDelay(25,()->{for(int i=0;i<plans.size();i++){for(var e:plans.get(i).blocks.entrySet())if(RailPWConfig.isPW(e.getValue()))h.assertTrue(h.getLevel().getBlockState(e.getKey()).equals(e.getValue())&&e.getValue().canSurvive(h.getLevel(),e.getKey()),"portal changed after native updates");act(players.get(i),1,null);}for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,false);h.succeed();});
    }


    @GameTest(template="empty",timeoutTicks=120)
    public static void portalJointsClearBallastAndShareEveryHeight(GameTestHelper h) {
        for(int heading:new int[]{0,8,16,22,32,43,64,86,107,128,171,213,255}) {
            var seeds=new ArrayList<RailRequest.Seed>();var mast=paw("lattice_mast_galvanized");
            for(int x:new int[]{2,16})for(int y=0;y<=12;y++)seeds.add(new RailRequest.Seed(x,y,0,mast.setValue(AbstractRotatableBlock.FACING,x==2?Direction.EAST:Direction.WEST)));
            var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
            for(int y:new int[]{5,8,10})for(int x=3;x<=15;x++)seeds.add(new RailRequest.Seed(x,y,0,beam.setValue(AbstractRotatableBlock.FACING,x<=9?Direction.EAST:Direction.WEST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==3||x==15?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
            var template=new RailTemplate("Three beam levels",seeds,19,1,List.of());
            var q=RailAlignmentGameTests.request(h,110,RailAlignmentGameTests.spec(0,List.of(RailAlignmentGameTests.straight(16)),List.of()),1);
            var plan=new RailPlan(q);double yaw=heading*Math.PI/128;
            java.util.function.Function<RailRequest.Seed,BlockPos> raw=seed->new BlockPos(1000+(int)Math.floor(seed.x()*Math.cos(yaw)),110+seed.y(),1000-(int)Math.floor(seed.x()*Math.sin(yaw)));
            for(var seed:seeds)if(seed.y()==0)plan.blocks.put(raw.apply(seed),Blocks.STONE.defaultBlockState());
            var moved=RailPW.brackets(plan,template,yaw,raw);
            for(int x:new int[]{2,16}) {
                var foot=seeds.stream().filter(v->v.x()==x&&v.y()==0).findFirst().orElseThrow();var destination=moved.get(foot.pos());
                h.assertTrue(!destination.equals(raw.apply(foot)),"mast foot stayed inside ballast at heading "+heading);
                for(var seed:seeds)if(seed.x()==x){var target=moved.get(seed.pos());h.assertTrue(target.getX()==destination.getX()&&target.getZ()==destination.getZ(),"beam levels regenerated competing uprights");}
            }
            h.assertTrue(plan.blocks.values().stream().filter(v->v.getBlock()==mast.getBlock()).count()==26,"outward repair duplicated mast");
            h.assertTrue(!plan.hasConflicts(),"shared beam joint could not be reached at heading "+heading+": "+plan.conflictMessage());
            for(var e:plan.blocks.entrySet())if(RailPW.bracket(e.getValue()))h.assertTrue(RailPW.survives(plan,e.getKey(),e.getValue()),"broken native beam support at heading "+heading);
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void diagonalPortalCapsShareModelAxisAndClearAdjacentBallast(GameTestHelper h) {
        for(int heading=0;heading<256;heading++) {
            var seeds=new ArrayList<RailRequest.Seed>();var mast=paw("lattice_mast_galvanized");
            for(int x:new int[]{2,16})for(int y=0;y<=12;y++)seeds.add(new RailRequest.Seed(x,y,0,mast.setValue(AbstractRotatableBlock.FACING,x==2?Direction.EAST:Direction.WEST)));
            var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
            for(int y:new int[]{5,8,10})for(int x=3;x<=15;x++)seeds.add(new RailRequest.Seed(x,y,0,beam.setValue(AbstractRotatableBlock.FACING,x<=9?Direction.EAST:Direction.WEST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==3||x==15?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
            var template=new RailTemplate("Adjacent ballast",seeds,19,1,List.of());
            var q=RailAlignmentGameTests.request(h,110,RailAlignmentGameTests.spec(0,List.of(RailAlignmentGameTests.straight(16)),List.of()),1);
            var plan=new RailPlan(q);double yaw=heading*Math.PI/128;
            java.util.function.Function<RailRequest.Seed,BlockPos> raw=seed->new BlockPos(1000+(int)Math.floor(seed.x()*Math.cos(yaw)),110+seed.y(),1000-(int)Math.floor(seed.x()*Math.sin(yaw)));
            for(var seed:seeds)if(seed.y()==0) {
                double sign=seed.x()==2?-1:1,dx=sign*Math.cos(yaw),dz=-sign*Math.sin(yaw);
                var outward=Math.abs(dx)>=Math.abs(dz)?(dx>=0?Direction.EAST:Direction.WEST):(dz>=0?Direction.SOUTH:Direction.NORTH);
                // The old foot-cell-only check missed both the adjacent step and the
                // ledge immediately below that step; alternate the two fixtures.
                var inner=raw.apply(seed).relative(outward.getOpposite());if(heading%2==1)inner=inner.below();
                plan.blocks.put(inner,Blocks.STONE.defaultBlockState());
            }
            var moved=RailPW.brackets(plan,template,yaw,raw);h.assertTrue(!plan.hasConflicts(),"portal conflict at heading "+heading+": "+plan.conflictMessage());
            for(int x:new int[]{2,16}) {
                var foot=seeds.stream().filter(v->v.x()==x&&v.y()==0).findFirst().orElseThrow();var target=moved.get(foot.pos());
                h.assertTrue(!target.equals(raw.apply(foot)),"adjacent ballast did not move mast at heading "+heading);
                for(var seed:seeds)if(seed.x()==x){var p=moved.get(seed.pos());h.assertTrue(p.getX()==target.getX()&&p.getZ()==target.getZ(),"mast levels split after cap repair");}
            }
            h.assertTrue(plan.blocks.values().stream().filter(v->v.getBlock()==mast.getBlock()).count()==26,"repair duplicated a column");
            for(int y:new int[]{115,118,120}) {
                var row=plan.blocks.entrySet().stream().filter(e->e.getKey().getY()==y&&RailPW.bracket(e.getValue())).toList();
                var ref=row.getFirst();var block=(AbstractRotatableBlock)ref.getValue().getBlock();double angle=Math.toRadians(block.getYRotation(ref.getValue()));
                var off=block.getOffset(ref.getValue());double originX=ref.getKey().getX()+.5+off.x,originZ=ref.getKey().getZ()+.5+off.y;
                for(var e:row) {
                    var offset=block.getOffset(e.getValue());double dx=e.getKey().getX()+.5+offset.x-originX,dz=e.getKey().getZ()+.5+offset.y-originZ;
                    h.assertTrue(Math.abs(Math.cos(angle)*dx-Math.sin(angle)*dz)<1e-5,"supported cap is visually off the beam axis at heading "+heading+": "+e.getKey());
                    h.assertTrue(RailPW.survives(plan,e.getKey(),e.getValue()),"native beam support missing at heading "+heading);
                }
            }
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void combinedPortalFootingsMoveBeforeSlopePaving(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=3;x<=15;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
        for(int x:new int[]{6,12})seeds.add(new RailRequest.Seed(x,1,0,AllBlocks.TRACK.getDefaultState()));
        for(int x:new int[]{2,16}) {
            // Ordinary feet are swept into the base before the native masts move.
            // Their old cells must not be dereferenced as retained paving supports.
            seeds.add(new RailRequest.Seed(x,0,0,Blocks.IRON_BLOCK.defaultBlockState()));
            for(int y=1;y<=10;y++)seeds.add(new RailRequest.Seed(x,y,0,paw("lattice_mast_galvanized").setValue(AbstractRotatableBlock.FACING,x==2?Direction.EAST:Direction.WEST)));
        }
        var beam=paw("power_line_bracket_galvanized").setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.HALF,net.minecraft.world.level.block.state.properties.Half.TOP);
        for(int x=3;x<=15;x++)seeds.add(new RailRequest.Seed(x,8,0,beam.setValue(AbstractRotatableBlock.FACING,x<=9?Direction.EAST:Direction.WEST).setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,x==3||x==15?de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.AT_POST:de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE)));
        for(int x:new int[]{6,12})seeds.add(new RailRequest.Seed(x,9,0,paw("insulator_green")));
        var base=new RailTemplate("Swept ordinary feet and native portal",seeds,19,16,List.of());
        var paving=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.RED_SANDSTONE.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        int cases=0;
        for(int degrees:new int[]{0,31,45,59})for(boolean repair:new boolean[]{false,true})for(int grade:new int[]{0,35}) {
            var start=new V(2000.5,120.5,2000.5);double angle=Math.toRadians(degrees);
            var req=new RailRequest(List.of(start,start.add(new V(48*Math.sin(angle),0,48*Math.cos(angle)))),base,null,16,0,false,true,grade,6,true,repair,false,paving);
            var plan=new RailPlan(req);plan.validatePlacement();
            h.assertTrue(!plan.pavingMaterials.isEmpty(),"combined PW/paver preview lost infill");
            h.assertTrue(!plan.pwWires.isEmpty(),"combined PW/paver preview lost wires");
            for(var e:plan.blocks.entrySet())if(RailPW.bracket(e.getValue()))h.assertTrue(RailPW.survives(plan,e.getKey(),e.getValue()),"paver damaged a relocated beam support");
            for(var pos:plan.pavingMaterials.keySet())h.assertTrue(!plan.nodes.containsKey(pos)&&!plan.pwNodes.containsKey(pos),"paver overwrote a functional node");
            cases++;
        }
        System.out.println("ACL combined ordinary-foot PW/paver preview regression: "+cases+" cases");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void fixedFourTrackClothoidsWireAndUndo(GameTestHelper h) {
        var module=module(false,1);var s=RailAlignmentGameTests.spec(21,List.of(RailAlignmentGameTests.arc(100,60,24)),List.of(new cn.axiomroads.loft.core.RailAlignment.Grade(0,15,0)));
        var base=new RailTemplate("Four lines",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(8,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(16,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(24,0,0,AllBlocks.TRACK.getDefaultState())),25,1,List.of());
        var start=RailPlan.point(h.absolutePos(new BlockPos(4096+170*64,170,8192)).getCenter());
        var req=new RailRequest(List.of(start,start.add(new V(0,0,20))),base,module,40,0,false,true,15,6,true,true,false).aligned(s);
        var plan=new RailPlan(req);plan.validatePlacement();h.assertTrue(plan.pwWires.size()>4*Math.ceil(plan.path.length()/40),"tight fixed curve did not shorten P&W spans");
        var p=prepare(h,plan,"ACL_AlignPW11");var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());act(p,0,req);
        h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),RailServer.historyAction(p,1,h.getLevel().dimension().location()).plan());RailAlignmentGameTests.graph(h,plan.curves,4);act(p,1,null);RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
    }

    private static void pin(GameTestHelper h,RailPlan plan,Set<net.minecraft.world.level.ChunkPos> pinned) {
        for(var pos:plan.blocks.keySet())pinned.add(new net.minecraft.world.level.ChunkPos(pos));for(var pos:plan.fakeTracks)pinned.add(new net.minecraft.world.level.ChunkPos(pos));
        for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,true);
    }

    @GameTest(template="empty",timeoutTicks=240)
    public static void radius200AndLargerFourTrackPWRepairMatrix(GameTestHelper h) {
        int cases=0;
        var base=new RailTemplate("Four PW lines",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(8,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(16,0,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(24,0,0,AllBlocks.TRACK.getDefaultState())),25,1,List.of());
        for(int radius:new int[]{200,300,1000})for(int heading:new int[]{0,21,43,87})for(int direction:new int[]{-1,1}) {
            var q=RailAlignmentGameTests.request(h,120,RailAlignmentGameTests.spec(heading,List.of(RailAlignmentGameTests.arc(radius,direction*40,24)),List.of()),4);
            var req=new RailRequest(q.controls(),base,module(false,1),40,0,false,false,0,6,true,true,false).aligned(q.alignment());
            RailPlan plan;
            try{plan=new RailPlan(req);}catch(IllegalArgumentException ex){throw new IllegalArgumentException("R="+radius+", heading="+heading+", turn="+direction+": "+ex.getMessage(),ex);}
            h.assertTrue(!plan.hasConflicts(),"R="+radius+", heading="+heading+", turn="+direction+": "+plan.conflictMessage());h.assertTrue(!plan.pwWires.isEmpty(),"R200+ fixture lost PW wires");cases++;
        }
        System.out.println("ACL radius >=200 PW four-track matrix: "+cases);h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=60)
    public static void nativePWFailureRollsBackBlocksEdgesAndNodes(GameTestHelper h) {
        var req=request(h,false,false,1);var plan=new RailPlan(req);var p=prepare(h,plan,"ACL_PW_Rollback");
        var before=new LinkedHashMap<BlockPos,BlockState>();for(var pos:plan.blocks.keySet())before.put(pos,h.getLevel().getBlockState(pos));for(var pos:plan.fakeTracks)before.put(pos,h.getLevel().getBlockState(pos));
        plan.pwWires.add(plan.pwWires.getFirst()); // Force native duplicate-edge rejection after creating real edges.
        boolean failed=false;
        try {
            var apply=RailServer.class.getDeclaredMethod("apply",net.minecraft.server.level.ServerLevel.class,RailPlan.class,Map.class);apply.setAccessible(true);apply.invoke(null,h.getLevel(),plan,before);
        }catch(java.lang.reflect.InvocationTargetException expected){failed=expected.getCause() instanceof IllegalArgumentException;}catch(ReflectiveOperationException e){throw new RuntimeException(e);}
        h.assertTrue(failed,"native duplicate-edge failure was not exercised");
        for(var e:before.entrySet())h.assertTrue(h.getLevel().getBlockState(e.getKey()).equals(e.getValue()),"PW failure left placed blocks");
        var g=RailPW.graph(h.getLevel());
        for(var node:g.getNodes())if(node.getData() instanceof BlockConnectorNodeData d)h.assertTrue(!plan.pwNodes.containsKey(d.getPos()),"PW failure left nodes");
        h.succeed();
    }
}
