package cn.axiomroads.loft.rail;

import net.minecraft.nbt.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import static cn.axiomroads.loft.core.RailPath.require;

/** No optional mod classes here: bounded, whitelisted design data, never network IDs. */
final class RailPWConfig {
    static boolean isPW(BlockState state) {return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("pantographsandwires");}
    static boolean isBracket(BlockState state) {return isPW(state)&&RailPW.bracket(state);}
    static boolean hasBrackets(RailTemplate template) {return template.seeds().stream().anyMatch(s->isBracket(s.state()));}
    static boolean isCantilever(BlockState state) {return isPW(state)&&RailPW.cantilever(state);}
    static CompoundTag sanitize(CompoundTag input) {
        CompoundTag result=new CompoundTag();
        number(input,result,"Width",2.5f,1.5f,6.5f);
        number(input,result,"Height",1.5f,0,3);
        number(input,result,"YOffset",0,0,.5f);
        number(input,result,"CatenaryHeight",1,0,3);
        number(input,result,"PostConnectionOffset",0,0,16);
        integer(input,result,"InsulatorType",0,1);
        integer(input,result,"MastConnectionType",0,2);
        ListTag settings=input.getList("SubCantileverSettings",10),clean=new ListTag();
        require(settings.size()<=3,"P&W 每个腕臂方块最多 3 个子腕臂");
        if(settings.isEmpty()){settings=new ListTag();settings.add(new CompoundTag());}
        for(var value:settings) {
            var source=(CompoundTag)value;var target=new CompoundTag();
            integer(source,target,"RegistrationArmType",0,2);integer(source,target,"InsulatorPlacement",0,1);
            target.putBoolean("ShowBracing",source.getBoolean("ShowBracing"));clean.add(target);
        }
        result.put("SubCantileverSettings",clean);return result;
    }
    private static void number(CompoundTag in,CompoundTag out,String key,float fallback,float min,float max) {
        float n=in.contains(key)?in.getFloat(key):fallback;
        require(Float.isFinite(n)&&n>=min&&n<=max,"P&W 参数超出范围："+key);out.putFloat(key,n);
    }
    private static void integer(CompoundTag in,CompoundTag out,String key,int min,int max) {
        int n=in.getInt(key);require(n>=min&&n<=max,"P&W 参数无效："+key);out.putInt(key,n);
    }
}
