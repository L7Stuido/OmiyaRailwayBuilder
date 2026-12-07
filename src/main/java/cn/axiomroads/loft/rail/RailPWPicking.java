package cn.axiomroads.loft.rail;

import de.mrjulsen.paw.blockentity.CantileverBlockEntity;
import de.mrjulsen.paw.util.collision.*;
import net.minecraft.core.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import org.joml.Vector3d;
import org.joml.Vector3f;
import java.util.Optional;

public final class RailPWPicking {
    public static final float RADIUS=.125f;
    /** Keep P&W's float-vector ABI while retaining the exact world point for ray tests and rendering. */
    public static final class WorldPoint extends Vector3f {
        private final Vec3 exact;
        public WorldPoint(Vec3 exact){super((float)exact.x,(float)exact.y,(float)exact.z);this.exact=exact;}
    }
    static Vec3 point(Vector3f value){return value instanceof WorldPoint p?p.exact:new Vec3(value);}
    private static Vector3d vector(Vec3 v){return new Vector3d(v.x,v.y,v.z);}
    private static RaycastHitResult pickArm(Level level,BlockPos host,Vec3 from,Vec3 to){
        if(!level.hasChunkAt(host)||!(level.getBlockEntity(host) instanceof CantileverBlockEntity arm))return null;
        var origin=new Vector3d(from.x,from.y,from.z);
        var direction=new Vector3d(to.x,to.y,to.z).sub(origin);
        double best=direction.length();
        if(best<1e-7)return null;
        direction.div(best);
        RaycastHitResult result=null;
        for(int i=0;i<arm.getSubCantileverSettings().size();i++){
            var data=arm.getCantileverInteractionShape(i);
            for(var root:java.util.List.of(data.stayTubeRoot(),data.bracketTubeRoot())){
                var hit=new LineShape(vector(point(root)),vector(point(data.front())),RADIUS).intersects(origin,direction);
                if(hit.isEmpty())continue;
                var point=hit.get();double distance=origin.distance(point);
                if(distance>=best)continue;
                best=distance;
                result=new RaycastHitResult(new Vec3(point.x,point.y,point.z),host.immutable(),distance,i);
            }
        }
        return result;
    }
    static BlockHitResult armHit(Level level,BlockPos host,Vec3 from,Vec3 to){
        var hit=pickArm(level,host,from,to);var back=from.subtract(to);
        return hit==null?null:new BlockHitResult(hit.getLocation(),Direction.getNearest(back.x,back.y,back.z),host,false);
    }
    public static Optional<RaycastHitResult> wireHit(Vector3d start,Vector3d end,Level level,float radius,ICollisionProvider provider){
        var from=new Vec3(start.x,start.y,start.z);var to=new Vec3(end.x,end.y,end.z);
        var hosts=RailPoseSpace.nearbyArms(level,from,to);
        if(from.equals(to))return Optional.empty();
        var result=RaycastUtils.rayTrace(start,end,level,radius,(world,pos,eye,look)->
            hosts.contains(pos)?Optional.empty():provider.tryHit(world,pos,eye,look));
        if(hosts.isEmpty()&&result.isEmpty())return result;
        // A P&W mounting cube can be in front of its own thin tubes. For this tool the
        // tubes are the selectable surface; other blocks still limit the visible ray.
        var query=new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,CollisionContext.empty()){
            @Override public VoxelShape getBlockShape(BlockState state,BlockGetter view,BlockPos pos){
                return hosts.contains(pos)?Shapes.empty():super.getBlockShape(state,view,pos);
            }
        };
        var visible=RailPickRay.visible(level,query,level.clip(query));
        double limit=visible.from().distanceTo(visible.to());
        result=result.filter(hit->hit.getDistance()<=limit);
        for(var host:hosts){
            var hit=pickArm(level,host,visible.from(),visible.to());
            if(hit!=null&&(result.isEmpty()||hit.getDistance()<result.get().getDistance()))result=Optional.of(hit);
        }
        return result;
    }
}
