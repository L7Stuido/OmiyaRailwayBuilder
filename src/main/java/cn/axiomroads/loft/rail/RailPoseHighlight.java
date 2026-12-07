package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.ConnectedLoftMod;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import de.mrjulsen.paw.block.abstractions.IRotatableBlock;
import de.mrjulsen.paw.blockentity.CantileverBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import org.joml.*;

@EventBusSubscriber(modid=ConnectedLoftMod.ID,value=Dist.CLIENT)
public final class RailPoseHighlight {
    @SubscribeEvent
    public static void highlight(RenderHighlightEvent.Block event){
        var level=Minecraft.getInstance().level;
        var host=event.getTarget().getBlockPos();
        var pose=RailPoseStore.get(level,host);
        if(pose==null)return;
        PWOutline.draw(event,pose);
    }
    // Keep the optional native geometry off the event subscriber's class-loading path.
    private static final class PWOutline {
        private static void draw(RenderHighlightEvent.Block event,RailPose pose){
            var level=Minecraft.getInstance().level;var host=event.getTarget().getBlockPos();
            var state=level.getBlockState(host);
            if(!(state.getBlock() instanceof IRotatableBlock block))return;
            var camera=event.getCamera().getPosition();
            var stack=event.getPoseStack();
            var lines=event.getMultiBufferSource().getBuffer(RenderType.lines());
            if(level.getBlockEntity(host) instanceof CantileverBlockEntity arm&&!arm.getSubCantileverSettings().isEmpty()){
                for(int i=0;i<arm.getSubCantileverSettings().size();i++){
                    var tube=arm.getCantileverInteractionShape(i);
                    drawTube(stack,lines,camera,tube.stayTubeRoot(),tube.front());
                    drawTube(stack,lines,camera,tube.bracketTubeRoot(),tube.front());
                }
                event.setCanceled(true);return;
            }
            stack.pushPose();
            stack.translate(host.getX()-camera.x,host.getY()-camera.y,host.getZ()-camera.z);
            stack.translate(.5+pose.dx(),pose.dy(),.5+pose.dz());
            stack.mulPose(Axis.YP.rotation((float)pose.radians()));
            stack.translate(-.5,0,-.5);
            var pivot=block.rotatedPivotPoint(state);var offset=block.getOffset(state);
            stack.translate(pivot.x+offset.x,0,pivot.y+offset.y);
            stack.mulPose(Axis.YP.rotationDegrees(block.getRelativeYRotation(state)));
            stack.translate(-pivot.x,0,-pivot.y);
            var matrix=stack.last();
            block.getBaseShape(state,level,host,CollisionContext.of(event.getCamera().getEntity())).forAllEdges((x,y,z,u,v,w)->{
                var normal=new Vector3f((float)(u-x),(float)(v-y),(float)(w-z)).normalize();
                lines.addVertex(matrix,(float)x,(float)y,(float)z).setColor(0,0,0,102).setNormal(matrix,normal.x,normal.y,normal.z);
                lines.addVertex(matrix,(float)u,(float)v,(float)w).setColor(0,0,0,102).setNormal(matrix,normal.x,normal.y,normal.z);
            });
            stack.popPose();
            event.setCanceled(true);
        }
        private static void drawTube(PoseStack stack,VertexConsumer lines,Vec3 camera,Vector3f root,Vector3f front){
            var start=RailPWPicking.point(root);
            var axis=RailPWPicking.point(front).subtract(start).toVector3f();float length=axis.length();if(length<1e-6)return;
            stack.pushPose();stack.translate(start.x-camera.x,start.y-camera.y,start.z-camera.z);
            stack.mulPose(new Quaternionf().rotationTo(new Vector3f(0,0,1),axis.div(length)));
            float r=RailPWPicking.RADIUS;
            LevelRenderer.renderLineBox(stack,lines,-r,-r,0,r,r,length,0,0,0,.4f);
            stack.popPose();
        }
    }
}
