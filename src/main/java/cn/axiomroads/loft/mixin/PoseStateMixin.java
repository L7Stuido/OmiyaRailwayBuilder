package cn.axiomroads.loft.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import cn.axiomroads.loft.rail.RailPoseStore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.shapes.*;

@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class PoseStateMixin {
    @Inject(method="getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",at=@At("HEAD"),cancellable=true)
    private void loft$cachedCollision(BlockGetter view,BlockPos pos,CallbackInfoReturnable<VoxelShape> result){
        var state=(BlockState)(Object)this;
        if(state.getBlock() instanceof RailPoseStore.Rotatable&&view!=EmptyBlockGetter.INSTANCE&&RailPoseStore.get(view,pos)!=null)result.setReturnValue(state.getCollisionShape(view,pos,CollisionContext.empty()));
    }
}
