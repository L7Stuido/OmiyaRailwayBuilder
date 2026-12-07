package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.ConnectedLoftMod;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Show the surveyed structures at their real coordinates even outside the Axiom editor. */
@EventBusSubscriber(modid=ConnectedLoftMod.ID,value=Dist.CLIENT)
public final class RailScenePreview {
    @SubscribeEvent
    public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES)return;
        var mc=Minecraft.getInstance();
        if(!(mc.screen instanceof RailMapScreen map))return;
        var scene=map.sceneSnapshot();if(scene==null)return;
        var stack=event.getPoseStack();var camera=event.getCamera().getPosition();
        var buffers=mc.renderBuffers().bufferSource();var lines=buffers.getBuffer(RenderType.lines());
        stack.pushPose();
        try{
            stack.translate(-camera.x,-camera.y,-camera.z);
            scene.layers().forEach((color,segments)->{
                for(var segment:segments)line(lines,stack,segment.from(),segment.to(),color);
            });
        }finally{stack.popPose();buffers.endBatch(RenderType.lines());}
    }
    private static void line(VertexConsumer lines,PoseStack stack,Vec3 a,Vec3 b,int color){
        if(a==null||b==null)return;
        var d=b.subtract(a).normalize();var matrix=stack.last();
        for(var v:new Vec3[]{a,b})lines.addVertex(matrix,(float)v.x,(float)v.y,(float)v.z).setColor(color).setNormal(matrix,(float)d.x,(float)d.y,(float)d.z);
    }
}
