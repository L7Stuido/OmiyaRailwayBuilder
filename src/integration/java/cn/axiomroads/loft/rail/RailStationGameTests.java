package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailStationGameTests {
    @GameTest(template="empty",timeoutTicks=420,batch="threeArmStation52")
    public static void selectedTracksResizeOneNativePortalAtEachSection(GameTestHelper h)throws Exception{
        station(h,portalFixture(),false);
    }
    private static RailTemplate portalFixture()throws Exception{
        try(var stream=RailStationGameTests.class.getResourceAsStream("/fixtures/three-arm-portal.nbt")){
            return RailTemplate.load(net.minecraft.nbt.NbtIo.readCompressed(Objects.requireNonNull(stream),net.minecraft.nbt.NbtAccounter.unlimitedHeap()));
        }
    }
    @GameTest(template="empty",timeoutTicks=480,batch="diagonalThree54")
    public static void defaultDiagonalThreeTrackPortalHasContinuousBeam(GameTestHelper h)throws Exception{
        var pole=portalFixture();var level=h.getLevel();var dim=level.dimension().location();
        var document=new RailMapDocument(new CompoundTag());var tuning=document.bridge();
        h.assertTrue(tuning.enabled()&&tuning.precise()&&tuning.forTemplate(pole)==tuning,"three-arm portal did not select rigid placement");
        document.bridge(RailPlacement.Bridge.OFF);
        h.assertTrue(!new RailMapDocument(document.encode(dim.toString())).bridge().enabled(),"explicit off lost after reopening");
        var base=RailAlignmentGameTests.base(1);
        h.assertTrue(!tuning.forTemplate(base).enabled()&&!tuning.forTemplate(new RailTemplate("CEE",List.of(
            new RailRequest.Seed(0,6,0,RailTemplateGameTests.cee("catenary_holder"))),1,1,List.of())).enabled(),"civil or CEE template selected P&W tuning");
        var origin=RailPlan.point(h.absolutePos(new BlockPos(22100,170,9900)).getCenter());
        var tracks=new ArrayList<RailRequest>();
        for(int i=0;i<3;i++){
            var start=origin.add(new V(4*i,0,-3*i));
            tracks.add(new RailRequest(List.of(start,start.add(new V(30,0,40))),base,null,16,0,false,false,0,0,false));
        }
        var track=RailBatch.compile(tracks);var player=RailTemplateGameTests.prepare(h,track,"ACL_Diagonal54");
        var chunks=RailAlignmentGameTests.pin(h,track,new HashSet<>());
        RailConstructionQueue.submitBatch(player,new RailPackets.Batch(540,dim,tracks),reply->h.runAfterDelay(30,()->{
            h.assertTrue(reply.success(),reply.message());var ends=new ArrayList<BlockPos>();
            for(var r:tracks){var p=new RailPlan(r);ends.add(p.curves.getFirst().bePositions.getFirst());ends.add(p.terminals.getFirst());}
            var routes=RailEndpointSurvey.routes(level,ends);var first=routes.getFirst();
            var group=new RailSpanGroup(routes.subList(1,3),false,0);
            var request=new RailRequest(tracks.getFirst().controls(),base,pole,16,0,false,false,0,0,true)
                .placement(new RailPlacement(first,tuning,RailPlacement.Side.TEMPLATE,group));
            var preview=new RailPlan(request,null,level);preview.validatePlacement();RailAlignmentGameTests.pin(h,preview,chunks);
            var signed=request.placement(new RailPlacement(first,tuning,RailPlacement.Side.TEMPLATE,group.signed(preview.spanSignature())));
            RailConstructionQueue.submit(player,new RailPackets.Command(541,0,dim,signed),built->h.runAfterDelay(30,()->{
                h.assertTrue(built.success(),built.message());var placed=RailServer.historyAction(player,1,dim).plan();
                h.assertTrue(placed.tunedFrames==placed.spanStations.size()&&placed.tunedFrames>=3,"portal split into separate transforms");
                h.assertTrue(placed.sectionTracks.equals(preview.sectionTracks)&&placed.sectionTracks.stream().allMatch(n->n==3),
                    "three-track coverage: "+placed.sectionTracks+"; preview "+preview.sectionTracks);
                // The fixture also has two short feeder brackets at Y=9 with intentional free ends.
                // Only the upper row spans from the outer masts through the intermediate hanger.
                int crossbarY=placed.blocks.entrySet().stream().filter(e->RailPWConfig.isBracket(e.getValue()))
                    .mapToInt(e->e.getKey().getY()).max().orElseThrow();
                int hangerFaces=0;
                for(var e:placed.blocks.entrySet())if(e.getKey().getY()==crossbarY&&RailPWConfig.isBracket(e.getValue())){
                    var at=e.getKey();var state=level.getBlockState(at);
                    var pose=RailPoseStore.get(level,at);
                    h.assertTrue(state.equals(e.getValue())&&pose!=null&&Math.abs(pose.radians())>.1,"diagonal bracket lost its pose");
                    var axis=state.getValue(de.mrjulsen.paw.block.abstractions.AbstractRotatableBlock.FACING);
                    for(var side:List.of(axis,axis.getOpposite())){
                        var next=at.relative(side);var other=level.getBlockState(next);
                        h.assertTrue(RailPWConfig.isBracket(other)||RailPWConfig.isPW(other)&&RailPW.isMast(other),"missing beam member at "+next);
                        var adjacent=RailPoseStore.get(level,next);h.assertTrue(adjacent!=null,"unposed adjacent member");
                        var half=net.minecraft.world.phys.Vec3.atLowerCornerOf(side.getNormal()).scale(.5);
                        var center=new net.minecraft.world.phys.Vec3(.5,.5,.5);
                        var a=pose.point(center.add(half)).add(net.minecraft.world.phys.Vec3.atLowerCornerOf(at));
                        var b=adjacent.point(center.subtract(half)).add(net.minecraft.world.phys.Vec3.atLowerCornerOf(next));
                        h.assertTrue(a.distanceTo(b)<1e-6,"gap at beam joint "+next);
                        if(RailPW.isMast(other))hangerFaces++;
                    }
                }
                h.assertTrue(hangerFaces==4*placed.tunedFrames,"expected both faces of every intermediate hanger");
                RailPW.check(level,placed);routes.forEach(r->r.verify(level));RailAlignmentGameTests.unpin(h,chunks);h.succeed();
            }));
        }));
    }
    @GameTest(template="empty",timeoutTicks=420,batch="twoArmStation52")
    public static void twoArmPortalAddsHangersAndReversesFrame(GameTestHelper h)throws Exception{
        var original=portalFixture();
        var parts=new ArrayList<>(original.seeds());
        var beam=parts.stream().filter(s->s.x()==4&&RailPW.bracket(s.state())).findFirst().orElseThrow();
        parts.removeIf(s->s.x()==7||s.x()==8&&RailPortalSpan.contact(s));
        parts.add(new RailRequest.Seed(7,beam.y(),beam.z(),beam.state()));
        var configs=new HashMap<>(original.pawData());
        configs.keySet().removeIf(p->p.getX()==8);
        station(h,new RailTemplate("two arms",parts,original.width(),original.depth(),List.of(),configs,
            original.height(),original.pivot(),original.referenceRailY()),true);
    }
    @GameTest(template="empty",timeoutTicks=420,batch="portalTurnout52")
    public static void portalFollowsDivergingSurveyedTurnout(GameTestHelper h)throws Exception{
        RailEndpointSurveyGameTests.turnout(h,213,portalFixture(),true);
    }
    private static void station(GameTestHelper h,RailTemplate pole,boolean edit){
        var level=h.getLevel();var dim=level.dimension().location();
        var origin=RailPlan.point(h.absolutePos(new BlockPos(edit?19500:19000,170,8800)).getCenter());
        var requests=new ArrayList<RailRequest>();
        for(int i=0;i<4;i++){
            var p=origin.add(new V(i*5,0,i*16));var end=origin.add(new V(i*5,0,80));
            requests.add(new RailRequest(List.of(p,end),RailAlignmentGameTests.base(1),null,16,0,false,false,0,0,false));
        }
        var track=RailBatch.compile(requests);
        var player=RailTemplateGameTests.prepare(h,track,"ACL_Portal52");
        var chunks=RailAlignmentGameTests.pin(h,track,new HashSet<>());
        RailConstructionQueue.submitBatch(player,new RailPackets.Batch(520,dim,requests),reply->h.runAfterDelay(30,()->{
            h.assertTrue(reply.success(),reply.message());
            var ends=new ArrayList<BlockPos>();
            for(var req:requests){
                var lane=new RailPlan(req);ends.add(lane.curves.getFirst().bePositions.getFirst());ends.add(lane.terminals.getFirst());
            }
            var routes=RailEndpointSurvey.routes(level,ends);var first=routes.getFirst();
            var edits=edit?Map.of(3,new RailSpanGroup.Frame(false,0,1,0,true)):Map.<Integer,RailSpanGroup.Frame>of();
            var group=new RailSpanGroup(routes.subList(1,routes.size()),false,0,edits,0);
            var request=new RailRequest(List.of(first.edges().getFirst().entry(),first.edges().getLast().exit()),requests.getFirst().base(),pole,16,0,false,false,0,0,true)
                .placement(new RailPlacement(first,RailPlacement.Bridge.OFF,RailPlacement.Side.TEMPLATE,group));
            var plan=new RailPlan(request,null,level);plan.validatePlacement();
            var coverage=List.of(1,2,3,4,4,4);
            h.assertTrue(plan.sectionTracks.equals(coverage)||plan.sectionTracks.equals(coverage.reversed()),"wrong coverage per section: "+plan.sectionTracks);
            h.assertTrue(plan.spanStations.size()==6&&plan.masts.size()==12,"expected two feet at each of six portals");
            long arms=plan.pwNodes.values().stream().filter(RailPlan.PWNode::catenary).count();
            long wires=plan.pwWires.stream().filter(w->plan.pwNodes.get(w.from()).catenary()).count();
            h.assertTrue(arms==18&&wires==14&&plan.pwWires.size()-wires==10,"wrong contact or feeder count: "+arms+"/"+wires+"/"+plan.pwWires.size());
            RailAlignmentGameTests.pin(h,plan,chunks);
            RailConstructionQueue.submit(player,new RailPackets.Command(521,0,dim,request),built->h.runAfterDelay(30,()->{
                h.assertTrue(built.success(),built.message());
                RailPW.check(level,RailServer.historyAction(player,1,dim).plan());
                for(var e:plan.blocks.entrySet())if(RailPWConfig.isPW(e.getValue()))
                    h.assertTrue(level.getBlockState(e.getKey()).equals(e.getValue())&&e.getValue().canSurvive(level,e.getKey()),"unsupported member "+e.getKey());
                RailAlignmentGameTests.act(player,1,null);routes.forEach(r->r.verify(level));RailAlignmentGameTests.unpin(h,chunks);h.succeed();
            }));
        }));
    }
    @GameTest(template="empty")
    public static void largeStationDraftRetainsHighNumberedBranches(GameTestHelper h){
        var draft=new CompoundTag();
        RailProject.points(draft,new V(0,30,0),new V(0,30,24));
        var copied=RailProject.parallel(draft,40,5);
        var routes=RailProject.routes(copied);
        h.assertTrue(routes.size()==40&&RailMapDocument.decode(routes.get(39)).points().getFirst().x()==195.5,"parallel track #40 missing");
        var branch=RailProject.slot(copied,0,true);
        RailProject.linkBranch(branch,39);RailProject.linkEnd(branch,38);
        var project=RailProject.load(branch.getCompound(RailProject.KEY));
        h.assertTrue(RailProject.connected(project,38).equals(Set.of(38,39,40)),"high-numbered parents disconnected");
        h.assertTrue(RailProject.routes(RailProject.remove(branch,39)).size()==39,"dependent branch not removed");
        h.succeed();
    }

    // The rail marker sits two blocks above the foot. The arm sits at local Y=11.
    private static RailTemplate overhead(double railOffset){
        var example=RailPWGameTests.module(false,1);
        var arm=example.seeds().getFirst();
        var parts=new ArrayList<RailRequest.Seed>();
        var mount=new RailRequest.Seed(3,11,0,arm.state());parts.add(mount);
        var mast=RailPWGameTests.paw("lattice_mast_galvanized");
        for(int y=0;y<=12;y++)parts.add(new RailRequest.Seed(2,y,0,mast));
        parts.add(new RailRequest.Seed(7,2,0,AllBlocks.TRACK.getDefaultState().setValue(TrackBlock.SHAPE,TrackShape.ZO),0,railOffset));
        return new RailTemplate("Station mast",parts,8,1,List.of(),Map.of(mount.pos(),example.pawData().get(arm.pos()))).overhead();
    }
    @GameTest(template="empty")
    public static void railDatumSurvivesStorageRotationAndWireCodec(GameTestHelper h){
        var template=overhead(.25);
        var saved=template.save();
        var rotated=RailMastSide.reversed(RailTemplate.load(saved)).overhead();
        var bytes=new FriendlyByteBuf(Unpooled.buffer());
        try{
            rotated.write(bytes);var result=RailTemplate.read(bytes);
            h.assertTrue(result.referenceRailY()==2.25&&bytes.readableBytes()==0,"fractional rail datum lost");
        }finally{bytes.release();}
        saved.remove("ReferenceRailY");
        h.assertTrue(RailTemplate.load(saved).overhead().referenceRailY()==null,"old markerless template acquired a datum");
        h.assertTrue(RailSpanGroup.mastKey(1,0)==4104&&RailSpanGroup.mastKey(4095,7)<RailSpanGroup.mastKey(0,8),"old mast edits collide");
        var beam=new ArrayList<>(template.seeds());
        for(int x=0;x<3;x++)beam.add(new RailRequest.Seed(x,13,0,net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState()));
        var portal=new RailTemplate("Shared span",beam,8,1,List.of(),template.pawData(),14,3,template.referenceRailY());
        var lanes=new ArrayList<RailPortalSpan.Lane>();
        for(int i=0;i<9;i++)lanes.add(new RailPortalSpan.Lane(i,i*5,0,0));
        var mount=portal.seeds().getFirst();
        var fitted=RailPortalSpan.fit(portal,RailPortalSpan.rows(portal).getFirst(),lanes,List.of(mount),List.of(7.0),0);
        h.assertTrue(fitted.sockets().values().stream().filter(s->s.lane()>=0).count()==9&&fitted.template().referenceRailY()==2.25,"shared nine-track portal lost a contact or its rail datum");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=420,batch="stationConstruction49")
    public static void nineTracksAndSurveyedMastsBuildAtReferenceHeight(GameTestHelper h){
        var level=h.getLevel();var dim=level.dimension().location();
        var origin=h.absolutePos(new BlockPos(18400,170,8400)).getCenter();
        var requests=new ArrayList<RailRequest>();
        for(int i=0;i<9;i++){
            var p=RailPlan.point(origin.add(i*12,0,0));
            requests.add(new RailRequest(List.of(p,p.add(new V(0,0,32))),RailAlignmentGameTests.base(1),null,16,0,false,false,0,0,false));
        }
        var bytes=new FriendlyByteBuf(Unpooled.buffer());RailPackets.Batch batch;
        try{
            RailPackets.Batch.CODEC.encode(bytes,new RailPackets.Batch(490,dim,requests));
            batch=RailPackets.Batch.CODEC.decode(bytes);
            h.assertTrue(batch.routes().equals(requests)&&bytes.readableBytes()==0,"batch packet round trip");
        }finally{bytes.release();}
        var track=RailBatch.compile(batch.routes());
        var player=RailTemplateGameTests.prepare(h,track,"ACL_Station49");
        var chunks=RailAlignmentGameTests.pin(h,track,new HashSet<>());
        RailConstructionQueue.submitBatch(player,batch,reply->h.runAfterDelay(30,()->{
            h.assertTrue(reply.success(),reply.message());RailAlignmentGameTests.graph(h,track.curves,9);
            var routes=new ArrayList<RailExistingRoute>();
            for(var request:requests){
                var lane=new RailPlan(request);
                routes.add(RailExistingRoute.between(level,lane.curves.getFirst().bePositions.getFirst(),lane.terminals.getFirst()));
            }
            var edits=Map.of(RailSpanGroup.mastKey(1,8),new RailSpanGroup.Frame(true,0,0,2,true));
            var group=new RailSpanGroup(routes.subList(1,9),true,0,edits,0);
            h.assertTrue(RailSpanGroup.load(group.save()).equals(group),"survey or ninth mast edit lost");
            var pole=RailTemplate.load(overhead(0).save());
            var first=requests.getFirst();
            var placement=new RailPlacement(routes.getFirst(),RailPlacement.Bridge.OFF,RailPlacement.Side.TEMPLATE,group);
            var wiring=new RailRequest(first.controls(),first.base(),pole,16,0,false,false,0,0,true).placement(placement);
            var plan=new RailPlan(wiring,null,level);plan.validatePlacement();
            h.assertTrue(plan.pwNodes.size()==27&&plan.pwWires.size()==18,"expected three arms and two spans per track");
            int railY=(int)Math.round(routes.getFirst().edges().getFirst().entry().y());
            var adjusted=new RailRequest(first.controls(),first.base(),pole,16,1,false,false,0,0,true).placement(placement);
            h.assertTrue(new RailPlan(adjusted).pwNodes.keySet().stream().allMatch(p->p.getY()==railY+10),"manual mast height lost");
            RailAlignmentGameTests.pin(h,plan,chunks);
            RailConstructionQueue.submit(player,new RailPackets.Command(491,0,dim,wiring),built->h.runAfterDelay(30,()->{
                h.assertTrue(built.success(),built.message());
                for(var p:plan.pwNodes.keySet())
                    h.assertTrue(p.getY()==railY+9&&RailPWConfig.isCantilever(level.getBlockState(p)),"arm is not nine blocks above rail");
                for(var mast:plan.masts){
                    var foot=BlockPos.containing(RailPlan.vec(mast.foot()));
                    h.assertTrue(foot.getY()==railY-2&&level.getBlockState(foot).is(RailPWGameTests.paw("lattice_mast_galvanized").getBlock()),"foot is not two blocks below rail");
                }
                RailPW.check(level,RailServer.historyAction(player,1,dim).plan());RailAlignmentGameTests.act(player,1,null);
                routes.forEach(r->r.verify(level));
                h.runAfterDelay(26,()->{
                    RailAlignmentGameTests.act(player,1,null);
                    h.assertTrue(track.nodes.keySet().stream().allMatch(level::isEmptyBlock),"batch undo left track in world");
                    RailAlignmentGameTests.unpin(h,chunks);h.succeed();
                });
            }));
        }));
    }
}
