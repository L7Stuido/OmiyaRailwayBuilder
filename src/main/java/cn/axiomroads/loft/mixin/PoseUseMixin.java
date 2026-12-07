package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailPoseStore;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.core.*;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Attribute an out-of-cell click to the physical cell only after picking the same surface server-side. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class PoseUseMixin {
    @WrapOperation(method="handleUseItemOn",at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerPlayer;canInteractWithBlock(Lnet/minecraft/core/BlockPos;D)Z"))
    private boolean loft$physicalReach(ServerPlayer player,BlockPos host,double padding,Operation<Boolean> vanilla,
            ServerboundUseItemOnPacket packet,@Share("physicalCell") LocalRef<BlockPos> verified){
        var level=player.serverLevel();
        var location=packet.getHitResult().getLocation();
        var physical=BlockPos.containing(location);
        if(host.equals(physical)||RailPoseStore.get(level,host)==null)return vanilla.call(player,host,padding);
        var eye=player.getEyePosition();var ray=location.subtract(eye);
        if(!Double.isFinite(ray.lengthSqr())||ray.length()>player.blockInteractionRange()+1e-5||
                !level.getWorldBorder().isWithinBounds(physical)||!level.mayInteract(player,physical))return false;
        var hit=level.clip(new ClipContext(eye,location.add(ray.normalize().scale(.02)),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        if(hit.getType()!=HitResult.Type.BLOCK||!host.equals(hit.getBlockPos())||hit.getLocation().distanceToSqr(location)>.01)return false;
        verified.set(physical);
        return vanilla.call(player,physical,padding);
    }
    @WrapOperation(method="handleUseItemOn",at=@At(value="INVOKE",target="Lnet/minecraft/world/phys/Vec3;atCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 loft$physicalCenter(Vec3i host,Operation<Vec3> vanilla,@Share("physicalCell") LocalRef<BlockPos> verified){
        var cell=verified.get();return vanilla.call(cell==null?host:cell);
    }
}
