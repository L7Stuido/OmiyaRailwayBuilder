package cn.axiomroads.loft;

import cn.axiomroads.loft.core.RoadPlan;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.util.*;

/** Optional KRoads integration; no link-time dependency on the road mod. */
public final class RoadBlocks {
    private RoadBlocks() {}
    public static Map<RoadPlan.Tile,BlockState> resolve(Collection<RoadPlan.Tile> tiles) {
        Map<RoadPlan.Tile,BlockState> result=new HashMap<>();
        if(!tiles.isEmpty())require("k_roads:af_00");
        for(var tile:new HashSet<>(tiles)) {
            BlockState state=require(tile.blockId());
            if(state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
                state=state.setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.valueOf(tile.facing().name()));
            else if(tile.kind()!=RoadPlan.Kind.ASPHALT)
                throw new IllegalStateException("Road block has no horizontal facing: "+tile.blockId());
            result.put(tile,state);
        }
        return result;
    }
    private static BlockState require(String name) {
        var id=ResourceLocation.parse(name);
        if(!BuiltInRegistries.BLOCK.containsKey(id))
            throw new IllegalStateException("Missing road block: "+name+" (install KRoads or disable road replacement)");
        return BuiltInRegistries.BLOCK.get(id).defaultBlockState();
    }
    /** Axiom Extend to Ground uses full asphalt under road surfaces. */
    public static BlockState foundation(BlockState surface) {
        var id=BuiltInRegistries.BLOCK.getKey(surface.getBlock());
        if(!id.getNamespace().equals("k_roads"))return surface;
        for(var kind:RoadPlan.Kind.values())for(boolean half:new boolean[]{false,true})
            if(id.toString().equals(kind.blockId(false,half)) || id.toString().equals(kind.blockId(true,half)))
                return require("k_roads:af_00");
        return surface;
    }
}
