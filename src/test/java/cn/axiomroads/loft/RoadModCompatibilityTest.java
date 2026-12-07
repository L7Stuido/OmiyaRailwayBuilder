package cn.axiomroads.loft;

import cn.axiomroads.loft.core.RoadPlan;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

/** Verify the actual supplied mod, without loading Minecraft or depending on decompiled copies. */
class RoadModCompatibilityTest {
    private static ClassNode read(JarFile jar,String path) throws IOException {
        var entry=jar.getJarEntry(path);assertNotNull(entry,path);
        var node=new ClassNode();try(var stream=jar.getInputStream(entry)){new ClassReader(stream).accept(node,0);}return node;
    }
    @Test void everyMappedIdIsRegisteredHasFourFacingsAndHalfCollisionIsEightPixels() throws Exception {
        try(var jar=new JarFile(System.getProperty("roads.jar"))) {
            ClassNode registry=read(jar,"net/mcreator/kroads/init/KRoadsModBlocks.class");
            Set<String> registered=new HashSet<>();
            for(var m:registry.methods)for(var insn:m.instructions)if(insn instanceof LdcInsnNode ldc && ldc.cst instanceof String s)registered.add(s);
            Set<String> checked=new HashSet<>();
            for(var kind:RoadPlan.Kind.values())for(boolean half:new boolean[]{false,true})for(boolean turn:new boolean[]{false,true}) {
                String name=kind.blockId(turn,half).split(":")[1];if(!checked.add(name))continue;
                assertTrue(registered.contains(name),name+" is not registered");
                var entry=jar.getJarEntry("assets/k_roads/blockstates/"+name+".json");assertNotNull(entry,name);
                JsonObject variants;
                try(var reader=new InputStreamReader(jar.getInputStream(entry),StandardCharsets.UTF_8)) {
                    variants=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("variants");
                }
                if(name.equals("af_00"))assertTrue(variants.has(""));
                else for(var facing:RoadPlan.Facing.values())assertTrue(variants.has("facing="+facing.property()),name);
                String className=name.replace("_","").toUpperCase(Locale.ROOT)+"Block";
                ClassNode block=read(jar,"net/mcreator/kroads/block/"+className+".class");
                assertEquals("net/minecraft/world/level/block/Block",block.superName,"KRoads halves are not vanilla SlabBlock");
                assertEquals(!name.equals("af_00"),block.fields.stream().anyMatch(f->f.name.equals("FACING")),name);
                if(half) {
                    var shape=block.methods.stream().filter(m->m.name.equals("getShape")).findFirst().orElseThrow();
                    boolean eight=false;
                    for(var insn:shape.instructions)if(insn instanceof LdcInsnNode ldc && Double.valueOf(8).equals(ldc.cst))eight=true;
                    assertTrue(eight,name+" must have 8/16 height collision");
                }
            }
            assertEquals(14,checked.size());
        }
    }
}
