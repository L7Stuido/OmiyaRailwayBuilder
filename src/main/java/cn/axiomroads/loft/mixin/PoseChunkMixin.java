package cn.axiomroads.loft.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import cn.axiomroads.loft.rail.RailPoseStore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

@Mixin(LevelChunk.class)
abstract class PoseChunkMixin {
    @Inject(method="setBlockState",at=@At("RETURN"))
    private void loft$replaced(BlockPos pos,BlockState state,boolean moving,CallbackInfoReturnable<BlockState> result){
        RailPoseStore.replaced((LevelChunk)(Object)this,pos,result.getReturnValue(),state);
    }
}
