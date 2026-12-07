package cn.axiomroads.loft.rail;

import java.util.*;
import net.minecraft.nbt.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** The primary route is in RailPlacement. These are the additional surveyed tracks. */
record RailSpanGroup(List<RailExistingRoute> peers, boolean split, int row,Map<Integer,Frame> frames,long signature) {
    record Frame(boolean split,int foot){
        Frame {require(Math.abs(foot)<=4,"柱位偏移最多 4 格");}
    }
    RailSpanGroup(List<RailExistingRoute> peers,boolean split,int row){this(peers,split,row,Map.of(),0);}
    RailSpanGroup signed(long value){return new RailSpanGroup(peers,split,row,frames,value);}

    static final RailSpanGroup EMPTY=new RailSpanGroup(List.of(),false,-1);
    RailSpanGroup {
        peers=List.copyOf(peers);frames=Map.copyOf(frames);
        require(frames.size()<=1024&&frames.keySet().stream().allMatch(i->i>=0&&i<4096),"逐架调整数量超限");
        require(peers.size()<RailBatch.LIMIT&&row>=-1&&row<4096,"跨股道参数超限");
        require(peers.stream().allMatch(RailExistingRoute::active)&&peers.stream().mapToInt(r->r.edges().size()).sum()<=1024,"跨股道参考数据超限");
    }
    CompoundTag save(){
        var tag=new CompoundTag();var list=new ListTag();
        for(var peer:peers)list.add(peer.save());
        var edits=new ListTag();
        for(var entry:new TreeMap<>(frames).entrySet()){
            var edit=new CompoundTag();edit.putInt("Index",entry.getKey());
            edit.putBoolean("Split",entry.getValue().split());edit.putInt("Foot",entry.getValue().foot());edits.add(edit);
        }
        if(!edits.isEmpty())tag.put("Frames",edits);if(signature!=0)tag.putLong("Signature",signature);
        tag.put("Peers",list);tag.putBoolean("Split",split);tag.putInt("Row",row);return tag;
    }
    static RailSpanGroup load(CompoundTag tag){
        if(tag.isEmpty())return EMPTY;
        var list=tag.getList("Peers",Tag.TAG_LIST);
        require(list.size()<RailBatch.LIMIT,"跨股道数量超限");
        var routes=new ArrayList<RailExistingRoute>();
        for(var entry:list)routes.add(RailExistingRoute.load((ListTag)entry));
        var frames=new HashMap<Integer,Frame>();var edits=tag.getList("Frames",Tag.TAG_COMPOUND);
        require(edits.size()<=1024,"逐架调整数量超限");
        for(var value:edits){var edit=(CompoundTag)value;frames.put(edit.getInt("Index"),new Frame(edit.getBoolean("Split"),edit.getInt("Foot")));}
        return new RailSpanGroup(routes,tag.getBoolean("Split"),tag.contains("Row")?tag.getInt("Row"):-1,frames,tag.getLong("Signature"));
    }
}
