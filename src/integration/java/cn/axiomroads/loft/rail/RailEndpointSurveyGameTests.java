package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;
import static cn.axiomroads.loft.rail.RailAlignmentGameTests.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailEndpointSurveyGameTests {
    @GameTest(template="empty")
    public static void surveyPicksDistanceAndUnionsEveryPair(GameTestHelper h){
        var a=BlockPos.ZERO;var b=a.south(8);var c=b.south(8);var d=c.east(8);
        var graph=new HashMap<BlockPos,List<RailEndpointSurvey.Link>>();
        link(graph,a,c,28);link(graph,a,b,8);link(graph,b,c,8);link(graph,a,d,19);link(graph,c,d,10);
        var selected=RailEndpointSurvey.shortestUnion(new TreeSet<>(List.of(a,c,d)),graph::get);
        h.assertTrue(selected.edges().size()==4&&selected.edges().stream().noneMatch(e->Set.of(e.from(),e.to()).equals(Set.of(a,c))),
            "short multi-edge section or direct third pair missing");
        h.succeed();
    }
    private static void link(Map<BlockPos,List<RailEndpointSurvey.Link>> graph,BlockPos a,BlockPos b,double length){
        var start=RailPlan.point(a.getCenter());var end=RailPlan.point(b.getCenter());var axis=end.sub(start).unit();var up=new V(0,1,0);
        var state=AllBlocks.TRACK.getDefaultState();
        var edge=new RailExistingRoute.Edge(a,b,start.add(axis.mul(.5)),end.sub(axis.mul(.5)),axis,axis.mul(-1),up,up,1,state,state,"track",false);
        graph.computeIfAbsent(a,k->new ArrayList<>()).add(new RailEndpointSurvey.Link(edge,length));
        graph.computeIfAbsent(b,k->new ArrayList<>()).add(new RailEndpointSurvey.Link(edge.reversed(),length));
    }
    @GameTest(template="empty")
    public static void independentStraightTracksRequirePairedEnds(GameTestHelper h){
        var level=h.getLevel();var origin=h.absolutePos(new BlockPos(18400,185,8800));
        var state=AllBlocks.TRACK.getDefaultState().setValue(TrackBlock.SHAPE,TrackShape.ZO);
        for(int x:new int[]{0,6})for(int z=0;z<=100;z++)level.setBlock(origin.offset(x,0,z),state,2|16);
        var ends=List.of(origin,origin.south(100),origin.east(6),origin.east(6).south(100));
        var routes=RailEndpointSurvey.routes(level,ends);
        h.assertTrue(routes.size()==2&&routes.stream().allMatch(r->r.edges().size()==2),"ordinary tracks were crossed or not compacted");
        routes.forEach(r->r.verify(level));
        try{RailEndpointSurvey.routes(level,ends.subList(0,3));h.fail("isolated selected end ignored");}
        catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains(ends.get(2).toShortString()),"missing end location");}
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=350,batch="endpointTurnout51")
    public static void surveyedTurnoutBuildsAndUnwiresBothOutlets(GameTestHelper h){
        var bar=Blocks.IRON_BLOCK.defaultBlockState();var holder=RailTemplateGameTests.cee("catenary_holder");
        var pole=new RailTemplate("portal",List.of(new RailRequest.Seed(0,8,0,bar),new RailRequest.Seed(1,8,0,bar),new RailRequest.Seed(1,7,0,holder)),2,1,List.of());
        turnout(h,207,pole,false);
    }
    static void turnout(GameTestHelper h,int offset,RailTemplate pole,boolean pw){
        var level=h.getLevel();var dim=level.dimension().location();
        var main=request(h,offset,spec(0,List.of(straight(128)),List.of()),1);
        var trunk=new RailPlan(main);var joint=trunk.curves.getFirst().bePositions.getSecond();
        var branch=main.aligned(spec(0,List.of(arc(180,16,0),straight(16)),List.of())).anchored(new RailAnchors(trunk.plannedJunctions().get(joint),null));
        var roads=List.of(main,branch);var track=RailBatch.compile(roads);
        var player=RailTemplateGameTests.prepare(h,track,pw?"ACL_SurveyPW51":"ACL_Survey51");var chunks=pin(h,track,new HashSet<>());
        RailConstructionQueue.submitBatch(player,new RailPackets.Batch(510,dim,roads),reply->h.runAfterDelay(26,()->{
            h.assertTrue(reply.success(),reply.message());
            var ends=List.of(trunk.curves.getFirst().bePositions.getFirst(),trunk.terminals.getFirst(),new RailPlan(branch).terminals.getFirst());
            var routes=RailEndpointSurvey.routes(level,ends);
            var saved=new ArrayList<RailTrackView.Track>();
            var positions=new HashSet<net.minecraft.world.level.ChunkPos>();
            for(var route:routes)route.referencePositions(pos->positions.add(new net.minecraft.world.level.ChunkPos(pos)));
            for(var pos:positions){
                var tag=net.minecraft.world.level.chunk.storage.ChunkSerializer.write(level,level.getChunk(pos.x,pos.z));
                saved.addAll(RailTrackScan.saved(pos,tag));
            }
            var packet=new RailMapPackets.TrackResult(UUID.randomUUID(),1,saved,true,"");
            var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            var remote=new RailTrackView(level.getServer().getLevel(net.minecraft.world.level.Level.NETHER),new HashMap<>());
            try{
                RailMapPackets.TrackResult.CODEC.encode(buf,packet);
                for(var t:RailMapPackets.TrackResult.CODEC.decode(buf).entries())remote.remote().put(t.pos(),t);
            }finally{buf.release();}
            var probed=RailEndpointSurvey.routes(remote,ends);
            h.assertTrue(probed.equals(routes),"saved turnout changed during transfer");
            probed.forEach(route->route.verify(level));
            h.assertTrue(routes.equals(RailEndpointSurvey.routes(level,ends.reversed())),"order-dependent selection");
            h.assertTrue(routes.size()==2&&routes.stream().mapToInt(r->r.edges().size()).sum()==track.curves.size(),"repeated or missing turnout segments");
            var group=new RailSpanGroup(routes.subList(1,2),false,0);
            var placement=new RailPlacement(routes.getFirst(),RailPlacement.Bridge.OFF,RailPlacement.Side.TEMPLATE,group);
            var request=new RailRequest(main.controls(),main.base(),pole,12,0,false,false,0,0,true,true,false).placement(placement);
            var wiring=new RailPlan(request,null,level);wiring.validatePlacement();
            var degree=new HashMap<BlockPos,Integer>();
            for(var wire:wiring.wires){degree.merge(wire.from(),1,Integer::sum);degree.merge(wire.to(),1,Integer::sum);}
            for(var wire:wiring.pwWires)if(wiring.pwNodes.get(wire.from()).catenary()){degree.merge(wire.from(),1,Integer::sum);degree.merge(wire.to(),1,Integer::sum);}
            h.assertTrue(degree.values().stream().filter(i->i==3).count()==1,"contact wire lacks a shared turnout socket");
            for(var end:ends)h.assertTrue(degree.entrySet().stream().anyMatch(e->{
                var point=pw?wiring.pwPosition(e.getKey(),0,false):e.getKey().getBottomCenter();
                return e.getValue()==1&&Math.hypot(point.x-end.getX()-.5,point.z-end.getZ()-.5)<=1.5;
            }),"no wire end above "+end);
            pin(h,wiring,chunks);
            RailConstructionQueue.submit(player,new RailPackets.Command(511,0,dim,request),built->h.runAfterDelay(26,()->{
                h.assertTrue(built.success(),built.message());
                h.assertTrue(degree.keySet().stream().allMatch(p->level.getBlockState(p).equals(wiring.blocks.get(p))),"missing built socket");
                if(pw)RailPW.check(level,RailServer.historyAction(player,1,dim).plan());
                act(player,1,null);routes.forEach(r->r.verify(level));graph(h,track.curves,1);
                h.assertTrue(degree.keySet().stream().allMatch(level::isEmptyBlock),"undo left contact devices");
                unpin(h,chunks);h.succeed();
            }));
        }));
    }
}
