package cn.axiomroads.loft.rail;

import java.util.*;
import net.minecraft.nbt.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** The primary route is in RailPlacement. These are the additional surveyed tracks. */
record RailSpanGroup(List<RailExistingRoute> peers, boolean split, int row,Map<Integer,Frame> frames,long signature) {
    record Frame(boolean split,int foot,int width,int along,boolean flipped){
        Frame(boolean split,int foot,int width,int along){this(split,foot,width,along,false);}
        Frame(boolean split,int foot){this(split,foot,0,0);}
        Frame split(boolean value){return new Frame(value,foot,width,along,flipped);}
        Frame foot(int value){return new Frame(split,value,width,along,flipped);}
        Frame width(int value){return new Frame(split,foot,value,along,flipped);}
        Frame move(int lateral,int forward){return new Frame(split,foot+lateral,width,along+forward,flipped);}
        Frame turn(){return new Frame(split,foot,width,along,!flipped);}
        Frame {require(foot>=-4&&foot<=4&&width>=-16&&width<=32&&along>=-24&&along<=24,"柱位 ±4 格，架宽调整 −16～32 格，纵移 ±24 格");}
    }
    // Section edits use 0..4095. Independent masts in the same section have their own keys.
    private static final int SECTIONS=4096, LEGACY_LANES=8, EDGE_BUDGET=1024;
    static int mastKey(int section,int lane){
        if(lane<0)return section;
        if(lane<LEGACY_LANES)return SECTIONS+section*LEGACY_LANES+lane;
        // Keep all alpha.48 keys; additional lanes occupy consecutive blocks of section IDs.
        return SECTIONS*(1+lane)+section;
    }
    RailSpanGroup(List<RailExistingRoute> peers,boolean split,int row){this(peers,split,row,Map.of(),0);}
    RailSpanGroup signed(long value){return new RailSpanGroup(peers,split,row,frames,value);}

    static final RailSpanGroup EMPTY=new RailSpanGroup(List.of(),false,-1);
    RailSpanGroup {
        peers=List.copyOf(peers);frames=Map.copyOf(frames);
        require(frames.size()<=1024&&frames.keySet().stream().allMatch(i->i>=0&&i<mastKey(0,EDGE_BUDGET+1)),"逐架调整数量超限");
        require(row>=-1&&row<SECTIONS,"横杆行号超限");
        require(peers.stream().allMatch(RailExistingRoute::active)&&peers.stream().mapToLong(r->r.edges().size()).sum()<=EDGE_BUDGET,"跨股道参考数据超限");
    }
    CompoundTag save(){
        var tag=new CompoundTag();var list=new ListTag();
        for(var peer:peers)list.add(peer.save());
        var edits=new ListTag();
        for(var entry:new TreeMap<>(frames).entrySet()){
            var edit=new CompoundTag();edit.putInt("Index",entry.getKey());
            if(entry.getValue().flipped())edit.putBoolean("Flipped",true);
            edit.putInt("Along",entry.getValue().along());edit.putInt("Width",entry.getValue().width());edit.putBoolean("Split",entry.getValue().split());edit.putInt("Foot",entry.getValue().foot());edits.add(edit);
        }
        if(!edits.isEmpty())tag.put("Frames",edits);if(signature!=0)tag.putLong("Signature",signature);
        tag.put("Peers",list);tag.putBoolean("Split",split);tag.putInt("Row",row);return tag;
    }
    static RailSpanGroup load(CompoundTag tag){
        if(tag.isEmpty())return EMPTY;
        var list=tag.getList("Peers",Tag.TAG_LIST);
        var routes=new ArrayList<RailExistingRoute>();
        long edges=0;
        for(var entry:list){
            var route=(ListTag)entry;edges+=route.size();
            require(!route.isEmpty()&&edges<=EDGE_BUDGET,"跨股道参考数据超限");
            routes.add(RailExistingRoute.load(route));
        }
        var frames=new HashMap<Integer,Frame>();var edits=tag.getList("Frames",Tag.TAG_COMPOUND);
        require(edits.size()<=1024,"逐架调整数量超限");
        for(var value:edits){var edit=(CompoundTag)value;frames.put(edit.getInt("Index"),new Frame(edit.getBoolean("Split"),edit.getInt("Foot"),edit.getInt("Width"),edit.getInt("Along"),edit.getBoolean("Flipped")));}
        return new RailSpanGroup(routes,tag.getBoolean("Split"),tag.contains("Row")?tag.getInt("Row"):-1,frames,tag.getLong("Signature"));
    }
}
