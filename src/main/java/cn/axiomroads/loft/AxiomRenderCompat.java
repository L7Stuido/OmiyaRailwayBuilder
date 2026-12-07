package cn.axiomroads.loft;

import com.mojang.blaze3d.vertex.MeshData;
import com.moulberry.axiom.core_rendering.AxiomDrawBuffer;
import com.moulberry.axiom.core_rendering.AxiomBufferUsage;
import com.moulberry.axiom.core_rendering.AxiomRenderPipelines;
import com.moulberry.axiom.core_rendering.AxiomRenderer;

/** Shared 5.4.2/6.1.3 API: upload once for both depth passes and release GPU data. */
public final class AxiomRenderCompat {
    private AxiomRenderCompat() {}

    public static void lines(MeshData mesh, float r, float g, float b, boolean depthPass) {
        if (mesh == null) return;
        try (mesh; var buffer = new AxiomDrawBuffer(AxiomBufferUsage.STREAM_WRITE)) {
            // Native upload consumes MeshData; the outer close also covers a failed upload.
            buffer.upload(mesh);
            if (depthPass) {
                AxiomRenderer.setShaderColour(r, g, b, 1);
                AxiomRenderer.renderPipeline(AxiomRenderPipelines.LINES_WITHOUT_WRITE_DEPTH, null, buffer);
            }
            AxiomRenderer.setShaderColour(r, g, b, depthPass ? .3f : 1f);
            AxiomRenderer.renderPipeline(AxiomRenderPipelines.LINES_IGNORE_DEPTH, null, buffer);
        } finally {
            AxiomRenderer.setShaderColour(1, 1, 1, 1);
        }
    }
}
