package cn.axiomroads.loft.rail;

import com.simibubi.create.content.trains.track.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

/** Loaded chunks supersede saved data, including when a track was removed. */
record RailTrackView(Level world, Map<BlockPos,Track> remote) {
    record Track(BlockPos pos, BlockState state, Map<BlockPos,BezierConnection> links) {}

    RailTrackView(Level world){this(world,Map.of());}

    // ClientLevel.hasChunk always returns true, including for absent chunks.
    boolean loaded(BlockPos pos){
        return world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null;
    }

    BlockState getBlockState(BlockPos pos){
        if(loaded(pos))return world.getBlockState(pos);
        var track=remote.get(pos);
        return track==null?Blocks.AIR.defaultBlockState():track.state();
    }

    boolean track(BlockPos pos){return getBlockState(pos).getBlock() instanceof ITrackBlock;}

    Map<BlockPos,BezierConnection> connections(BlockPos pos){
        if(loaded(pos))
            return world.getBlockEntity(pos) instanceof TrackBlockEntity node?node.getConnections():Map.of();
        var track=remote.get(pos);
        return track==null?Map.of():track.links();
    }
}
