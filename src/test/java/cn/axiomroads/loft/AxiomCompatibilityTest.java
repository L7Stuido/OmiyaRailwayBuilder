package cn.axiomroads.loft;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import java.nio.file.Path;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

/** Read the selected Mojang-mapped Axiom input without loading Minecraft/Axiom classes. */
class AxiomCompatibilityTest {
    @Test void targetMethodsAndCallsitesExistInUsersMappedAxiomJar() throws Exception {
        try(var jar=new JarFile(Path.of(System.getProperty("axiom.mappedJar")).toFile())) {
            var node=new ClassNode();
            new ClassReader(jar.getInputStream(jar.getJarEntry("com/moulberry/axiom/tools/path/PathTool.class"))).accept(node,0);
            for(String method:new String[]{"recalculate","displayImguiOptions","pastePath","writeSettings","loadSettings","restore"})
                assertTrue(node.methods.stream().anyMatch(m->m.name.equals(method)),method);
            int rasterize=0,finish=0,combo=0,undo=0;
            for(var method:node.methods)for(var insn:method.instructions)if(insn instanceof MethodInsnNode call) {
                if(method.name.equals("recalculate")&&call.owner.equals("com/moulberry/axiom/tools/path/PathRasterizer")) {
                    if(call.name.equals("rasterize")) {rasterize++; assertEquals("(Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;Lcom/moulberry/axiom/mask/MaskElement;Lcom/moulberry/axiom/mask/MaskContext;Lorg/joml/Vector3d;Lorg/joml/Vector3d;IFF)V",call.desc);}
                    if(call.name.equals("finish"))finish++;
                }
                if(method.name.equals("displayImguiOptions")&&call.owner.equals("com/moulberry/axiom/editor/ImGuiHelper")&&call.name.equals("combo"))combo++;
                if(method.name.equals("pastePath")&&call.owner.endsWith("/CreatePathAdditionalUndoOperation")&&call.name.equals("<init>")) {
                    undo++;assertEquals("(Ljava/util/List;Ljava/util/List;IZZIIIIZIZZ)V",call.desc);
                }
            }
            assertTrue(rasterize>=5,"All supported curve branches intercepted");assertEquals(1,finish);assertEquals(4,combo);assertEquals(1,undo);
        }
    }
}
