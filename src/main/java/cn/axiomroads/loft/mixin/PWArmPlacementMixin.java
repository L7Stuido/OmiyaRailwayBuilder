package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailPoseStore;
import com.llamalad7.mixinextras.sugar.Local;
import de.mrjulsen.paw.item.CantileverBlockItem;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
abstract class PWArmPlacementMixin {
    // P&W can redirect a placement on a diagonal support. Use the actual placed block position.
    @Inject(method="place",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/BlockItem;updateCustomBlockEntityTag(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private void loft$attachArm(BlockPlaceContext context,CallbackInfoReturnable<InteractionResult> result,@Local BlockPos placed){
        if(!((Object)this instanceof CantileverBlockItem<?>)||!(context.getLevel() instanceof ServerLevel level)
            ||context.replacingClickedOnBlock())return;
        var support=context.getClickedPos().relative(context.getClickedFace().getOpposite());
        RailPoseStore.attachArm(level,support,placed);
    }
}
