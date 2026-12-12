package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.gametest.framework.*;
import net.neoforged.neoforge.gametest.*;
import java.util.*;
import static cn.axiomroads.loft.rail.RailAlignmentGameTests.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailProjectGameTests {
    @GameTest(template="empty",timeoutTicks=320,batch="dragCrossovers54")
    public static void movingEitherSidePreservesBothNativeTurnouts(GameTestHelper h){
        var origin=RailPlan.point(h.absolutePos(new net.minecraft.core.BlockPos(23200,158,8200)).getCenter());
        var draft=new net.minecraft.nbt.CompoundTag();
        RailProject.points(draft,origin,origin.add(new V(0,0,160)));
        draft.put("RailAlignment",RailAlignmentIO.save(cn.axiomroads.loft.core.RailAlignment.Spec.nodes(0)));
        draft.putBoolean("RailTrackAxis",true);
        var left=dragDesign(draft);
        var second=RailProject.slot(draft,0,true);
        RailProject.points(second,origin.add(new V(6,0,0)),origin.add(new V(6,0,160)));
        second.put("RailAlignment",draft.getCompound("RailAlignment").copy());
        var right=dragDesign(second);
        var a=left.plannedJunctions().get(left.curves.getFirst().bePositions.getSecond()).facing(new V(0,0,1));
        var b=right.plannedJunctions().get(right.curves.get(2).bePositions.getSecond()).facing(new V(0,0,-1));
        var cross=RailProject.slot(second,0,true);RailProject.points(cross,a.center(),b.center());
        cross.put("RailAlignment",draft.getCompound("RailAlignment").copy());
        cross.put("RailAnchors",new RailAnchors(a,b).save());RailProject.linkBranch(cross,0);RailProject.linkEnd(cross,1);
        var fixed=cross.copy();fixed.getCompound(RailProject.KEY).getCompound("Parents").remove("2");
        boolean refused=false;
        try{dragLane(fixed,2,new V(1,0,0));}catch(IllegalArgumentException expected){refused=expected.getMessage().contains("实轨");}
        h.assertTrue(refused,"drag moved an external track endpoint");
        var moved=dragLane(cross,2,new V(.25,0,3));
        var anchors=RailAnchors.load(moved.getCompound("RailAnchors"));
        h.assertTrue(anchors.start().pos().equals(a.pos().south(3))&&anchors.end().pos().equals(b.pos().south(3)),"cross drag did not move both parents");
        h.assertTrue(anchors.start().center().distance(a.center().add(new V(.25,0,3)))<1e-5&&
            anchors.end().center().distance(b.center().add(new V(.25,0,3)))<1e-5,"spacing snap lost its fractional offset");
        var lanes=RailProject.routes(moved);
        for(int i=0;i<2;i++){
            var points=RailMapDocument.decode(lanes.get(i)).points();
            h.assertTrue(points.size()==3&&points.getFirst().z()==origin.z()&&points.getLast().z()==origin.z()+160,"stationary parent ends moved");
        }
        var finalDraft=dragLane(moved,0,new V(-1,0,0));
        var finalAnchors=RailAnchors.load(finalDraft.getCompound("RailAnchors"));
        h.assertTrue(finalAnchors.start().pos().equals(anchors.start().pos().west())&&finalAnchors.end().pos().equals(anchors.end().pos()),"parent drag moved wrong endpoint");
        var document=new RailMapDocument(moved);document.switchRoute(finalDraft);document.undo();
        h.assertTrue(document.encode("minecraft:overworld").getCompound("RailAnchors").equals(moved.getCompound("RailAnchors")),"drag undo lost anchors");
        document.redo();var restored=document.encode("minecraft:overworld");
        h.assertTrue(restored.getCompound(RailProject.KEY).equals(finalDraft.getCompound(RailProject.KEY))&&
            restored.getCompound("RailAnchors").equals(finalDraft.getCompound("RailAnchors")),"redo lost joined routes");
        var requests=RailProject.routes(finalDraft).values().stream().map(r->dragDesign(r).designRequest()).toList();
        var plan=RailBatch.compile(requests);var player=RailTemplateGameTests.prepare(h,plan,"ACL_Drag54");
        var chunks=pin(h,plan,new HashSet<>());var level=h.getLevel();
        RailConstructionQueue.submitBatch(player,new RailPackets.Batch(542,level.dimension().location(),requests),reply->h.runAfterDelay(30,()->{
            h.assertTrue(reply.success(),reply.message());
            for(var anchor:List.of(finalAnchors.start(),finalAnchors.end()))
                h.assertTrue(level.getBlockEntity(anchor.pos()) instanceof TrackBlockEntity be&&be.getConnections().size()==3,"shifted turnout lacks three native edges");
            graph(h,plan.curves,1);unpin(h,chunks);h.succeed();
        }));
    }
    private static RailPlan dragDesign(net.minecraft.nbt.CompoundTag route){
        var state=RailMapDocument.decode(route);
        return new RailPlan(new RailRequest(state.points(),base(1),null,16,0,false,false,0,0,false)
            .aligned(state.alignment()).anchored(RailAnchors.load(route.getCompound("RailAnchors"))));
    }
    private static net.minecraft.nbt.CompoundTag dragLane(net.minecraft.nbt.CompoundTag before,int lane,V delta){
        var handles=new TreeMap<Integer,List<RailMapPoint>>();
        RailProject.routes(before).forEach((id,r)->handles.put(id,RailMapPoint.handles(id,r,dragDesign(r).path,RailMapAxis.of(base(1)))));
        return new RailMapDrag(before,handles,handles.get(lane),RailProjectGameTests::dragDesign).apply(delta,id->{},r->dragDesign(r).path).draft();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void nativeCrossoverRadius(GameTestHelper h){
        var origin=new V(245.5,90.5,-2351.5);var tangent=new V(0,0,1);
        for(int[] span:new int[][]{{29,4},{32,5},{35,6},{40,8},{16,12}}){
            var end=origin.add(new V(span[1],0,span[0]));
            var req=new RailRequest(List.of(origin,end),base(1),null,32,0,false,false,0,0,false)
                .aligned(cn.axiomroads.loft.core.RailAlignment.Spec.nodes(0));
            var block=(com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlock)com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackMaterial.INSTANCE.maybeFlexible(req.seeds().getFirst().state().getBlock());
            var a=new RailAnchors.Anchor(net.minecraft.core.BlockPos.containing(RailPlan.vec(origin)),block.defaultBlockState(),origin,tangent,new V(0,1,0));
            var b=new RailAnchors.Anchor(net.minecraft.core.BlockPos.containing(RailPlan.vec(end)),block.defaultBlockState(),end,tangent.mul(-1),new V(0,1,0));
            try{
                var plan=new RailPlan(req.anchored(new RailAnchors(a,b)));
                double radius=plan.curves.stream().mapToDouble(com.lhwdev.minecraft.railx.common.BezierConnectionUtils::minRadius).min().orElseThrow();
                h.assertTrue(span[0]!=16&&radius>=32,"invalid native crossover radius "+radius);
            }catch(IllegalArgumentException ex){
                h.assertTrue(span[0]==16&&ex.getMessage().contains("半径"),ex.getMessage());
            }
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void storedParentEndBecomesThroughNode(GameTestHelper h){
        var parent=request(h,205,spec(0,List.of(straight(32)),List.of()),1);
        var old=new RailPlan(parent);var pos=old.terminals.getFirst();var anchor=old.designNodes().get(pos);
        var child=parent.aligned(spec(0,List.of(arc(140,25,0)),List.of())).anchored(new RailAnchors(anchor,null));
        var longer=parent.aligned(spec(0,List.of(straight(32),straight(32)),List.of()));
        var project=new net.minecraft.nbt.CompoundTag();var parents=new net.minecraft.nbt.CompoundTag();parents.putInt("1",0);project.put("Parents",parents);
        var selected=new LinkedHashMap<Integer,RailRequest>();selected.put(1,child);selected.put(0,longer);
        var fixed=RailProjectBindings.resolve(project,selected);
        var start=fixed.get(1).anchors().start();
        h.assertTrue(start.pos().equals(pos)&&start.junction(),"branch moved when parent end became a junction");
        RailBatch.compile(List.copyOf(fixed.values()));
        var wrong=new RailAnchors.Anchor(pos,anchor.state(),anchor.center().add(new V(.1,0,0)),anchor.tangent(),anchor.normal());
        selected.put(1,child.anchored(new RailAnchors(wrong,null)));
        try{RailProjectBindings.resolve(project,selected);h.fail("moved parent silently accepted");}
        catch(IllegalArgumentException ex){h.assertTrue(ex.getMessage().contains(pos.toShortString()),"missing changed parent position");}
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=160,batch="sharedDesignNode48")
    public static void secondaryParentAtSameNodeResolvesInAnyOrder(GameTestHelper h){
        var main=request(h,206,spec(0,List.of(straight(96)),List.of()),1);
        var trunk=new RailPlan(main);
        var pos=trunk.curves.getFirst().bePositions.getSecond();
        var joint=trunk.plannedJunctions().get(pos);
        var forward=main.aligned(spec(0,List.of(arc(120,24,0)),List.of())).anchored(new RailAnchors(joint,null));
        var secondParent=new RailPlan(forward).designNodes().get(pos);
        var reverse=main.aligned(spec(0,List.of(arc(120,24,0)),List.of())).anchored(new RailAnchors(secondParent,null));
        var stale=new RailAnchors.Anchor(pos,joint.state(),joint.center(),joint.tangent(),joint.normal(),joint.incoming().east(),joint.through());
        try{
            RailBatch.compile(List.of(main,forward.anchored(new RailAnchors(stale,null))));
            h.fail("changed incoming neighbour accepted");
        }catch(IllegalArgumentException expected){
            h.assertTrue(expected.getMessage().contains(pos.toShortString()),"missing stale node position");
        }
        var requests=List.of(reverse,forward,main);
        var plan=RailBatch.compile(requests);
        h.assertTrue(RailBatch.compile(List.of(main,forward,reverse)).nodes.keySet().equals(plan.nodes.keySet()),"order changed native nodes");
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_Node48");
        var chunks=pin(h,plan,new HashSet<>());
        var level=h.getLevel();
        RailConstructionQueue.submitBatch(player,new RailPackets.Batch(480,level.dimension().location(),requests),result->h.runAfterDelay(30,()->{
            h.assertTrue(result.success(),result.message());
            graph(h,plan.curves,1);
            h.assertTrue(((TrackBlockEntity)level.getBlockEntity(pos)).getConnections().size()==4,"expected four native edges");
            unpin(h,chunks);h.succeed();
        }));
    }
    @GameTest(template="empty",timeoutTicks=360,batch="draftJunction36")
    public static void unbuiltMainAndBranchShareOneNativeGraph(GameTestHelper h){
        var main=request(h,203,spec(0,List.of(straight(96)),List.of()),1);
        var trunk=new RailPlan(main);
        var joint=trunk.curves.getFirst().bePositions.getSecond();
        var anchor=trunk.plannedJunctions().get(joint);
        var branch=main.aligned(spec(0,List.of(arc(150,22,0),straight(36)),List.of())).anchored(new RailAnchors(anchor,null));
        var requests=List.of(branch,main);
        var plan=RailBatch.compile(requests);
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_DraftTurn");
        var chunks=pin(h,plan,new HashSet<>());var level=h.getLevel();
        var dim=level.dimension().location();
        level.setBlockAndUpdate(joint,net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState());
        RailConstructionQueue.submitBatch(player,new RailPackets.Batch(1,dim,requests),result->h.runAfterDelay(30,()->{
            h.assertTrue(result.success(),result.message());graph(h,plan.curves,1);
            h.assertTrue(((TrackBlockEntity)level.getBlockEntity(joint)).getConnections().size()==3,"junction degree");
            RailConstructionQueue.submit(player,new RailPackets.Command(2,1,dim,null),undo->h.runAfterDelay(30,()->{
                h.assertTrue(undo.success()&&level.getBlockState(joint).is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK),"joint undo");
                RailConstructionQueue.submit(player,new RailPackets.Command(3,2,dim,null),redo->h.runAfterDelay(30,()->{
                    h.assertTrue(redo.success(),redo.message());graph(h,plan.curves,1);unpin(h,chunks);h.succeed();
                }));
            }));
        }));
    }
    @GameTest(template="empty",timeoutTicks=240)
    public static void branchKeepsBothMainlineEdgesAcrossUndoRedo(GameTestHelper h){
        var main=request(h,187,spec(0,List.of(straight(96)),List.of()),1);
        var original=new RailPlan(main);
        var player=RailTemplateGameTests.prepare(h,original,"ACL_Branch");
        var pinned=pin(h,original,new HashSet<>());act(player,0,main);
        h.runAfterDelay(26,()->{
            var pos=original.curves.getFirst().bePositions.getSecond();
            var anchor=RailAnchors.junction(h.getLevel(),pos,new V(0,0,1));
            RailAnchors.verify(h.getLevel(),original.plannedJunctions().get(pos));
            var archive=RailRouteHistory.get(player).read(player,0);
            h.assertTrue(archive.getBoolean("Built")&&RailRouteHistory.get(player).knownNode(player,pos)
                &&RailMapDocument.decode(archive.getCompound("Draft")).points().size()==main.controls().size(),"built route missing from world history");
            var draft=RailProject.extend(new net.minecraft.nbt.CompoundTag(),anchor,-1);
            var document=new RailMapDocument(draft);
            var start=main.aligned(document.state().alignment()).anchored(new RailAnchors(anchor,null));
            var pilot=RailPlan.createPath(start);var end=pilot.at(pilot.length());
            var direction=pilot.frame(pilot.length(),0,0,false,0).tangent();
            var goal=end.add(direction.mul(60)).add(new V(direction.z(),0,-direction.x()).mul(-8));
            document.extendToward(pilot,goal.x(),goal.z());
            var branch=start.aligned(document.state().alignment());
            var route=RailPlan.createPath(branch);var actual=route.at(route.length());
            h.assertTrue(Math.hypot(goal.x()-actual.x(),goal.z()-actual.z())<.01,"map branch misses chosen destination");
            var plan=new RailPlan(branch);pin(h,plan,pinned);act(player,0,branch);
            var all=new ArrayList<>(original.curves);all.addAll(plan.curves);
            h.runAfterDelay(26,()->{
                h.assertTrue(((TrackBlockEntity)h.getLevel().getBlockEntity(pos)).getConnections().size()==3,"junction lacks three native edges");
                graph(h,all,1);act(player,1,null);
                h.runAfterDelay(26,()->{
                    graph(h,original.curves,1);RailServer.checkConnections(h.getLevel(),original);
                    h.assertTrue(!RailRouteHistory.get(player).read(player,0).getBoolean("Built"),"undone branch still active in history");
                    act(player,2,null);h.runAfterDelay(26,()->{graph(h,all,1);unpin(h,pinned);h.succeed();});
                });
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=160,batch="sharedHolder36")
    public static void branchReusesWiredHolderAndPreservesOutsideSpan(GameTestHelper h){
        var main=request(h,204,spec(0,List.of(straight(96)),List.of()),1);
        var original=new RailPlan(main);var level=h.getLevel();
        var player=RailTemplateGameTests.prepare(h,original,"ACL_SharedHolder");var chunks=pin(h,original,new HashSet<>());
        act(player,0,main);
        h.runAfterDelay(26,()->{
            var joint=original.curves.getFirst().bePositions.getSecond();
            var anchor=RailAnchors.junction(level,joint,new V(0,0,1));
            var state=RailTemplateGameTests.cee("catenary_holder");
            var pole=new RailTemplate("holder",List.of(new RailRequest.Seed(0,6,0,state)),1,1,List.of());
            var branch=new RailRequest(main.controls(),main.base(),pole,16,0,false,true,0,0,true,true,false)
                .aligned(spec(0,List.of(arc(180,25,0)),List.of())).anchored(new RailAnchors(anchor,null));
            var plan=new RailPlan(branch);pin(h,plan,chunks);
            var shared=plan.holders.iterator().next();var outside=shared.west(12);
            for(var pos:List.of(shared,outside)){
                level.setBlockAndUpdate(pos,state);
                ((com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock<?>)state.getBlock()).ensureNodesExist(level,pos,state);
            }
            var data=com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData.load(level);
            data.connectCatenary(shared,outside);
            var old=new com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryConnection(shared,outside);
            act(player,0,branch);h.assertTrue(data.getAllCatenaryConnections().contains(old),"branch disconnected existing span");
            h.runAfterDelay(26,()->{
                act(player,1,null);h.assertTrue(data.getAllCatenaryConnections().contains(old)&&level.getBlockState(shared).equals(state),"undo removed borrowed holder");
                graph(h,original.curves,1);unpin(h,chunks);h.succeed();
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=200)
    public static void continuedCEEUsesExistingPoleAndKeepsOldWires(GameTestHelper h){
        var pole=new RailTemplate("CEE",List.of(new RailRequest.Seed(0,6,0,RailTemplateGameTests.cee("catenary_holder")),new RailRequest.Seed(2,8,0,RailTemplateGameTests.cee("connector"))),3,1,List.of());
        continuation(h,pole,183,false);
    }
    static void continuation(GameTestHelper h,RailTemplate pole,int offset,boolean pw){
        continuation(h,pole,offset,pw,RailPlacement.DEFAULT);
    }
    static void continuation(GameTestHelper h,RailTemplate pole,int offset,boolean pw,RailPlacement settings){
        var start=request(h,offset,spec(0,List.of(straight(36)),List.of()),1);
        var req=new RailRequest(start.controls(),start.base(),pole,16,0,false,true,0,0,true,true,false).aligned(start.alignment()).placement(settings);
        var first=new RailPlan(req);var player=RailTemplateGameTests.prepare(h,first,pw?"ACL_PWContinue":"ACL_CEEContinue");
        var pinned=pin(h,first,new HashSet<>());act(player,0,req);
        h.runAfterDelay(26,()->{
            var boundary=RailAnchors.load(RailServer.continuation(player).save());
            var extension=req.aligned(spec(0,List.of(straight(32)),List.of())).anchored(boundary);
            var next=new RailPlan(extension);next.validatePlacement();pin(h,next,pinned);
            var seam=boundary.seam();h.assertTrue(seam!=null&&!seam.ports().isEmpty(),"boundary electrical terminals missing");
            for(var port:seam.ports()){
                h.assertTrue(!next.blocks.containsKey(port.pos()),"continued construction duplicates the end pole");
                h.assertTrue(next.wires.stream().anyMatch(w->w.from().equals(port.pos()))||next.pwWires.stream().anyMatch(w->w.from().equals(port.pos()))||next.terminalWires.stream().anyMatch(w->w.from().equals(port.pos())),"missing electrical seam");
                if(pw&&RailPWConfig.isCantilever(port.state())){
                    if(settings.bridge().precise()){
                        var oldContact=first.pwPosition(port.pos(),0,false);
                        h.assertTrue(port.pose()!=null&&next.pwPosition(port.pos(),0,false).distanceTo(oldContact)<1e-8,"continued fine wire did not reuse its posed port");
                    }
                    var wire=next.pwWires.stream().filter(w->w.from().equals(port.pos())).findFirst().orElseThrow();
                    int old=port.config().getList("SubCantileverSettings",10).getCompound(0).getInt("RegistrationArmType");
                    int current=next.pwNodes.get(wire.to()).config().getList("SubCantileverSettings",10).getCompound(0).getInt("RegistrationArmType");
                    h.assertTrue(old!=current,"cantilever parity restarted");
                }
            }
            var old=RailServer.historyAction(player,1,h.getLevel().dimension().location()).plan();
            act(player,0,extension);
            h.runAfterDelay(26,()->{act(player,1,null);h.runAfterDelay(26,()->{
                RailServer.checkConnections(h.getLevel(),old);h.assertTrue(RailServer.continuation(player).seam().equals(seam),"undo lost prior receipt");
                act(player,2,null);h.runAfterDelay(26,()->{var placed=RailServer.historyAction(player,1,h.getLevel().dimension().location()).plan();RailServer.checkConnections(h.getLevel(),placed);unpin(h,pinned);h.succeed();});
            });});
        });
    }
    @GameTest(template="empty",timeoutTicks=320,batch="projectBatch31")
    public static void independentRoutesShareOneUndoRecord(GameTestHelper h){
        var draft=new net.minecraft.nbt.CompoundTag();RailProject.points(draft,new V(4.5,70.5,8.5),new V(4.5,70.5,48.5));
        var second=RailProject.slot(draft,0,true);RailProject.points(second,new V(12.5,70.5,8.5),new V(12.5,70.5,48.5));
        var document=new RailMapDocument(second);var tuning=new RailPlacement.Bridge(true,.25,-2,1,26.565,true);document.bridge(tuning);
        var reopened=RailProject.next(document.encode("minecraft:overworld"));
        h.assertTrue(RailProject.active(reopened)==0&&reopened.getList("PathPoints",10).equals(draft.getList("PathPoints",10)),"legacy document did not preserve its original route");
        var restored=RailProject.next(reopened);h.assertTrue(new RailMapDocument(restored).bridge().equals(tuning)&&RailProject.active(restored)==1,"map switch lost bridge settings or route identity");
        h.assertTrue(RailProject.others(restored).size()==1&&!RailProject.others(restored).getCompound(0).getCompound("Settings").contains(RailProject.KEY),"project recursively saved itself");
        var a=request(h,196,spec(0,List.of(straight(48)),List.of()),1);
        var b=request(h,197,spec(0,List.of(arc(200,18,0)),List.of()),1);
        boolean conflict=false;try{RailBatch.compile(List.of(a,a));}catch(IllegalArgumentException e){conflict=true;}
        h.assertTrue(conflict,"overlapping project corridors accepted");
        var plan=RailBatch.compile(List.of(a,b));var player=RailTemplateGameTests.prepare(h,plan,"ACL_Batch31");
        var pinned=pin(h,plan,new HashSet<>());var dim=h.getLevel().dimension().location();
        var msg=new RailPackets.Batch(310,dim,List.of(a,b));var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try{RailPackets.Batch.CODEC.encode(buf,msg);msg=RailPackets.Batch.CODEC.decode(buf);}finally{buf.release();}
        RailConstructionQueue.submitBatch(player,msg,built->h.runAfterDelay(30,()->{
            h.assertTrue(built.success(),built.message());graph(h,plan.curves,2);
            RailConstructionQueue.submit(player,new RailPackets.Command(311,1,dim,null),undo->h.runAfterDelay(30,()->{
                h.assertTrue(undo.success(),undo.message());for(var node:plan.nodes.keySet())h.assertTrue(h.getLevel().getBlockState(node).isAir(),"project undo left a rail");
                RailConstructionQueue.submit(player,new RailPackets.Command(312,2,dim,null),redo->h.runAfterDelay(30,()->{
                    h.assertTrue(redo.success(),redo.message());graph(h,plan.curves,2);unpin(h,pinned);h.succeed();
                }));
            }));
        }));
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void ordinaryCreateStraightRetrofitDetectsMissingInteriorRail(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new net.minecraft.core.BlockPos(6080,180,6800));
        var track=com.simibubi.create.AllBlocks.TRACK.getDefaultState().setValue(com.simibubi.create.content.trains.track.TrackBlock.SHAPE,com.simibubi.create.content.trains.track.TrackShape.ZO);
        for(int z=0;z<=104;z++){var pos=origin.south(z);level.getChunkAt(pos);level.setBlock(pos,track,2|16);}
        var route=RailExistingRoute.between(level,origin.south(104),origin);
        h.assertTrue(route.edges().size()==2&&Math.abs(route.geometry().length()-104)<1e-6,"ordinary straight geometry changed");
        var pole=new RailTemplate("CEE",List.of(new RailRequest.Seed(0,6,0,RailTemplateGameTests.cee("catenary_holder"))),1,1,List.of());
        var q=new RailRequest(List.of(route.edges().getFirst().entry(),route.edges().getLast().exit()),base(1),pole,24,0,false,false,0,0,true)
            .placement(new RailPlacement(route,RailPlacement.Bridge.OFF));
        var plan=new RailPlan(q);var p=RailTemplateGameTests.prepare(h,plan,"ACL_Create31");act(p,0,q);
        route.verify(level);h.assertTrue(!plan.wires.isEmpty()&&plan.curves.isEmpty(),"ordinary retrofit built new rails");
        level.setBlock(origin.south(31),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2|16);
        boolean stale=false;try{route.verify(level);}catch(IllegalArgumentException e){stale=true;}h.assertTrue(stale,"missing reference rail accepted");
        var ramp=track.setValue(com.simibubi.create.content.trains.track.TrackBlock.SHAPE,com.simibubi.create.content.trains.track.TrackShape.AS);
        var root=origin.east(32);var slope=((com.simibubi.create.content.trains.track.ITrackBlock)ramp.getBlock()).getTrackAxes(level,root,ramp).getFirst();
        var delta=new net.minecraft.core.BlockPos((int)Math.signum(slope.x),(int)Math.signum(slope.y),(int)Math.signum(slope.z));
        for(int i=0;i<=12;i++){var pos=root.offset(delta.multiply(i));level.getChunkAt(pos);level.setBlock(pos,ramp,2|16);}
        var sloped=RailExistingRoute.between(level,root,root.offset(delta.multiply(12)));
        var elevated=new RailPlan(q.placement(new RailPlacement(sloped,RailPlacement.Bridge.OFF)));
        elevated.validatePlacement();h.assertTrue(elevated.wires.size()>0&&Math.abs(elevated.path.frame(4,0,0,false,0).tangent().y())>.6,"existing native slope was flattened");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=220)
    public static void retrofitCurvedRoutePreservesTrackAndHistory(GameTestHelper h){
        var main=request(h,177,spec(18,List.of(arc(180,24,0),straight(20)),List.of()),1);
        var plan=new RailPlan(main);var player=RailTemplateGameTests.prepare(h,plan,"ACL_Retrofit");
        var pinned=pin(h,plan,new HashSet<>());act(player,0,main);
        h.runAfterDelay(26,()->{
            var tail=RailServer.continuation(player).start();
            h.assertTrue(tail!=null&&tail.pos().equals(plan.terminals.getFirst()),"wrong continuation receipt");
            var route=RailExistingRoute.between(h.getLevel(),tail.pos(),plan.curves.getFirst().bePositions.getFirst());
            var pole=new RailTemplate("CEE",List.of(new RailRequest.Seed(0,6,0,RailTemplateGameTests.cee("catenary_holder"))),1,1,List.of());
            var req=new RailRequest(main.controls(),main.base(),pole,16,0,false,false,0,0,true,false,false)
                .placement(new RailPlacement(route,RailPlacement.Bridge.OFF));
            var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try{req.write(buf);h.assertTrue(req.equals(RailRequest.read(buf)),"route lost in network codec");}finally{buf.release();}
            var retrofit=new RailPlan(req);retrofit.validatePlacement();pin(h,retrofit,pinned);
            h.assertTrue(retrofit.nodes.isEmpty()&&retrofit.fakeTracks.isEmpty()&&retrofit.curves.isEmpty()&&!retrofit.wires.isEmpty(),"retrofit created tracks or no wires");
            act(player,0,req);RailServer.checkConnections(h.getLevel(),plan);route.verify(h.getLevel());
            h.runAfterDelay(26,()->{act(player,1,null);route.verify(h.getLevel());graph(h,plan.curves,1);
                h.runAfterDelay(26,()->{act(player,2,null);route.verify(h.getLevel());RailServer.checkConnections(h.getLevel(),plan);unpin(h,pinned);h.succeed();});
            });
        });
    }
}
