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
