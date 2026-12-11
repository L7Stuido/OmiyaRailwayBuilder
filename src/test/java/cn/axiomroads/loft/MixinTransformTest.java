package cn.axiomroads.loft;

import cn.axiomroads.loft.harness.TestMixinService;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.service.MixinService;
import java.nio.file.*;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

class MixinTransformTest {
    @Test void mixinActuallyTransformsMappedPathToolAndProducesValidStacks() throws Exception {
        MixinBootstrap.init();
        MixinEnvironment environment=MixinEnvironment.getDefaultEnvironment();
        environment.setSide(MixinEnvironment.Side.CLIENT);
        environment.setOption(MixinEnvironment.Option.DEBUG_INJECTORS,true);
        Mixins.addConfiguration("axiom_connected_loft.mixins.json");
        var service=(TestMixinService)MixinService.getService();
        var transformer=service.transformer();
        String name="com.moulberry.axiom.tools.path.PathTool";
        try(var jar=new JarFile(System.getProperty("axiom.mappedJar"))) {
            byte[] input=jar.getInputStream(jar.getJarEntry(name.replace('.','/')+".class")).readAllBytes();
            byte[] output=transformer.transformClass(environment,name,input);
            assertNotEquals(input.length,output.length,"Mixin was not applied");
            ClassNode node=new ClassNode();new ClassReader(output).accept(node,0);
            assertTrue(node.fields.stream().anyMatch(f->f.name.contains("acl$enabled")));
            int redirected=0, foundation=0, railPaste=0, railRender=0, railEnter=0, pathReset=0;
            for(MethodNode method:node.methods) {
                if((method.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))==0)
                    new Analyzer<>(new BasicVerifier()).analyze(node.name,method);
                if(method.name.equals("recalculate"))for(var instruction:method.instructions)
                    if(instruction instanceof MethodInsnNode call) {
                        assertFalse(call.owner.endsWith("/PathRasterizer")&&(call.name.equals("rasterize")||call.name.equals("finish")),
                            "Original callsite escaped the dispatch hook");
                        if(call.name.contains("acl$rasterize"))redirected++;
                    }
                if(method.name.equals("lambda$pastePath$1"))for(var instruction:method.instructions)
                    if(instruction instanceof MethodInsnNode call && call.name.contains("acl$foundation")) {
                        foundation++;
                        assertInstanceOf(VarInsnNode.class,call.getPrevious());
                        assertEquals(8,((VarInsnNode)call.getPrevious()).var,"Fill input must be surface block, not full-block argument");
                        assertInstanceOf(VarInsnNode.class,call.getNext());
                        assertEquals(Opcodes.ASTORE,call.getNext().getOpcode());
                        assertEquals(8,((VarInsnNode)call.getNext()).var);
                    }
                for(var instruction:method.instructions)if(instruction instanceof MethodInsnNode call) {
                    if(method.name.equals("callAction")&&call.name.contains("acl$submitWithoutClearing"))railEnter++;
                    if(method.name.equals("pastePath")&&call.name.contains("acl$pasteRail"))railPaste++;
                    if(method.name.equals("render")&&call.name.contains("acl$renderRail"))railRender++;
                    if(method.name.equals("reset")&&call.name.contains("acl$clearPathPreview"))pathReset++;
                }
            }
            assertTrue(redirected>=5);
            assertEquals(1,foundation,"Extend to Ground hook was not applied");
            assertEquals(1,railPaste,"Railway submission hook was not applied");
            assertEquals(1,railEnter,"Enter must return before Axiom clears curve points");
            assertEquals(1,railRender,"Native railway preview hook was not applied");
            assertEquals(1,pathReset,"Path reset must also clear extrusion and railway preview");

            String editor="com.moulberry.axiom.editor.EditorUI";
            byte[] editorInput=jar.getInputStream(jar.getJarEntry(editor.replace('.','/')+".class")).readAllBytes();
            ClassNode editorNode=new ClassNode();new ClassReader(transformer.transformClass(environment,editor,editorInput)).accept(editorNode,0);
            int shortcuts=0;
            for(MethodNode method:editorNode.methods) {
                if((method.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))==0)
                    new Analyzer<>(new BasicVerifier()).analyze(editorNode.name,method);
                for(var instruction:method.instructions)if(instruction instanceof MethodInsnNode call
                    &&method.name.equals("drawOverlayInternal")&&call.name.contains("acl$clearPenPath")) {
                    shortcuts++;
                    assertInstanceOf(VarInsnNode.class,call.getNext());
                    assertEquals(Opcodes.ASTORE,call.getNext().getOpcode(),"Shortcut must return Axiom's used-key set");
                }
            }
            assertEquals(1,shortcuts,"Alt+D must hook Axiom's guarded keybind dispatch exactly once");
            assertTrue(editorNode.methods.stream().filter(m->m.name.equals("isActiveInternal")).flatMap(m->java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false)).anyMatch(i->i instanceof MethodInsnNode c&&c.name.contains("acl$mapOwnsInput")),"Map screen must own input instead of Axiom's background tools");
            for(String target:new String[]{"com.moulberry.axiom.editor.windows.MainMenuBar","net.minecraft.client.renderer.GameRenderer","net.minecraft.client.Camera"}) {
                try(var stream=service.getResourceAsStream(target.replace('.','/')+".class")) {
                    assertNotNull(stream);var transformed=new ClassNode();new ClassReader(transformer.transformClass(environment,target,stream.readAllBytes())).accept(transformed,0);
                    int hooks=0;String method=target.endsWith("MainMenuBar")?"render":"renderLevel",hook=target.endsWith("MainMenuBar")?"acl$mapButton":"acl$mapOnly";
                    if(target.endsWith(".Camera")){method="setup";hook="acl$frameSelectedSpan";}
                    for(var m:transformed.methods){if((m.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))==0)new Analyzer<>(new BasicVerifier()).analyze(transformed.name,m);if(m.name.equals(method))for(var i:m.instructions)if(i instanceof MethodInsnNode c&&c.name.contains(hook))hooks++;}
                    assertEquals(1,hooks,"Map button/render hook missing or duplicated in "+target);
                }
            }
        }
    }
}
