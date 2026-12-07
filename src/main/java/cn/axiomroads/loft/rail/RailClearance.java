package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Keep smooth native rails above the actual voxel trackbed, including both low canted edges. */
final class RailClearance {
    private RailClearance() {}
    static double requiredLift(RailPlan plan,Collection<RailRequest.Seed> rails) {
        if(plan.baseSourceY.isEmpty())return 0;
        Map<Double,Map<Long,Double>> tops=new HashMap<>();
        for(var rail:rails)tops.computeIfAbsent(rail.y()+rail.offsetY(),height->{
            Map<Long,Double> map=new HashMap<>();
            for(var entry:plan.baseSourceY.entrySet())if(entry.getValue()<height-1e-6) {
                var pos=entry.getKey();
                var state=plan.blocks.get(pos);
                if(state!=null&&!state.isAir()) {
                    double top=pos.getY()+1d;
                    if(plan.pavingMaterials.containsKey(pos))top=pos.getY()+state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS)/8d;
                    map.merge(ChunkPos.asLong(pos.getX(),pos.getZ()),top,Math::max);
                }
            }
            return map;
        });
        double lift=0;
        for(var curve:plan.curves) {
            var bed=tops.get(plan.curveSourceY.get(curve));
            var local=RailPlan.localCurve(curve);var origin=curve.starts.getFirst();
            int samples=Math.max(16,(int)Math.ceil(curve.getLength()*8));
            for(int i=0;i<=samples;i++) {
                double t=(double)i/samples;
                var tangent=local.getPosition(Math.min(1,t+.001)).subtract(local.getPosition(Math.max(0,t-.001))).normalize();
                lift=Math.max(lift,clearance(bed,local.getPosition(t).add(origin),tangent,local.getNormal(t)));
            }
        }
        for(var node:plan.nodes.values())for(int i=-4;i<=4;i++) {
            var tangent=RailPlan.vec(node.tangent());
            lift=Math.max(lift,clearance(tops.get(plan.nodeSourceY.get(node.pos())),RailPlan.vec(node.center()).add(tangent.scale(i/8.0)),tangent,RailPlan.vec(node.normal())));
        }
        // A uniform translation keeps gradients/radii and the spacing between parallel
        // tracks intact. Round upward, with headroom for the sub-block sampling interval.
        return lift<=1e-6?0:Math.ceil((lift+1.0/32)*16)/16;
    }
    private static double clearance(Map<Long,Double> bed,Vec3 center,Vec3 tangent,Vec3 normal) {
        if(bed==null||bed.isEmpty())return 0;
        var side=normal.cross(tangent).normalize();double needed=0;
        for(int i=-8;i<=8;i++) {
            var point=center.add(side.scale(i/8.0));
            // Include the cell crossed between samples: native grades are bounded to
            // 70 per mille. Query a narrow longitudinal envelope on either side.
            for(double along:new double[]{-.08,0,.08}) {
                var p=point.add(tangent.scale(along));var cell=BlockPos.containing(p);
                Double top=bed.get(ChunkPos.asLong(cell.getX(),cell.getZ()));
                if(top!=null)needed=Math.max(needed,top-p.y);
            }
        }
        return needed;
    }
}
