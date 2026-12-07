package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.*;
import de.mrjulsen.paw.block.CantileverBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClipContext.class)
abstract class ClipShapeMixin implements RailPoseSpace.OutlineQuery {
    @Shadow @Final private ClipContext.Block block;
    public boolean loft$isOutline(){return block==ClipContext.Block.OUTLINE;}
    @Inject(method="getBlockShape",at=@At("HEAD"),cancellable=true)
    private void loft$nativeArmBox(BlockState state,BlockGetter level,BlockPos host,CallbackInfoReturnable<VoxelShape> result){
        if(loft$isOutline()&&state.getBlock() instanceof CantileverBlock&&RailPoseStore.get(level,host)!=null
                &&level.getBlockEntity(host) instanceof de.mrjulsen.paw.blockentity.CantileverBlockEntity arm&&!arm.getSubCantileverSettings().isEmpty())
            result.setReturnValue(Shapes.empty()); // The pose index tests both native tubes instead.
    }
}
