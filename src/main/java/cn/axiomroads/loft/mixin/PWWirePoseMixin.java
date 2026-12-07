package cn.axiomroads.loft.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import cn.axiomroads.loft.rail.RailPoseStore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.*;

@Pseudo
@Mixin(targets="de.mrjulsen.paw.block.abstractions.AbstractRotatableWireConnectorBlock",remap=false)
abstract class PWWirePoseMixin {
    @Inject(method="transformWireAttachPoint",at=@At("RETURN"),cancellable=true)
    private void loft$wire(Level level,BlockPos pos,BlockState state,@Coerce Object data,int index,@Coerce Object callback,CallbackInfoReturnable<Vec3> result){
        var pose=RailPoseStore.get(level,pos);if(pose!=null)result.setReturnValue(pose.point(result.getReturnValue()));
    }
}
