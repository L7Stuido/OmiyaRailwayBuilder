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
        var plan=map.scenePlan();if(plan==null)return;
        var stack=event.getPoseStack();var camera=event.getCamera().getPosition();
        var buffers=mc.renderBuffers().bufferSource();var lines=buffers.getBuffer(RenderType.lines());
        stack.pushPose();
        try{
            stack.translate(-camera.x,-camera.y,-camera.z);
            for(var e:plan.blocks.entrySet()){
                var p=e.getKey();if(camera.distanceToSqr(p.getCenter())>256*256)continue;
                var pose=plan.poses.get(p);var v=pose==null?p.getCenter():Vec3.atLowerCornerOf(p).add(pose.point(new Vec3(.5,.5,.5)));
                boolean stretch=plan.stretchPreview.contains(p);
                LevelRenderer.renderLineBox(stack,lines,v.x-.46,v.y-.46,v.z-.46,v.x+.46,v.y+.46,v.z+.46,stretch?.25f:.4f,stretch?1:.85f,stretch?.45f:1,1);
            }
            for(var w:plan.wires)line(lines,stack,w.from().getBottomCenter(),w.to().getBottomCenter());
            for(var w:plan.pwWires)line(lines,stack,plan.pwPosition(w.from(),w.port(),false),plan.pwPosition(w.to(),w.toPort(),false));
            for(var w:plan.terminalWires)line(lines,stack,plan.terminalPosition(w.from(),w.fromId()),plan.terminalPosition(w.to(),w.toId()));
        }finally{stack.popPose();buffers.endBatch(RenderType.lines());}
    }
    private static void line(VertexConsumer lines,PoseStack stack,Vec3 a,Vec3 b){
        if(a==null||b==null)return;
        var d=b.subtract(a).normalize();var matrix=stack.last();
        for(var v:new Vec3[]{a,b})lines.addVertex(matrix,(float)v.x,(float)v.y,(float)v.z).setColor(255,205,74,255).setNormal(matrix,(float)d.x,(float)d.y,(float)d.z);
    }
}
