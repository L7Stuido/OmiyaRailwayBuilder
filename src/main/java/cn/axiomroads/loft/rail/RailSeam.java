package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Read-only boundary of a successful single-lane transaction. Matched against server history before use. */
record RailSeam(UUID owner,double station,List<Port> ports) {
    record Port(String run,BlockPos pos,BlockState state,CompoundTag config,double distance,int sequence,RailPose pose) {
        Port(String run,BlockPos pos,BlockState state,CompoundTag config,double distance,int sequence){
            this(run,pos,state,config,distance,sequence,null);
        }
    }
    RailSeam {
        ports=List.copyOf(ports);
        require(owner!=null&&Double.isFinite(station)&&station>=0&&station<=1e10&&ports.size()<=128,"续建端口数据超限");
        var keys=new HashSet<String>();
        for(var p:ports)require(keys.add(p.run)&&p.run.length()<=256&&Double.isFinite(p.distance)&&p.distance>=0&&p.distance<=4001&&p.sequence>=0&&p.sequence<=1,"续建接线端口无效");
    }
    CompoundTag save(){
        var t=new CompoundTag();t.putUUID("Edit",owner);t.putDouble("Station",station);
        var list=new ListTag();
        for(var p:ports){
            var e=new CompoundTag();e.putString("Run",p.run);e.putLong("Pos",p.pos.asLong());e.put("State",NbtUtils.writeBlockState(p.state));
            if(p.pose!=null)e.put("Pose",p.pose.save());
            if(p.config!=null)e.put("PW",p.config.copy());e.putDouble("Distance",p.distance);e.putInt("Parity",p.sequence);list.add(e);
        }
        t.put("Ports",list);return t;
    }
    static RailSeam load(CompoundTag t){
        var list=t.getList("Ports",Tag.TAG_COMPOUND);require(list.size()<=128&&t.hasUUID("Edit"),"续建端口格式无效");
        var ports=new ArrayList<Port>();
        for(var v:list){
            var e=(CompoundTag)v;var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),e.getCompound("State"));
            require(e.contains("PW")?RailStructures.isPWNode(state):RailStructures.isElectrical(state),"续建端口设备无效");
            ports.add(new Port(e.getString("Run"),BlockPos.of(e.getLong("Pos")),state,e.contains("PW")?(RailPWConfig.isCantilever(state)?RailPWConfig.sanitize(e.getCompound("PW")):new CompoundTag()):null,e.getDouble("Distance"),e.getInt("Parity"),e.contains("Pose")?RailPose.load(e.getCompound("Pose")):null));
        }
        return new RailSeam(t.getUUID("Edit"),t.getDouble("Station"),ports);
    }
}
