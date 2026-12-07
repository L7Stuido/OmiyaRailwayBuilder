package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import java.util.List;

/** Horizontal rigid motion in the native block's local coordinates, about its centre. */
public record RailPose(double dx,double dy,double dz,double radians) {
    public RailPose(double dx,double dz,double radians){this(dx,0,dz,radians);}
    public RailPose {
        if(!Double.isFinite(dx)||!Double.isFinite(dy)||Math.abs(dy)>8||!Double.isFinite(dz)||!Double.isFinite(radians)||Math.abs(radians)>Math.PI+1e-9)
            throw new IllegalArgumentException("无效的 P&W 构件姿态");
    }
    static RailPose at(BlockPos host,BlockPos pivot,double angle,double x,double z){
        double a=host.getX()-pivot.getX(),b=host.getZ()-pivot.getZ(),c=Math.cos(angle),s=Math.sin(angle);
        return new RailPose(x+(c-1)*a+s*b,z-s*a+(c-1)*b,angle);
    }
    public Vec3 point(Vec3 p){
        double x=p.x-.5,z=p.z-.5,c=Math.cos(radians),s=Math.sin(radians);
        return new Vec3(.5+dx+c*x+s*z,p.y+dy,.5+dz-s*x+c*z);
    }
    Vec3 inverse(Vec3 p){
        double x=p.x-.5-dx,z=p.z-.5-dz,c=Math.cos(radians),s=Math.sin(radians);
        return new Vec3(.5+c*x-s*z,p.y-dy,.5+s*x+c*z);
    }
    Vec3 inverseDirection(Vec3 p){
        double c=Math.cos(radians),s=Math.sin(radians);
        return new Vec3(c*p.x-s*p.z,p.y,s*p.x+c*p.z);
    }
    AABB box(AABB b){
        var center=point(b.getCenter());double c=Math.abs(Math.cos(radians)),s=Math.abs(Math.sin(radians));
        return AABB.ofSize(center,c*b.getXsize()+s*b.getZsize(),b.getYsize(),s*b.getXsize()+c*b.getZsize());
    }
    public VoxelShape shape(VoxelShape nativeShape){
        if(radians==0)return nativeShape.move(dx,dy,dz);
        return RailPW.rotatedShape(nativeShape,radians).move(dx,dy,dz);
    }
    List<RailPlan.PWPort> ports(List<RailPlan.PWPort> nativePorts){
        return nativePorts.stream().map(p->new RailPlan.PWPort(point(p.contact()),p.tension()==null?null:point(p.tension()))).toList();
    }
    CompoundTag save(){
        var t=new CompoundTag();t.putDouble("X",dx);if(dy!=0)t.putDouble("Y",dy);t.putDouble("Z",dz);t.putDouble("Angle",radians);return t;
    }
    static RailPose load(CompoundTag t){return new RailPose(t.getDouble("X"),t.getDouble("Y"),t.getDouble("Z"),t.getDouble("Angle"));}
}
