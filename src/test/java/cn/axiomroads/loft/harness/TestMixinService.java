package cn.axiomroads.loft.harness;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.service.*;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory;
import org.spongepowered.asm.launch.platform.container.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

/** Test-only bytecode host. Never loads Minecraft or modifies the original jar. */
public final class TestMixinService extends MixinServiceAbstract implements IClassProvider, IClassBytecodeProvider {
    private final ClassLoader loader = createLoader();
    private static ClassLoader createLoader() {
        try {
            var urls = new ArrayList<URL>();
            for(String line:Files.readAllLines(Path.of(System.getProperty("loft.compilePathFile"))))
                urls.add(Path.of(line).toUri().toURL());
            return new URLClassLoader(urls.toArray(URL[]::new),TestMixinService.class.getClassLoader());
        } catch(IOException ex) {throw new UncheckedIOException(ex);}
    }
    public IMixinTransformer transformer() { return getInternal(IMixinTransformerFactory.class).createTransformer(); }
    @Override public String getName() {return "LoftBytecodeTest";}
    @Override public boolean isValid() {return true;}
    @Override public MixinEnvironment.Phase getInitialPhase() {return MixinEnvironment.Phase.DEFAULT;}
    @Override public IClassProvider getClassProvider() {return this;}
    @Override public IClassBytecodeProvider getBytecodeProvider() {return this;}
    @Override public ITransformerProvider getTransformerProvider() {return new ITransformerProvider() {
        public Collection<ITransformer> getTransformers(){return List.of();}
        public Collection<ITransformer> getDelegatedTransformers(){return List.of();}
        public void addTransformerExclusion(String name){}
    };}
    @Override public IClassTracker getClassTracker() {return new IClassTracker() {
        public void registerInvalidClass(String name){}
        public boolean isClassLoaded(String name){return false;}
        public String getClassRestrictions(String name){return "";}
    };}
    @Override public IMixinAuditTrail getAuditTrail(){return null;}
    @Override public Collection<String> getPlatformAgents(){return List.of();}
    @Override public IContainerHandle getPrimaryContainer(){return new ContainerHandleVirtual("loft-test");}
    @Override public InputStream getResourceAsStream(String name){return loader.getResourceAsStream(name);}
    @Override public URL[] getClassPath(){return new URL[0];}
    @Override public Class<?> findClass(String name)throws ClassNotFoundException{return findClass(name,false);}
    @Override public Class<?> findClass(String name,boolean initialize)throws ClassNotFoundException{return Class.forName(name,initialize,loader);}
    @Override public Class<?> findAgentClass(String name,boolean initialize)throws ClassNotFoundException{return findClass(name,initialize);}
    @Override public ClassNode getClassNode(String name)throws ClassNotFoundException,IOException{return getClassNode(name,false);}
    @Override public ClassNode getClassNode(String name,boolean runTransformers)throws ClassNotFoundException,IOException{return getClassNode(name,runTransformers,0);}
    @Override public ClassNode getClassNode(String name,boolean runTransformers,int flags)throws ClassNotFoundException,IOException{
        try(InputStream stream=getResourceAsStream(name.replace('.','/')+".class")){
            if(stream==null)throw new ClassNotFoundException(name);
            ClassNode node=new ClassNode();new ClassReader(stream).accept(node,flags);return node;
        }
    }
}
