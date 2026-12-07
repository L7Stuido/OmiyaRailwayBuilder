package cn.axiomroads.loft.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import cn.axiomroads.loft.rail.RailPoseSpace;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.shapes.*;
import net.minecraft.world.phys.*;

@Mixin(CollisionGetter.class)
interface PoseCollisionMixin {
    @Inject(method="getBlockCollisions",at=@At("RETURN"),cancellable=true)
    private void loft$collisions(Entity entity,AABB bounds,CallbackInfoReturnable<Iterable<VoxelShape>> result){
        if(this instanceof Level level)result.setReturnValue(RailPoseSpace.collisions(level,entity,bounds,result.getReturnValue()));
    }
}
