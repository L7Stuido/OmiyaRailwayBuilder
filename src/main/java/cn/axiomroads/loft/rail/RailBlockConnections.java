package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

/** Resolve decorative connections after every supporting block is in place. */
final class RailBlockConnections {
    private RailBlockConnections() {}
    static boolean connects(BlockState state) {
        var block=state.getBlock();
        return block instanceof CrossCollisionBlock||block instanceof WallBlock||block instanceof StairBlock||block instanceof FenceGateBlock;
    }
    static Set<BlockPos> candidates(RailPlan plan) {
        var positions=new LinkedHashSet<BlockPos>();
        for(var e:plan.blocks.entrySet())if(connects(e.getValue())) {
            positions.add(e.getKey());for(var d:Direction.values())positions.add(e.getKey().relative(d));
        }
        return positions;
    }
    static Set<BlockPos> affected(ServerLevel level,RailPlan plan) {
        var positions=candidates(plan);
        positions.removeIf(p->!level.hasChunkAt(p)||!connects(plan.blocks.getOrDefault(p,level.getBlockState(p))));
        return positions;
    }
    static void finish(ServerLevel level,RailPlan plan) {
        var positions=affected(level,plan);
        // Two passes also settle neighbouring walls' post/side heights and stair corners.
        for(int pass=0;pass<2;pass++)for(var pos:positions) {
            var before=level.getBlockState(pos);
            if(!connects(before))continue;
            var after=Block.updateFromNeighbourShapes(before,level,pos);
            if(after.getBlock()==before.getBlock()&&!after.equals(before))level.setBlock(pos,after,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        }
    }
}
