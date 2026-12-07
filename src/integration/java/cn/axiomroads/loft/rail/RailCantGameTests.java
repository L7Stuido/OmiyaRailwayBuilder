package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailPath.V;
import com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity;
import com.lhwdev.minecraft.railx.flexiTrack.rotate.RotationUtils;
import com.simibubi.create.content.trains.track.BezierConnection;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailCantGameTests {
    private static RailRequest request(V origin,int mode,double radius,int sign,double grade,boolean auto,boolean snap) {
        List<V> points;
        if(mode==0) {
            double a=Math.PI/4,k=4.0/3*Math.tan(a/4),x=radius*(1-Math.cos(a)),z=radius*Math.sin(a);
            points=List.of(origin,origin.add(new V(0,0,k*radius)),origin.add(new V(sign*(x-k*radius*Math.sin(a)),0,z-k*radius*Math.cos(a))),origin.add(new V(sign*x,0,z)));
        } else if(mode==1)points=List.of(origin,origin.add(new V(0,0,radius*1.25)),origin.add(new V(sign*radius*1.25,0,radius*1.25)));
        else points=List.of(origin,origin.add(new V(0,0,20)));
        var spec=new RailAlignment.Spec(mode,List.of(),radius,0,0,false,
            mode==2?List.of(new RailAlignment.Leg(true,0,radius,sign*45,0)):List.of(),List.of(),auto,24);
        return new RailRequest(points,RailAlignmentGameTests.base(1),null,32,0,snap,true,grade,auto?15:sign*15,false,true,false).aligned(spec);
    }
    private static double roll(Vec3 tangent,Vec3 normal) {
        var t=tangent.normalize();var up=new Vec3(0,1,0).subtract(t.scale(t.y)).normalize();
        return Math.toDegrees(Math.atan2(t.dot(up.cross(normal)),up.dot(normal)));
    }
    private static double nodeRoll(RailPlan.Node n){return roll(RailPlan.vec(n.tangent()),RailPlan.vec(n.normal()));}
    private static void close(GameTestHelper h,double expected,double actual,double tolerance,String context) {
        h.assertTrue(Math.abs(actual-expected)<=tolerance,context+": expected "+expected+" degrees, got "+actual);
    }
    private static void plateauCurves(GameTestHelper h,RailPlan plan,java.util.function.Function<BezierConnection,BezierConnection> actual) {
        int checked=0;
        for(var planned:plan.curves) {
            double a=nodeRoll(plan.nodes.get(planned.bePositions.getFirst())),b=nodeRoll(plan.nodes.get(planned.bePositions.getSecond()));
            if(Math.abs(Math.abs(a)-15)>1e-6||Math.abs(a-b)>1e-6)continue;
            var c=actual.apply(planned);h.assertTrue(c!=null,"placed curve missing");
            var local=new BezierConnection(c.bePositions,Couple.create(Vec3.ZERO,c.starts.getSecond().subtract(c.starts.getFirst())),c.axes,c.normals,true,false,c.getMaterial());
            for(double t:new double[]{.1,.5,.9}) {
                var tangent=local.getPosition(t+.0001).subtract(local.getPosition(t-.0001)).normalize();
                close(h,a,roll(tangent,local.getNormal(t)),.35,"native curve roll");
            }
            checked++;
        }
        h.assertTrue(checked>0,"fixture never reached the target cant outside transitions");
    }
    @GameTest(template="empty",timeoutTicks=120,batch="cant27")
    public static void fifteenDegreesReachesNativeCurvesInEveryEditingMode(GameTestHelper h) {
        for(int mode=0;mode<=2;mode++)for(double radius:new double[]{200,300,1000})for(int sign:new int[]{-1,1})for(double grade:new double[]{-35,0,35}) {
            var req=request(new V(.5,120.5,.5),mode,radius,sign,grade,true,mode==0);
            var plan=new RailPlan(req);plan.validatePlacement();int full=0;
            for(var n:plan.nodes.values()) {
                double degrees=nodeRoll(n);
                h.assertTrue(sign*degrees<=1e-6,"outer rail lowered");
                if(mode==0)close(h,-sign*15,degrees,1e-7,"Bezier node cant R"+radius);
                if(Math.abs(degrees+sign*15)<1e-6)full++;
            }
            h.assertTrue(full>=2,"fixed alignment never reached 15 degrees");
            plateauCurves(h,plan,c->c);
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=300,batch="cant27world")
    public static void actualRailXCantSurvivesPacketPlacementTicksNbtUndoRedo(GameTestHelper h) {
        var plans=new ArrayList<RailPlan>();var players=new ArrayList<net.minecraft.server.level.ServerPlayer>();
        var pinned=new HashSet<net.minecraft.world.level.ChunkPos>();
        for(int i=0;i<5;i++) {
            int mode=i<2?0:i<4?i-1:0,sign=i%2==0?1:-1;
            var req=request(RailPlan.point(h.absolutePos(new BlockPos(14000+i*600,110,16000)).getCenter()),mode,200,sign,i==1?-35:0,i!=4,i==1);
            var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try{req.write(buf);req=RailRequest.read(buf);}finally{buf.release();}
            var plan=new RailPlan(req);plan.validatePlacement();var player=RailTemplateGameTests.prepare(h,plan,"ACL_Cant27_"+i);
            RailAlignmentGameTests.pin(h,plan,pinned);RailAlignmentGameTests.act(player,0,req);plans.add(plan);players.add(player);
        }
        h.runAfterDelay(25,()->{
            for(var plan:plans)checkPlaced(h,plan);
            for(var p:players)RailAlignmentGameTests.act(p,1,null);
            h.runAfterDelay(25,()->{
                for(var plan:plans)for(var pos:plan.nodes.keySet())h.assertTrue(!(h.getLevel().getBlockEntity(pos) instanceof FlexiTrackBlockEntity),"undo left rail node");
                for(var p:players)RailAlignmentGameTests.act(p,2,null);
                h.runAfterDelay(25,()->{for(var plan:plans)checkPlaced(h,plan);RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
            });
        });
    }
    private static void checkPlaced(GameTestHelper h,RailPlan plan) {
        RailServer.checkConnections(h.getLevel(),plan);
        var actualAngles=new DoubleSummaryStatistics();double displayMax=0;
        for(var n:plan.nodes.values()) {
            var be=(FlexiTrackBlockEntity)h.getLevel().getBlockEntity(n.pos());
            var axis=be.getState().getShape().getAxes().getFirst();
            actualAngles.accept(Math.abs(roll(axis.getTangent(),axis.getNormal())));
            displayMax=Math.max(displayMax,Math.abs(Math.toDegrees(RotationUtils.getCant(axis))));
            close(h,nodeRoll(n),roll(axis.getTangent(),axis.getNormal()),1e-6,"live RailX node roll");
            // RailX displays projected crossfall, atan(tan(roll)/cos(grade)), rather
            // than rotation around a pitched tangent. Its Mth.atan2 also approximates.
            double display=Math.toDegrees(Math.atan(Math.tan(Math.toRadians(Math.abs(nodeRoll(n))))/axis.getTangent().horizontalDistance()));
            close(h,display,Math.abs(Math.toDegrees(RotationUtils.getCant(axis))),.002,"RailX projected cant readout");
            var tag=be.saveWithFullMetadata(h.getLevel().registryAccess());
            var restored=(FlexiTrackBlockEntity)BlockEntity.loadStatic(n.pos(),h.getLevel().getBlockState(n.pos()),tag,h.getLevel().registryAccess());
            var saved=restored.getState().getShape().getAxes().getFirst();
            close(h,nodeRoll(n),roll(saved.getTangent(),saved.getNormal()),1e-6,"reloaded node roll");
            for(var c:be.getConnections().values()) {
                var loaded=restored.getConnections().get(c.bePositions.getSecond());
                h.assertTrue(loaded!=null&&c.normals.equals(loaded.normals),"curve normals lost in NBT");
            }
        }
        plateauCurves(h,plan,c->((FlexiTrackBlockEntity)h.getLevel().getBlockEntity(c.bePositions.getFirst())).getConnections().get(c.bePositions.getSecond()));
        System.out.printf(Locale.ROOT,"ACL cant27 live: nodes=%d, actual roll=%.6f..%.6f deg, RailX projected maximum=%.6f deg%n",plan.nodes.size(),actualAngles.getMin(),actualAngles.getMax(),displayMax);
    }
}
