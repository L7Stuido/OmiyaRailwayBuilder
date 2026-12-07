package cn.axiomroads.loft;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;

/** Minecraft 1.21.1 line vertices; independent of Axiom's changing Shapes.line signature. */
public final class PreviewLines {
    private PreviewLines() {}

    public static void line(VertexConsumer vertices, PoseStack.Pose pose, Vec3 from, Vec3 to) {
        double dx=to.x-from.x, dy=to.y-from.y, dz=to.z-from.z;
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if (!(length>1e-12) || !Double.isFinite(length)) return;
        float nx=(float)(dx/length), ny=(float)(dy/length), nz=(float)(dz/length);
        vertices.addVertex(pose,(float)from.x,(float)from.y,(float)from.z)
            .setColor(255,255,255,255).setNormal(pose,nx,ny,nz);
        vertices.addVertex(pose,(float)to.x,(float)to.y,(float)to.z)
            .setColor(255,255,255,255).setNormal(pose,nx,ny,nz);
    }
}
