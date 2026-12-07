package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailPWPicking;
import de.mrjulsen.paw.util.collision.*;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import java.util.Optional;

@Pseudo
@Mixin(targets="de.mrjulsen.paw.item.CatenaryWireItem",remap=false)
abstract class PWWirePickMixin {
    @Redirect(method="useWire",at=@At(value="INVOKE",target="Lde/mrjulsen/paw/util/collision/RaycastUtils;rayTrace(Lorg/joml/Vector3d;Lorg/joml/Vector3d;Lnet/minecraft/world/level/Level;FLde/mrjulsen/paw/util/collision/ICollisionProvider;)Ljava/util/Optional;"))
    private Optional<RaycastHitResult> loft$wirePick(Vector3d start,Vector3d end,Level level,float radius,ICollisionProvider provider){
        return RailPWPicking.wireHit(start,end,level,radius,provider);
    }
}
