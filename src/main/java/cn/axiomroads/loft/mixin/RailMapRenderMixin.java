package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailMapScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skip only the 3D render; GUI, network, client ticks and integrated server continue. */
@Mixin(value=GameRenderer.class,remap=false)
public abstract class RailMapRenderMixin {
    @Inject(method="renderLevel",at=@At("HEAD"),cancellable=true)
    private void acl$mapOnly(net.minecraft.client.DeltaTracker tracker,CallbackInfo ci) {
        if(Minecraft.getInstance().screen instanceof RailMapScreen map&&!map.showsWorld())ci.cancel();
    }
}
