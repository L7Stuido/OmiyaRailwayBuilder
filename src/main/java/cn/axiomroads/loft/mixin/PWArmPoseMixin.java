package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.*;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets="de.mrjulsen.paw.blockentity.CantileverBlockEntity",remap=false)
abstract class PWArmPoseMixin {
    // These three additions put the two roots and the tip into world space.
    @WrapOperation(method="getCantileverInteractionShape",at=@At(value="INVOKE",target="Lorg/joml/Vector3f;add(FFF)Lorg/joml/Vector3f;"),require=3,allow=3)
    private Vector3f loft$worldPoint(Vector3f local,float x,float y,float z,Operation<Vector3f> add){
        var be=(BlockEntity)(Object)this;var host=be.getBlockPos();
        var pose=RailPoseStore.get(be.getLevel(),host);
        if(pose==null)return add.call(local,x,y,z);
        return new RailPWPicking.WorldPoint(Vec3.atLowerCornerOf(host).add(pose.point(new Vec3(local))));
    }
}
