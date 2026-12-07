package cn.axiomroads.loft.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import cn.axiomroads.loft.rail.RailPoseSpace;
import net.minecraft.world.level.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.*;

@Mixin(BlockGetter.class)
interface PoseRayMixin {
    @Inject(method="clipWithInteractionOverride",at=@At("RETURN"),cancellable=true)
    private void loft$deferOverhang(Vec3 from,Vec3 to,BlockPos host,net.minecraft.world.phys.shapes.VoxelShape shape,net.minecraft.world.level.block.state.BlockState state,CallbackInfoReturnable<BlockHitResult> result){
        var hit=result.getReturnValue();
        if(hit!=null&&state.getBlock() instanceof cn.axiomroads.loft.rail.RailPoseStore.Rotatable
                &&this instanceof Level level&&cn.axiomroads.loft.rail.RailPoseStore.get(level,host)!=null
                &&!new AABB(host).inflate(1e-7).contains(hit.getLocation()))result.setReturnValue(null);
    }
    @Inject(method="clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;",at=@At("RETURN"),cancellable=true)
    private void loft$clip(ClipContext context,CallbackInfoReturnable<BlockHitResult> result){
        if(this instanceof Level level)result.setReturnValue(RailPoseSpace.clip(level,context,result.getReturnValue()));
    }
}
