package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailMapScreen;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Camera.class,remap=false)
public abstract class RailSpanCameraMixin {
    @Shadow protected abstract void setPosition(double x,double y,double z);
    @Shadow protected abstract void setRotation(float yaw,float pitch,float roll);

    @Inject(method="setup",at=@At("RETURN"))
    private void acl$frameSelectedSpan(BlockGetter level,Entity viewer,boolean detached,boolean mirrored,float partial,CallbackInfo ci){
        var mc=Minecraft.getInstance();
        if(!(mc.screen instanceof RailMapScreen map)||mc.gameRenderer.getMainCamera()!=(Object)this)return;
        var orbit=map.spanCamera();
        if(orbit==null)return;
        var window=mc.getWindow();
        var eye=orbit.eye(mc.options.fov().get(),(double)Math.max(1,window.getWidth())/Math.max(1,window.getHeight()));
        setRotation(orbit.yaw(),orbit.pitch(),0);
        setPosition(eye.x(),eye.y(),eye.z());
    }
}
