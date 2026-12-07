package cn.axiomroads.loft.rail;

import com.cake.struts.content.block.StrutBlock;
import com.cake.struts.content.block.StrutBlockEntity;
import com.cake.struts.content.block.StrutBlockItem;
import com.cake.struts.content.connection.GirderConnectionNode;
import com.cake.struts.content.structure.BlockyStrutLineGeometry;
import com.cake.struts.content.structure.ConnectionKey;
import com.cake.struts.content.structure.GirderStrutStructureShapes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Loaded only when a template uses CEE's optional Struts integration. */
final class RailStruts {
    static void addPlan(RailPlan p,BlockPos from,BlockState a,BlockPos to,BlockState b) {
        var af=a.getValue(StrutBlock.FACING);var bf=b.getValue(StrutBlock.FACING);
        if(!StrutBlockItem.isValidConnection(null,from,af,to,bf)) {
            p.issue(from,"pole strut 的跨度、方向或三轴斜连不符合原模组规则，请调整门架或线路");return;
        }
        p.struts.add(new RailPlan.Strut(from,af,to,bf));
    }
    private static BlockPos[] positions(RailPlan.Strut edge) {
        // ConcretePoleStrutBlock's native model: 8 x 8 pixels, 4 pixel voxel resolution.
        return new BlockyStrutLineGeometry(edge.from(),edge.fromFacing(),edge.to(),edge.toFacing(),8,8,4).getPositions();
    }
    static void planFootprint(RailPlan p) {
        for(var edge:p.struts)for(var pos:positions(edge)) {
            p.strutFootprint.add(pos.immutable());
            if(p.nodes.containsKey(pos)||p.holders.contains(pos)||p.pwNodes.containsKey(pos))p.issue(pos,"pole strut 门架横梁与轨道或接线节点重叠");
        }
        require(p.strutFootprint.size()<=131072,"门架横梁范围超限，请分段建设");
    }
    static void captureWorld(ServerLevel level,RailSnapshot snapshot) {
        Set<ConnectionKey> edges=new LinkedHashSet<>();
        for(var pos:snapshot.footprint) {
            edges.addAll(GirderStrutStructureShapes.getConnectionsAt(level,pos));
            if(level.getBlockEntity(pos) instanceof StrutBlockEntity be)for(var edge:be.getConnectionsCopy())edges.add(new ConnectionKey(pos,edge.absoluteFrom(pos)));
        }
        Set<BlockPos> anchors=new LinkedHashSet<>();
        for(var edge:edges) {
            anchors.add(edge.a());anchors.add(edge.b());
            var a=level.getBlockState(edge.a());var b=level.getBlockState(edge.b());
            if(a.getBlock() instanceof StrutBlock&&b.getBlock() instanceof StrutBlock)for(var pos:positions(new RailPlan.Strut(edge.a(),a.getValue(StrutBlock.FACING),edge.b(),b.getValue(StrutBlock.FACING))))snapshot.capture(level,pos);
        }
        for(var pos:anchors)snapshot.capture(level,pos);
        snapshot.detachStruts=()->{
            for(var pos:anchors)if(level.getBlockEntity(pos) instanceof StrutBlockEntity be) {
                var tag=be.saveWithoutMetadata(level.registryAccess());var kept=new net.minecraft.nbt.ListTag();
                for(var item:tag.getList("Connections",10)){var t=(net.minecraft.nbt.CompoundTag)item;var peer=pos.offset(t.getInt("X"),t.getInt("Y"),t.getInt("Z"));if(!edges.contains(new ConnectionKey(pos,peer)))kept.add(t.copy());}
                if(kept.isEmpty()){RailSnapshot.replace(level,pos,Blocks.AIR.defaultBlockState());continue;}
                tag.put("Connections",kept);be.setRemoved();be.clearRemoved();be.loadWithComponents(tag,level.registryAccess());be.onLoad();be.setChanged();
            }
            for(var edge:edges)GirderStrutStructureShapes.unregisterConnection(level,edge.a(),edge.b());
        };
    }
    static void checkEmpty(ServerLevel level,Collection<BlockPos> footprint) {
        for(var pos:footprint)require(!GirderStrutStructureShapes.hasPositionData(level,pos),"目标位置已有 strut 横梁连接："+pos.toShortString());
    }
    static void apply(ServerLevel level,RailPlan p) {
        for(var pos:p.strutNodes)RailSnapshot.replace(level,pos,p.blocks.get(pos));
        for(var edge:p.struts) {
            for(var pos:List.of(edge.from(),edge.to()))require(level.getBlockEntity(pos) instanceof StrutBlockEntity,"pole strut 锚点实体未生成："+pos.toShortString()+"，当前位置为 "+net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()));
            ((StrutBlockEntity)level.getBlockEntity(edge.from())).addConnection(edge.to(),edge.toFacing());
            ((StrutBlockEntity)level.getBlockEntity(edge.to())).addConnection(edge.from(),edge.fromFacing());
        }
    }
    static void check(ServerLevel level,RailPlan p) {
        Map<BlockPos,Set<GirderConnectionNode>> expected=new HashMap<>();
        Map<BlockPos,Set<ConnectionKey>> shapes=new HashMap<>();
        for(var e:p.struts) {
            expected.computeIfAbsent(e.from(),k->new HashSet<>()).add(GirderConnectionNode.fromAbsolute(e.from(),e.to(),e.toFacing()));
            expected.computeIfAbsent(e.to(),k->new HashSet<>()).add(GirderConnectionNode.fromAbsolute(e.to(),e.from(),e.fromFacing()));
            for(var pos:positions(e))shapes.computeIfAbsent(pos,k->new HashSet<>()).add(new ConnectionKey(e.from(),e.to()));
        }
        for(var pos:p.strutNodes) {
            require(level.getBlockEntity(pos) instanceof StrutBlockEntity,"pole strut 锚点已变化");
            require(((StrutBlockEntity)level.getBlockEntity(pos)).getConnectionsCopy().equals(expected.get(pos)),"pole strut 已被修改或连入外部门架");
        }
        for(var entry:shapes.entrySet()) {
            var actual=GirderStrutStructureShapes.getConnectionsAt(level,entry.getKey());
            require(actual.equals(entry.getValue()),"pole strut 横梁已被修改或与外部门架重叠："+entry.getKey().toShortString()+"，预期 "+entry.getValue()+"，实际 "+actual);
        }
    }
    static void remove(ServerLevel level,RailPlan p) {
        // Removing an individual final edge drops its anchor. Remove owned anchors without drops instead.
        for(var pos:p.strutNodes)if(level.getBlockEntity(pos) instanceof StrutBlockEntity)level.setBlock(pos,Blocks.AIR.defaultBlockState(),2|16);
        for(var e:p.struts)GirderStrutStructureShapes.unregisterConnection(level,e.from(),e.to());
    }
}
