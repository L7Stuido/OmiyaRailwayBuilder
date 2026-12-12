package cn.axiomroads.loft;

import cn.axiomroads.loft.harness.TestMixinService;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** No client window: inspect the exact compiled widget and installed optional API. */
class RailMapCompatibilityTest {
    @Test void remoteTracksCheckRealClientChunkPresence() throws Exception {
        var service=new TestMixinService();
        boolean cacheChecked=false;
        for(var name:new String[]{"RailTrackView","RailMapTracks"}){
            var type=service.getClassNode("cn.axiomroads.loft.rail."+name);
            for(var method:type.methods)for(var insn:method.instructions)if(insn instanceof MethodInsnNode call){
                assertFalse(call.name.equals("hasChunkAt")||call.name.equals("hasChunk"),"ClientLevel always reports chunks present");
                if(call.name.equals("getChunkNow"))cacheChecked=true;
            }
        }
        assertTrue(cacheChecked);
    }
    @Test void radiusVisibilityUsesScreenHeightAndApplyAlwaysCallsHost() throws Exception {
        var service=new TestMixinService();
        var screen=service.getClassNode("cn.axiomroads.loft.rail.RailMapScreen");
        ClassNode slider=null;
        for(var inner:screen.innerClasses)if(inner.name.startsWith(screen.name+"$")){
            var type=service.getClassNode(inner.name);
            if(type.superName.endsWith("/AbstractSliderButton")&&type.methods.stream().anyMatch(m->m.name.equals("applyValue")&&java.util.stream.StreamSupport.stream(m.instructions.spliterator(),false).anyMatch(i->i instanceof MethodInsnNode c&&c.name.equals("radius")))){slider=type;break;}
        }
        assertNotNull(slider);boolean screenHeight=false;
        for(var m:slider.methods)if(m.name.equals("<init>"))for(var i:m.instructions)if(i instanceof FieldInsnNode f&&f.getOpcode()==Opcodes.GETFIELD&&f.name.equals("height")) {
            assertEquals("cn/axiomroads/loft/rail/RailMapScreen",f.owner,"widget height hides the radius slider at every screen size");screenHeight=true;
        }
        assertTrue(screenHeight);
        var apply=screen.methods.stream().filter(m->m.name.equals("apply")).findFirst().orElseThrow();int calls=0;
        for(var i:apply.instructions)if(i instanceof MethodInsnNode c&&c.owner.equals("cn/axiomroads/loft/rail/RailMapScreen$Host")&&c.name.equals("apply"))calls++;
        assertEquals(1,calls);
        // A return cannot be skipped merely because the map's own revision matches.
        assertFalse(java.util.stream.StreamSupport.stream(apply.instructions.spliterator(),false).anyMatch(i->i instanceof FieldInsnNode f&&f.getOpcode()==Opcodes.GETFIELD&&f.name.equals("applied")));
    }
    @Test void xaeroBridgeUsesExistingSurfaceIndexAndAsynchronousLoadApi() throws Exception {
        var service=new TestMixinService();
        for(String[] target:new String[][]{
            {"xaero.map.WorldMapSession","getCurrentSession","()Lxaero/map/WorldMapSession;"},
            {"xaero.map.MapProcessor","regionDetectionExists","(III)Z"},
            {"xaero.map.MapProcessor","getLeafMapRegion","(IIIZ)Lxaero/map/region/MapRegion;"},
            {"xaero.map.file.MapSaveLoad","requestLoad","(Lxaero/map/region/MapRegion;Ljava/lang/String;Z)V"},
            {"xaero.map.region.MapBlock","getHeight","()I"},
            {"xaero.map.region.MapBlock","getTopHeight","()I"},
            {"xaero.map.region.MapTile","getWrittenCaveStart","()I"}}) {
            var node=service.getClassNode(target[0]);assertTrue(node.methods.stream().anyMatch(m->m.name.equals(target[1])&&m.desc.equals(target[2])),"Xaero API changed: "+String.join(" ",target));
        }
        var bridge=service.getClassNode("cn.axiomroads.loft.rail.RailXaeroMap");
        for(var m:bridge.methods)for(var i:m.instructions)if(i instanceof MethodInsnNode c) {
            assertFalse(c.owner.startsWith("java/io/")||c.owner.startsWith("java/nio/file/"),"bridge must use Xaero's session/index, not guess cache files");
            assertFalse(c.owner.startsWith("net/minecraft/server/"),"cache bridge must not load server chunks");
        }
    }
}
