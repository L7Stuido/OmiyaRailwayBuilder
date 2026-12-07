package cn.axiomroads.loft.rail;

import com.moulberry.axiom.clipboard.Clipboard;
import com.simibubi.create.content.trains.track.ITrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Copies validated template data; old world graph IDs are never reused. */
final class RailClipboard {
    static RailTemplate capture() {
        require(!Clipboard.INSTANCE.isEmpty(),"请先在 Axiom 中复制模板（包含空气以保留总长度）");
        var clipboard=Clipboard.INSTANCE.getClipboard();var source=clipboard.blockRegion();
        var min=source.min();var max=source.max();
        int w=dimension(min.getX(),max.getX()),d=dimension(min.getZ(),max.getZ()),h=dimension(min.getY(),max.getY());
        List<RailRequest.Seed> seeds=new ArrayList<>();
        Map<BlockPos,CompoundTag> tags=new HashMap<>(),pawData=new LinkedHashMap<>();
        source.forEachEntry((x,y,z,state)->{
            if(state.isAir()||RailTemplate.isStrutProxy(state.getBlock()))return;
            var pos=new BlockPos(x,y,z);var local=pos.subtract(min);
            double ox=0,oy=0;
            if(state.getBlock() instanceof ITrackBlock||RailTemplate.isStrut(state.getBlock())||RailPWConfig.isCantilever(state)) {
                var compressed=clipboard.blockEntities()==null?null:clipboard.blockEntities().get(pos.asLong());
                var tag=compressed==null?new CompoundTag():compressed.decompress();
                if(state.getBlock() instanceof ITrackBlock){ox=tag.getDouble("RailxOmiyaPlusOffsetX");oy=tag.getDouble("RailxOmiyaPlusHeight");}
                if(RailTemplate.isStrut(state.getBlock()))tags.put(local,tag);
                if(RailPWConfig.isCantilever(state))pawData.put(local,RailPWConfig.sanitize(tag));
            }
            var seed=new RailRequest.Seed(local.getX(),local.getY(),local.getZ(),state,ox,oy);
            RailStructures.validateSeed(seed);seeds.add(seed);
        });
        Set<RailTemplate.Strut> edges=new LinkedHashSet<>();
        for(var entry:tags.entrySet()) {
            var connections=entry.getValue().getList("Connections",10);
            require(!connections.isEmpty()&&connections.size()<=128,"pole strut 缺少连接数据，请完整复制连接两端");
            for(var value:connections) {
                var tag=(CompoundTag)value;var from=entry.getKey();var to=from.offset(tag.getInt("X"),tag.getInt("Y"),tag.getInt("Z"));
                require(tags.containsKey(to),"pole strut 有连接伸出剪贴板，请把两端和横梁全部选入模板");
                var reverse=tags.get(to).getList("Connections",10);
                require(reverse.stream().anyMatch(v->{var t=(CompoundTag)v;return to.offset(t.getInt("X"),t.getInt("Y"),t.getInt("Z")).equals(from);}),"pole strut 两端连接数据不完整，请重新复制");
                edges.add(new RailTemplate.Strut(from,to));
            }
        }
        String name=clipboard.name();if(name==null||name.isBlank())name="剪贴板模板";
        return new RailTemplate(name.substring(0,Math.min(128,name.length())),seeds,w,d,List.copyOf(edges),pawData,h);
    }
    private static int dimension(int min,int max){long size=(long)max-min+1;require(size>0&&size<=Integer.MAX_VALUE,"模板尺寸超出坐标表示范围");return (int)size;}
}
