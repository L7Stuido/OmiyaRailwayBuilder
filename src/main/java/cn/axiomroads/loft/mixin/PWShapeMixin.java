package cn.axiomroads.loft.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import cn.axiomroads.loft.rail.RailPoseStore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.shapes.*;

@Pseudo
@Mixin(targets="de.mrjulsen.paw.block.abstractions.AbstractRotatableBlock",remap=false)
abstract class PWShapeMixin implements RailPoseStore.Rotatable {
    @Inject(method="getShape",at=@At("RETURN"),cancellable=true)
    private void loft$shape(BlockState state,BlockGetter view,BlockPos pos,CollisionContext context,CallbackInfoReturnable<VoxelShape> result){
        var pose=RailPoseStore.get(view,pos);if(pose!=null)result.setReturnValue(pose.shape(result.getReturnValue()));
    }
}
