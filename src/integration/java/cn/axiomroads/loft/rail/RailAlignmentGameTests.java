package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailAlignment.*;
import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.track.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailAlignmentGameTests {
    static Leg straight(double l){return new Leg(false,l,300,0,0);}
    static Leg arc(double r,double a,double t){return new Leg(true,0,r,a,t);}
    static Spec spec(int h,List<Leg> legs,List<Grade> grades){return new Spec(2,List.of(),300,0,h,false,legs,grades,true,24);}
    static RailTemplate base(int tracks){var seeds=new ArrayList<RailRequest.Seed>();for(int i=0;i<tracks;i++)seeds.add(new RailRequest.Seed(i*4,0,0,AllBlocks.TRACK.getDefaultState()));return new RailTemplate("Alignment",seeds,(tracks-1)*4+1,1,List.of());}
    // Separate long-running fixtures horizontally: forced chunks are not reference counted
    // by Minecraft, so one test must not release a chunk another test still needs.
    static RailRequest request(GameTestHelper h,int y,Spec s,int tracks){var p=RailPlan.point(h.absolutePos(new BlockPos(4096+y*64,y,8192)).getCenter());return new RailRequest(List.of(p,p.add(new V(0,0,20))),base(tracks),null,48,0,false,true,0,6,false,true,false).aligned(s);}
    static void act(net.minecraft.server.level.ServerPlayer p,int action,RailRequest r){RailServer.handle(p,action,p.serverLevel().dimension().location(),r);}
    static void graph(GameTestHelper h,Collection<com.simibubi.create.content.trains.track.BezierConnection> curves,int count) {
        Set<Object> graphs=new HashSet<>();
        for(var c:curves){var p=c.bePositions.getFirst();var state=h.getLevel().getBlockState(p);var ends=((ITrackBlock)state.getBlock()).getConnected(h.getLevel(),p,state,false,null).stream().filter(l->l.connectedViaTurn()&&l.getTurn().equalsSansMaterial(c)).distinct().toList();h.assertTrue(ends.size()==2,"native discovery lost curve");var g=Create.RAILWAYS.getGraph(h.getLevel(),ends.getFirst());h.assertTrue(g!=null&&g.locateNode(ends.getLast())!=null,"native graph lost curve end "+c.bePositions+" (graph="+(g==null?"missing":g.getNodes().size())+")");h.assertTrue(g.getConnectionsFrom(g.locateNode(ends.getFirst())).containsKey(g.locateNode(ends.getLast())),"native graph lost edge");graphs.add(g);}
        h.assertTrue(graphs.size()==count,"wrong number of rail networks: "+graphs.size());
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void transitionsProfileAndCantSurviveGraphUndoRedo(GameTestHelper h) {
        var s=spec(21,List.of(straight(80),arc(150,60,30),straight(120)),List.of(new Grade(0,10,0),new Grade(80,-15,40),new Grade(260,20,60)));
        var req=request(h,80,s,1);var plan=new RailPlan(req);plan.validatePlacement();
        var p=RailTemplateGameTests.prepare(h,plan,"ACL_AlignProfile");var pinned=pin(h,plan,new HashSet<>());act(p,0,req);
        h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),plan);graph(h,plan.curves,1);act(p,1,null);h.runAfterDelay(25,()->{act(p,2,null);h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),plan);graph(h,plan.curves,1);unpin(h,pinned);h.succeed();});});});
    }
    @GameTest(template="empty",timeoutTicks=150)
    public static void fourConcentricTracksAndCEEAutomaticallyShortenSpans(GameTestHelper h) {
        var q=request(h,130,spec(47,List.of(arc(100,-60,24)),List.of(new Grade(0,20,0))),4);
        var holder=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:catenary_holder")).defaultBlockState();
        var connector=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:connector")).defaultBlockState();
        var pole=new RailTemplate("CEE",List.of(new RailRequest.Seed(0,6,0,holder),new RailRequest.Seed(0,9,0,connector)),1,1,List.of());
        var req=new RailRequest(q.controls(),q.base(),pole,48,0,false,true,20,6,true,true,false).aligned(q.alignment());
        var plan=new RailPlan(req);plan.validatePlacement();h.assertTrue(plan.wires.size()>4*Math.ceil(plan.path.length()/48),"tight curve did not shorten CEE spans");h.assertTrue(!plan.terminalWires.isEmpty(),"CEE electrical wires absent");
        var p=RailTemplateGameTests.prepare(h,plan,"ACL_AlignFourCEE");var pinned=pin(h,plan,new HashSet<>());act(p,0,req);
        h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),plan);graph(h,plan.curves,4);act(p,1,null);unpin(h,pinned);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=40)
    public static void alignmentCodecsAndPiKeepExactRadius(GameTestHelper h) {
        var p=RailPlan.point(h.absolutePos(new BlockPos(64,70,64)).getCenter());
        var s=new Spec(1,List.of(150.0),300,30,0,false,List.of(),List.of(new Grade(0,12,0),new Grade(300,-10,80)),true,24);
        var q=new RailRequest(List.of(p,p.add(new V(0,0,400)),p.add(new V(400,0,400))),base(1),null,32,0,false,true,12,6,false).aligned(s);
        h.assertTrue(s.equals(RailAlignmentIO.load(RailAlignmentIO.save(s))),"alignment NBT changed parameters");var b=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());try{q.write(b);h.assertTrue(q.equals(RailRequest.read(b)),"alignment packet changed parameters");}finally{b.release();}
        var plan=new RailPlan(q);plan.validatePlacement();h.assertTrue(plan.path.at(plan.path.length()).sub(q.controls().getLast()).horizontal()<1e-7,"PI endpoint drifted");h.assertTrue(Math.abs(plan.path.alignment().curvature(400)-1.0/150)<1e-9,"PI radius changed");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=240)
    public static void existingStartAndEndKeepOldRailAndUndoRedo(GameTestHelper h) {
        var old=request(h,190,spec(32,List.of(straight(64)),List.of()),1);var oldPlan=new RailPlan(old);var p=RailTemplateGameTests.prepare(h,oldPlan,"ACL_AlignAnchors");var pinned=pin(h,oldPlan,new HashSet<>());act(p,0,old);
        h.runAfterDelay(25,()->{
            var endpoint=oldPlan.curves.getLast().bePositions.getSecond();var anchor=RailAnchors.capture(h.getLevel(),endpoint);
            var q=request(h,190,spec(0,List.of(straight(80),arc(150,45,24),straight(80)),List.of()),1).anchored(new RailAnchors(anchor,null));var plan=new RailPlan(q);plan.validatePlacement();
            pin(h,plan,pinned);
            act(p,0,q);
            h.runAfterDelay(25,()->{var all=new ArrayList<>(oldPlan.curves);all.addAll(plan.curves);graph(h,all,1);h.assertTrue(((TrackBlockEntity)h.getLevel().getBlockEntity(endpoint)).getConnections().size()==2,"old end disconnected");act(p,1,null);
                h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),oldPlan);act(p,2,null);
                    h.runAfterDelay(25,()->{graph(h,all,1);act(p,1,null);h.runAfterDelay(25,()->connectToEnd(h,p,oldPlan,anchor,pinned));});});});
        });
    }
    private static void connectToEnd(GameTestHelper h,net.minecraft.server.level.ServerPlayer p,RailPlan old,RailAnchors.Anchor end,Set<net.minecraft.world.level.ChunkPos> pinned) {
        // Build backwards into the original end from a known pose; terminal constraint is exact.
        var t=end.tangent();var start=end.center().add(t.mul(80)).add(new V(0,.5,0));
        int heading=Math.floorMod((int)Math.round(RailAlignment.bearing(t.mul(-1))/(Math.PI/128)),256);
        var q=new RailRequest(List.of(start,start.add(new V(0,0,10))),base(1),null,32,0,false,true,0,0,false).aligned(spec(heading,List.of(straight(80)),List.of())).anchored(new RailAnchors(null,end));
        var plan=new RailPlan(q);pin(h,plan,pinned);act(p,0,q);
        h.runAfterDelay(25,()->{var all=new ArrayList<>(old.curves);all.addAll(plan.curves);graph(h,all,1);act(p,1,null);h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),old);unpin(h,pinned);h.succeed();});});
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void staleAndInfeasibleAnchorsRejectBeforeWriting(GameTestHelper h) {
        var old=request(h,240,spec(0,List.of(straight(64)),List.of()),1);var plan=new RailPlan(old);var p=RailTemplateGameTests.prepare(h,plan,"ACL_AlignStale");var pinned=pin(h,plan,new HashSet<>());act(p,0,old);
        h.runAfterDelay(25,()->{var a=RailAnchors.capture(h.getLevel(),plan.curves.getLast().bePositions.getSecond());var q=request(h,240,spec(0,List.of(straight(80)),List.of()),1).anchored(new RailAnchors(a,null));var next=new RailPlan(q);for(var pos:next.blocks.keySet())h.getLevel().getChunk(pos.getX()>>4,pos.getZ()>>4);h.getLevel().setBlock(a.pos(),Blocks.GOLD_BLOCK.defaultBlockState(),2|16);boolean denied=false;try{RailServer.preflight(p,next);}catch(IllegalArgumentException ex){denied=true;}h.assertTrue(denied,"stale endpoint accepted");h.assertTrue(h.getLevel().getBlockState(a.pos()).is(Blocks.GOLD_BLOCK),"stale validation wrote world");boolean bad=false;try{new RailPlan(q.anchored(new RailAnchors(null,a)));}catch(IllegalArgumentException ex){bad=true;}h.assertTrue(bad,"infeasible fixed endpoint accepted");unpin(h,pinned);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void allRadiiNativeFitAndFourKilometres(GameTestHelper h) {
        for(double radius:new double[]{100,150,300,1000,3000})for(int sign:new int[]{-1,1})for(int heading:new int[]{0,27,129}) {
            var plan=new RailPlan(request(h,30,spec(heading,List.of(arc(radius,sign*30,24)),List.of(new Grade(0,25,0))),4));plan.validatePlacement();h.assertTrue(!plan.curves.isEmpty(),"native fit absent");
        }
        var plan=new RailPlan(request(h,30,spec(99,List.of(straight(4000)),List.of()),4));plan.validatePlacement();h.assertTrue(plan.curves.size()==500&&plan.nodes.size()==504,"4000m fixed alignment truncated");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void fixedAlignmentTunnelPreservesExcavationUndo(GameTestHelper h) {
        var q=request(h,100,spec(0,List.of(straight(40),arc(100,30,12),straight(40)),List.of(new Grade(0,15,0))),1);
        var seeds=new ArrayList<RailRequest.Seed>();for(int x=0;x<5;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));seeds.add(new RailRequest.Seed(2,1,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("Tunnel",seeds,5,1,List.of(),Map.of(),7);
        var req=new RailRequest(q.controls(),base,null,32,0,false,true,15,4,false,true,true).aligned(q.alignment());var plan=new RailPlan(req);plan.validatePlacement();var p=RailTemplateGameTests.prepare(h,plan,"ACL_AlignTunnel");var pinned=pin(h,plan,new HashSet<>());var air=plan.blocks.entrySet().stream().filter(e->e.getValue().isAir()&&!plan.fakeTracks.contains(e.getKey())).map(Map.Entry::getKey).findFirst().orElseThrow();h.getLevel().setBlock(air,Blocks.GOLD_BLOCK.defaultBlockState(),2|16);act(p,0,req);h.assertTrue(h.getLevel().getBlockState(air).isAir(),"tunnel failed to excavate");h.runAfterDelay(25,()->{act(p,1,null);h.assertTrue(h.getLevel().getBlockState(air).is(Blocks.GOLD_BLOCK),"tunnel undo lost world");unpin(h,pinned);h.succeed();});
    }
    static Set<net.minecraft.world.level.ChunkPos> pin(GameTestHelper h,RailPlan plan,Set<net.minecraft.world.level.ChunkPos> pinned) {
        for(var pos:plan.blocks.keySet())pinned.add(new net.minecraft.world.level.ChunkPos(pos));for(var pos:plan.fakeTracks)pinned.add(new net.minecraft.world.level.ChunkPos(pos));
        for(var chunk:pinned)h.getLevel().setChunkForced(chunk.x,chunk.z,true);return pinned;
    }
    static void unpin(GameTestHelper h,Set<net.minecraft.world.level.ChunkPos> pinned){for(var c:pinned)h.getLevel().setChunkForced(c.x,c.z,false);}

}
