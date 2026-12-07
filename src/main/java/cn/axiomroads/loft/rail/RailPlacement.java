package cn.axiomroads.loft.rail;

import net.minecraft.nbt.*;
import static cn.axiomroads.loft.core.RailPath.require;

public record RailPlacement(RailExistingRoute route, Bridge bridge, Side side,RailSpanGroup group) {
    public RailPlacement(RailExistingRoute route,Bridge bridge,Side side){this(route,bridge,side,RailSpanGroup.EMPTY);}
    public enum Side {
        TEMPLATE("按模板"), LEFT("行进方向左侧"), RIGHT("行进方向右侧");
        final String label;
        Side(String label){this.label=label;}
        Side next(){return values()[(ordinal()+1)%values().length];}
    }
    public RailPlacement(RailExistingRoute route,Bridge bridge){this(route,bridge,Side.TEMPLATE);}
    public static final RailPlacement DEFAULT=new RailPlacement(RailExistingRoute.EMPTY,Bridge.OFF);
    public record Bridge(boolean enabled,double setback,double along,double lateral,double yaw,boolean lockLeft,boolean precise){
        public Bridge(boolean enabled,double setback,double along,double lateral,double yaw,boolean lockLeft){this(enabled,setback,along,lateral,yaw,lockLeft,false);}
        public Bridge(boolean enabled,double setback,double along,double yaw,boolean lockLeft){this(enabled,setback,along,0,yaw,lockLeft);}
        static final Bridge OFF=new Bridge(false,0,0,0,false);
        public Bridge {
            require(Double.isFinite(setback)&&setback>=0&&setback<=4&&Double.isFinite(along)&&Math.abs(along)<=4
                &&Double.isFinite(lateral)&&Math.abs(lateral)<=1&&Double.isFinite(yaw)&&Math.abs(yaw)<=(precise?180:45),"桥缘退距、纵移或旋转超出范围");
            if(precise){along=Math.round(along*16)/16.0;lateral=Math.round(lateral*16)/16.0;yaw=Math.round(yaw*256/360)*360.0/256;}
        }
    }
    public RailPlacement {require(route!=null&&bridge!=null&&side!=null&&group!=null&&(route.active()||group.peers().isEmpty()),"缺少施工参数");}
    public CompoundTag save(){
        var t=new CompoundTag();if(!group.equals(RailSpanGroup.EMPTY))t.put("Group",group.save());if(side!=Side.TEMPLATE)t.putString("Side",side.name());if(route.active())t.put("Route",route.save());
        if(bridge.enabled()){t.putBoolean("Bridge",true);t.putDouble("Setback",bridge.setback());t.putDouble("Along",bridge.along());
            t.putDouble("Lateral",bridge.lateral());t.putDouble("Yaw",bridge.yaw());t.putBoolean("LockLeft",bridge.lockLeft());if(bridge.precise())t.putBoolean("Precise",true);}
        return t;
    }
    public static RailPlacement load(CompoundTag t){
        require(t!=null,"缺少施工模式");
        return new RailPlacement(RailExistingRoute.load(t.getList("Route",Tag.TAG_COMPOUND)),t.getBoolean("Bridge")
            ?new Bridge(true,t.getDouble("Setback"),t.getDouble("Along"),t.getDouble("Lateral"),t.getDouble("Yaw"),t.getBoolean("LockLeft"),t.getBoolean("Precise")):Bridge.OFF,t.contains("Side")?Side.valueOf(t.getString("Side")):Side.TEMPLATE,RailSpanGroup.load(t.getCompound("Group")));
    }
}
