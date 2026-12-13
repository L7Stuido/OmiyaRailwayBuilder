package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;
import static cn.axiomroads.loft.rail.RailAlignmentGameTests.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailTransitionGameTests {
    private static RailTemplate deck(int count,int gap){
        return deck(count,gap,AllBlocks.TRACK.getDefaultState());
    }
    private static RailTemplate deck(int count,int gap,net.minecraft.world.level.block.state.BlockState rail){
        var seeds=new ArrayList<RailRequest.Seed>();
        int width=(count-1)*gap+5;
        for(int x=0;x<width;x++){
            seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
            if(x==0||x==width-1)seeds.add(new RailRequest.Seed(x,1,0,Blocks.IRON_BLOCK.defaultBlockState()));
        }
        for(int i=0;i<count;i++)seeds.add(new RailRequest.Seed(2+i*gap,2,0,rail));
        return new RailTemplate("deck",seeds,width,1,List.of());
    }
    private static RailRequest request(RailTemplate base,V... points){
        return new RailRequest(List.of(points),base,null,16,0,false,false,0,0,false,true,false)
            .aligned(RailAlignment.Spec.nodes(0));
    }
    @GameTest(template="empty",timeoutTicks=400,batch="joinedStation56")
    public static void connectTwoUnequalDoubleTrackEnds(GameTestHelper h){
        var level=h.getLevel();
        var origin=RailPlan.point(h.absolutePos(new BlockPos(23700,156,9600)).getCenter());
        var left=request(deck(2,8),origin.add(new V(0,0,-48)),origin);
        var right=request(deck(2,10),origin.add(new V(0,0,208)),origin.add(new V(0,0,160)));
        var before=new RailPlan(left);var after=new RailPlan(right);
        var player=RailTemplateGameTests.prepare(h,before,"ACL_Double56");
        var pinned=pin(h,before,new HashSet<>());pin(h,after,pinned);
        act(player,0,left);
        h.runAfterDelay(26,()->{
            var starts=RailAnchors.load(RailServer.continuation(player).save());
            h.assertTrue(starts.group()!=null&&starts.group().starts().size()==2,"two terminals not returned");
            var material=net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse("railways:track_dark_oak"));
            var template=deck(2,6,material.defaultBlockState());
            var draft=RailProject.startContinuation(new CompoundTag(),starts,template);
            h.assertTrue(RailMapDocument.decode(draft).points().size()==1,"unexpected starter leg");
            try{
                RailPlan.previewRails(request(template,origin,origin.add(new V(0,0,3))).anchored(starts));
                h.fail("short transition accepted");
            }catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("建议"),"missing length suggestion");}
            act(player,0,right);
            h.runAfterDelay(26,()->{
                var ends=after.terminals.reversed().stream().map(p->RailAnchors.capture(new RailTrackView(level),p)).toList();
                var joined=RailProject.finishContinuation(draft,ends,template);
                var anchors=RailAnchors.load(joined.getCompound("RailAnchors"));
                var link=request(template,origin,origin.add(new V(0,0,160))).anchored(anchors);
                var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
                try{link.write(buf);h.assertTrue(link.equals(RailRequest.read(buf)),"lost endpoints during sync");}finally{buf.release();}
                var plan=new RailPlan(link);plan.validatePlacement();pin(h,plan,pinned);
                var oldMaterial=before.curves.getFirst().getMaterial();
                h.assertTrue(plan.curves.stream().noneMatch(c->c.getMaterial().equals(oldMaterial)),"new rail kept the previous material");
                var preview=RailPlan.previewRails(link);
                h.assertTrue(preview.size()==plan.curves.size(),"preview missed rails");
                for(int i=0;i<preview.size();i++){
                    var rail=preview.get(i);var pair=plan.curves.get(i).bePositions;
                    h.assertTrue(rail.getFirst().equals(plan.nodes.get(pair.getFirst()).center())
                        &&rail.getLast().equals(plan.nodes.get(pair.getSecond()).center()),"preview does not match construction");
                }
                for(var a:anchors.all())h.assertTrue(plan.nodes.get(a.pos()).center().distance(a.center())<1e-6,"rail end moved");
                h.assertTrue(plan.blocks.get(BlockPos.containing(RailPlan.vec(origin.add(new V(6,1,0))))).is(Blocks.IRON_BLOCK),"outer wall missed the old deck");
                act(player,0,link);
                h.runAfterDelay(26,()->{
                    for(var a:anchors.all()){
                        h.assertTrue(level.getBlockState(a.pos()).is(a.state().getBlock()),"old track material changed");
                        h.assertTrue(((TrackBlockEntity)level.getBlockEntity(a.pos())).getConnections().size()==2,"unjoined endpoint");
                    }
                    graph(h,plan.curves,2);
                    act(player,1,null);
                    h.runAfterDelay(26,()->{
                        RailServer.checkConnections(level,before);RailServer.checkConnections(level,after);
                        act(player,2,null);
                        h.runAfterDelay(26,()->{graph(h,plan.curves,2);unpin(h,pinned);h.succeed();});
                    });
                });
            });
        });
    }
    @GameTest(template="empty")
    public static void freeContinuationPreservesStaggerGradeAndCant(GameTestHelper h){
        var origin=new V(42.5,141.5,15.5);
        for(int count=1;count<=4;count++){
            var base=deck(count,6);
            var first=new RailPlan(request(deck(count,8),origin.add(new V(-32,0,-64)),origin));
            var anchors=new ArrayList<RailAnchors.Anchor>();
            int lane=0;
            for(var pos:first.terminals){
                var n=first.nodes.get(pos);double d=lane++-(count-1)*.5;
                var p=n.center().add(n.tangent().mul(d*1.5)).add(new V(0,d*.125,0));
                var t=n.tangent().add(new V(.005*d,.004*d,0)).unit();
                var up=new V(.035*d,1,0);up=up.sub(t.mul(t.dot(up))).unit();
                anchors.add(new RailAnchors.Anchor(BlockPos.containing(RailPlan.vec(p)),n.state(),p,t,up));
            }
            var group=RailAnchors.grouped(anchors.reversed(),List.of(),null);
            var plan=new RailPlan(request(base,origin,origin.add(new V(40,0,94)),origin.add(new V(68,0,186))).anchored(group));
            plan.validatePlacement();
            for(var a:anchors){
                var n=plan.nodes.get(a.pos());
                h.assertTrue(n.center().distance(a.center())<1e-6&&n.normal().distance(a.normal())<1e-6&&n.tangent().distance(a.tangent())<1e-6,"lost endpoint geometry");
            }
            var second=plan.path.controlStations().get(1);
            h.assertTrue(plan.transition.shift(second,10).length()<1e-7,"transition persisted after P2");
            try{RailProject.startContinuation(new CompoundTag(),group,deck(count==1?2:1,6));h.fail("template mismatch accepted");}
            catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("股"),"missing count message");}
        }
        h.succeed();
    }
}
