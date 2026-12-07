package cn.axiomroads.loft;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks direct Axiom symbol references against the real selected dependency, including inherited members. */
class AxiomLinkageTest {
    private final Map<String,ClassNode> cache=new HashMap<>();
    private ClassNode node(ClassLoader loader,String owner) throws Exception {
        if(cache.containsKey(owner))return cache.get(owner);
        try(var in=loader.getResourceAsStream(owner+".class")) {
            assertNotNull(in,"Missing class "+owner);
            var n=new ClassNode();new ClassReader(in).accept(n,ClassReader.SKIP_CODE);cache.put(owner,n);return n;
        }
    }
    private boolean exists(ClassLoader loader,String owner,String name,String desc,boolean field,Set<String> seen) throws Exception {
        if(owner==null||!seen.add(owner))return false;
        var n=node(loader,owner);
        if(field?n.fields.stream().anyMatch(f->f.name.equals(name)&&f.desc.equals(desc)):
                 n.methods.stream().anyMatch(m->m.name.equals(name)&&m.desc.equals(desc)))return true;
        if(name.equals("<init>"))return false;
        if(exists(loader,n.superName,name,desc,field,seen))return true;
        for(String parent:n.interfaces)if(exists(loader,parent,name,desc,field,seen))return true;
        return false;
    }
    private void check(ClassLoader loader,String owner,String name,String desc,boolean field,String caller) throws Exception {
        if(!owner.startsWith("com/moulberry/axiom/"))return;
        assertTrue(exists(loader,owner,name,desc,field,new HashSet<>()),caller+" references missing "+owner+"."+name+desc);
    }
    @Test void everyDirectAxiomMemberReferenceLinks() throws Exception {
        var urls=new ArrayList<URL>();
        for(String line:Files.readAllLines(Path.of(System.getProperty("loft.compilePathFile"))))urls.add(Path.of(line).toUri().toURL());
        try(var loader=new URLClassLoader(urls.toArray(URL[]::new),ClassLoader.getPlatformClassLoader());
            var paths=Files.walk(Path.of(System.getProperty("loft.mainClasses")))) {
            int calls=0;
            for(var path:paths.filter(p->p.toString().endsWith(".class")).toList()) {
                var n=new ClassNode();new ClassReader(Files.readAllBytes(path)).accept(n,0);
                for(var method:n.methods)for(var insn:method.instructions) {
                    if(insn instanceof MethodInsnNode c) {check(loader,c.owner,c.name,c.desc,false,n.name);if(c.owner.startsWith("com/moulberry/axiom/"))calls++;}
                    if(insn instanceof FieldInsnNode c)check(loader,c.owner,c.name,c.desc,true,n.name);
                    if(insn instanceof InvokeDynamicInsnNode c)for(Object arg:c.bsmArgs)if(arg instanceof Handle h)
                        check(loader,h.getOwner(),h.getName(),h.getDesc(),h.getTag()<=Opcodes.H_PUTSTATIC,n.name);
                }
            }
            assertTrue(calls>30,"Expected substantial real Axiom coverage");
        }
    }
    @Test void selectedMaskGenerationHasCompletePublicContract() throws Exception {
        try(var loader=new URLClassLoader(new URL[]{Path.of(System.getProperty("axiom.mappedJar")).toUri().toURL()},null)) {
            var context=node(loader,"com/moulberry/axiom/mask/MaskContext");
            var mask=node(loader,"com/moulberry/axiom/mask/MaskElement");
            boolean modern=context.methods.stream().anyMatch(m->m.name.equals("setPosition")&&m.desc.equals("(III)V"));
            assertTrue(context.methods.stream().anyMatch(m->(m.access&Opcodes.ACC_PUBLIC)!=0 &&
                (modern?m.name.equals("setPosition")&&m.desc.equals("(III)V"):
                        m.name.equals("reset")&&m.desc.equals("()Lcom/moulberry/axiom/mask/MaskContext;"))));
            String descriptor=modern?"(Lcom/moulberry/axiom/mask/MaskContext;)Z":"(Lcom/moulberry/axiom/mask/MaskContext;III)Z";
            assertTrue(mask.methods.stream().anyMatch(m->m.name.equals("test")&&m.desc.equals(descriptor)&&(m.access&Opcodes.ACC_PUBLIC)!=0));
        }
    }

    @Test void loaderVersionRangeAcceptsOnlyTheTwoVerifiedAxiomVersions() throws Exception {
        String metadata;
        try(var in=getClass().getClassLoader().getResourceAsStream("META-INF/neoforge.mods.toml")) {
            assertNotNull(in);metadata=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        var match=java.util.regex.Pattern.compile("modId=\"axiom\"\\s+type=\"required\"\\s+versionRange=\"([^\"]+)\"").matcher(metadata);
        assertTrue(match.find());
        var urls=new ArrayList<URL>();
        for(String line:Files.readAllLines(Path.of(System.getProperty("loft.compilePathFile"))))urls.add(Path.of(line).toUri().toURL());
        try(var loader=new URLClassLoader(urls.toArray(URL[]::new),ClassLoader.getPlatformClassLoader())) {
            var rangeType=loader.loadClass("org.apache.maven.artifact.versioning.VersionRange");
            var versionType=loader.loadClass("org.apache.maven.artifact.versioning.DefaultArtifactVersion");
            var range=rangeType.getMethod("createFromVersionSpec",String.class).invoke(null,match.group(1));
            var contains=rangeType.getMethod("containsVersion",loader.loadClass("org.apache.maven.artifact.versioning.ArtifactVersion"));
            for(String v:List.of("5.4.2","6.1.3"))assertEquals(true,contains.invoke(range,versionType.getConstructor(String.class).newInstance(v)),v);
            for(String v:List.of("5.4.1","5.4.3","6.0.0","6.1.2","6.1.4","6.1.5"))
                assertEquals(false,contains.invoke(range,versionType.getConstructor(String.class).newInstance(v)),v);
        }
    }
}
