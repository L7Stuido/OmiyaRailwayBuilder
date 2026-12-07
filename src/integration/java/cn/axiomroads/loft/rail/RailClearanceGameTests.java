package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.omiyaplus.railx.height.FlexiTrackHeightAccess;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailClearanceGameTests {
    @GameTest(template="empty",timeoutTicks=180)
    public static void gradedCantedRailsStayAboveWholeBlockTrackbed(GameTestHelper h) {
        List<RailPlan> plans=new ArrayList<>();
        for(int scenario=0;scenario<3;scenario++) {
            var seeds=new ArrayList<RailRequest.Seed>();
            for(int x=0;x<13;x++)for(int y=0;y<2;y++)seeds.add(new RailRequest.Seed(x,y,0,Blocks.COBBLESTONE.defaultBlockState()));
            for(int x:new int[]{3,9})seeds.add(new RailRequest.Seed(x,2,0,AllBlocks.TRACK.getDefaultState()));
            var base=new RailTemplate("Graded ballast",seeds,13,1,List.of());
            var start=RailPlan.point(h.absolutePos(new BlockPos(600+scenario*220,125,32)).getCenter());
            var controls=scenario==2?List.of(start,start.add(new V(0,4,70)),start.add(new V(15,4,140)),start.add(new V(30,0,210)))
                :List.of(start,start.add(new V(0,0,140)));
            var req=new RailRequest(controls,base,null,16,0,scenario==0,scenario<2,scenario==0?70:-70,scenario==1?-6:6,false,true,false);
            var plan=new RailPlan(req);plan.validatePlacement();plans.add(plan);
            h.assertTrue(plan.trackLift>.4&&plan.trackLift<1.25,"trackbed correction must lift smooth rails, not introduce metre steps");
            assertClearance(h,plan);
            var player=RailTemplateGameTests.prepare(h,plan,"ACL_Grade8_"+scenario);
            RailServer.handle(player,0,h.getLevel().dimension().location(),req);
            for(var n:plan.nodes.values()) {
                var be=(FlexiTrackHeightAccess)h.getLevel().getBlockEntity(n.pos());
                h.assertTrue(Math.abs(n.pos().getY()+be.railxOmiyaPlus$getHeight()-n.center().y())<1e-6,"server node height differs from preview");
            }
            System.out.println("ACL slope clearance scenario "+scenario+": lift="+plan.trackLift+", nodes="+plan.nodes.size());
        }
        h.runAfterDelay(30,()->{for(var p:plans)RailServer.checkConnections(h.getLevel(),p);h.succeed();});
    }
    static void assertClearance(GameTestHelper h,RailPlan plan) {
        Map<Long,Integer> tops=new HashMap<>();
        for(var e:plan.blocks.entrySet())if(e.getValue().is(Blocks.COBBLESTONE))tops.merge(ChunkPos.asLong(e.getKey().getX(),e.getKey().getZ()),e.getKey().getY()+1,Math::max);
        for(var c:plan.curves) {
            int count=(int)Math.ceil(c.getLength()*16);
            for(int i=0;i<=count;i++) {
                double t=(double)i/count;var tangent=c.getPosition(Math.min(1,t+.001)).subtract(c.getPosition(Math.max(0,t-.001))).normalize();
                checkWidth(h,tops,c.getPosition(t),c.getNormal(t).cross(tangent).normalize());
            }
        }
        for(var n:plan.nodes.values())for(int i=-8;i<=8;i++)checkWidth(h,tops,RailPlan.vec(n.center().add(n.tangent().mul(i/16.0))),RailPlan.vec(n.normal().cross(n.tangent())));
    }
    private static void checkWidth(GameTestHelper h,Map<Long,Integer> tops,Vec3 center,Vec3 side) {
        for(int i=-4;i<=4;i++) {
            var p=center.add(side.scale(i/4.0));var cell=BlockPos.containing(p);var top=tops.get(ChunkPos.asLong(cell.getX(),cell.getZ()));
            h.assertTrue(top==null||p.y>=top-1e-5,"rail/sleeper plane intersects ballast at "+cell+": "+p.y+" < "+top);
        }
    }
}
