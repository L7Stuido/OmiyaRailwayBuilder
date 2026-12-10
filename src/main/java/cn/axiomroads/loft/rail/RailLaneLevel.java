package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import java.util.List;

/** A fixed rail surface is measured in world coordinates, independently of the clipboard origin. */
final class RailLaneLevel {
    static final String Y="RailLaneY";
    static Double get(CompoundTag tag){
        if(!tag.contains(Y,Tag.TAG_ANY_NUMERIC))return null;
        double y=tag.getDouble(Y);
        if(!Double.isFinite(y)||Math.abs(y)>=32766)throw new IllegalArgumentException("轨面高程超出范围");
        return y;
    }
    static List<V> controls(List<V> points,Double surface,RailMapAxis axis){
        if(surface==null)return points;
        double baseline=surface-axis.height();
        return points.stream().map(p->new V(p.x(),baseline,p.z())).toList();
    }
    static void set(CompoundTag route,double y,RailMapAxis axis){
        route.putDouble(Y,y);route.putFloat("RailGrade",0);route.putBoolean("RailOverrideGrade",false);
        route.getCompound("RailAlignment").remove("Grades");
        for(var point:route.getList("PathPoints",Tag.TAG_COMPOUND))
            ((CompoundTag)point).putInt("Y",(int)Math.floor(y-axis.height()));
    }
}
