package cn.axiomroads.loft;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import javax.tools.ToolProvider;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Executes the shipped adapter bytecode against isolated API generations, without a GPU/client. */
class AxiomAdapterTest {
    @TempDir Path temp;
    private URLClassLoader fixture(Map<String,String> sources, String adapter) throws Exception {
        var args = new ArrayList<String>(List.of("-encoding", "UTF-8", "-d", temp.toString()));
        for (var entry : sources.entrySet()) {
            var source = temp.resolve(entry.getKey().replace('.', '/') + ".java");
            Files.createDirectories(source.getParent());
            Files.writeString(source, "package " + entry.getKey().substring(0, entry.getKey().lastIndexOf('.')) + ";\n" + entry.getValue());
            args.add(source.toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        String resource = "cn/axiomroads/loft/" + adapter + ".class";
        var target = temp.resolve(resource);
        Files.createDirectories(target.getParent());
        try (var in = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in); Files.copy(in, target);
        }
        return new URLClassLoader(new URL[]{temp.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void masksResetPositionAndCachedStateForEveryCell(boolean modern) throws Exception {
        String context = "public class MaskContext { public int x,y,z,calls,cached=-1; " +
            (modern ? "public void setPosition(int x,int y,int z){this.x=x;this.y=y;this.z=z;cached=-1;calls++;}"
                    : "public MaskContext reset(){cached=-1;calls++;return this;}") + "}";
        String mask = "public class MaskElement { public boolean fail; public boolean test(MaskContext c" +
            (modern ? "" : ",int x,int y,int z") + "){if(fail)throw new IllegalArgumentException(\"mask failure\");" +
            (modern ? "" : "c.x=x;c.y=y;c.z=z;") +
            "if(c.cached!=-1)throw new AssertionError(\"stale mask cache\");c.cached=7;return c.x==3&&c.y==80&&c.z==-9;} }";
        try (var loader = fixture(Map.of("com.moulberry.axiom.mask.MaskContext",context,
                "com.moulberry.axiom.mask.MaskElement",mask),"AxiomMaskCompat")) {
            var c = loader.loadClass("com.moulberry.axiom.mask.MaskContext");
            var m = loader.loadClass("com.moulberry.axiom.mask.MaskElement");
            var test = loader.loadClass("cn.axiomroads.loft.AxiomMaskCompat").getMethod("test",m,c,int.class,int.class,int.class);
            var state=c.getConstructor().newInstance(); var element=m.getConstructor().newInstance();
            assertEquals(true,test.invoke(null,element,state,3,80,-9));
            assertEquals(false,test.invoke(null,element,state,-4,20,6));
            assertEquals(2,c.getField("calls").get(state));
            assertEquals(-4,c.getField("x").get(state)); assertEquals(20,c.getField("y").get(state));
            assertEquals(6,c.getField("z").get(state));
            m.getField("fail").set(element,true);
            var error=assertThrows(InvocationTargetException.class,()->test.invoke(null,element,state,0,0,0));
            assertInstanceOf(IllegalArgumentException.class,error.getCause());
        }
    }

    private URLClassLoader renderFixture() throws Exception {
        return fixture(Map.of(
            "com.mojang.blaze3d.vertex.MeshData", "public class MeshData implements AutoCloseable { public boolean closed; public void close(){closed=true;} }",
            "com.mojang.blaze3d.pipeline.RenderTarget", "public class RenderTarget {}",
            "com.moulberry.axiom.core_rendering.AxiomBufferUsage", "public enum AxiomBufferUsage {STREAM_WRITE}",
            "com.moulberry.axiom.core_rendering.AxiomDrawBuffer", """
                public class AxiomDrawBuffer implements AutoCloseable {
                    public static int uploads,closes,created; public static boolean fail; public boolean closed;
                    public AxiomDrawBuffer(AxiomBufferUsage usage){created++;}
                    public void upload(com.mojang.blaze3d.vertex.MeshData mesh){uploads++;if(fail)throw new IllegalStateException("upload");mesh.close();}
                    public void close(){closed=true;closes++;}
                }
                """,
            "com.moulberry.axiom.core_rendering.AxiomRenderPipeline", "public class AxiomRenderPipeline {}",
            "com.moulberry.axiom.core_rendering.AxiomRenderPipelines", """
                public class AxiomRenderPipelines {
                    public static final AxiomRenderPipeline LINES_WITHOUT_WRITE_DEPTH=new AxiomRenderPipeline(),LINES_IGNORE_DEPTH=new AxiomRenderPipeline();
                }
                """,
            "com.moulberry.axiom.core_rendering.AxiomRenderer", """
                public class AxiomRenderer {
                    public static int draws,failAt; public static float r,g,b,a;
                    public static java.util.List<Float> alphas=new java.util.ArrayList<>();
                    public static java.util.List<AxiomRenderPipeline> passes=new java.util.ArrayList<>();
                    public static AxiomDrawBuffer first;
                    public static void setShaderColour(float x,float y,float z,float w){r=x;g=y;b=z;a=w;}
                    public static void renderPipeline(AxiomRenderPipeline p,com.mojang.blaze3d.pipeline.RenderTarget target,AxiomDrawBuffer buffer){
                        if(buffer.closed)throw new AssertionError("closed before draw");
                        if(first==null)first=buffer;else if(first!=buffer)throw new AssertionError("reuploaded");
                        draws++;if(draws==failAt)throw new IllegalStateException("draw");alphas.add(a);passes.add(p);
                    }
                }
                """
        ),"AxiomRenderCompat");
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void previewUploadsOnceAndKeepsBufferAliveAcrossPasses(boolean depth) throws Exception {
        try(var loader=renderFixture()) {
            var meshClass=loader.loadClass("com.mojang.blaze3d.vertex.MeshData");
            var mesh=meshClass.getConstructor().newInstance();
            var adapter=loader.loadClass("cn.axiomroads.loft.AxiomRenderCompat").getMethod("lines",meshClass,float.class,float.class,float.class,boolean.class);
            adapter.invoke(null,mesh,1f,.15f,.15f,depth);
            var renderer=loader.loadClass("com.moulberry.axiom.core_rendering.AxiomRenderer");
            var pipelines=loader.loadClass("com.moulberry.axiom.core_rendering.AxiomRenderPipelines");
            var expected=new ArrayList<Object>();
            if(depth)expected.add(pipelines.getField("LINES_WITHOUT_WRITE_DEPTH").get(null));
            expected.add(pipelines.getField("LINES_IGNORE_DEPTH").get(null));
            assertEquals(expected,renderer.getField("passes").get(null));
            assertEquals(depth?List.of(1f,.3f):List.of(1f),renderer.getField("alphas").get(null));
            assertReleased(loader,mesh);
        }
    }

    @ParameterizedTest @ValueSource(ints={0,1,2})
    void previewReleasesMeshAndBufferAndRestoresColourOnFailure(int failAt) throws Exception {
        try(var loader=renderFixture()) {
            var meshClass=loader.loadClass("com.mojang.blaze3d.vertex.MeshData");
            var mesh=meshClass.getConstructor().newInstance();
            loader.loadClass("com.moulberry.axiom.core_rendering.AxiomDrawBuffer").getField("fail").set(null,failAt==0);
            loader.loadClass("com.moulberry.axiom.core_rendering.AxiomRenderer").getField("failAt").set(null,failAt);
            var adapter=loader.loadClass("cn.axiomroads.loft.AxiomRenderCompat").getMethod("lines",meshClass,float.class,float.class,float.class,boolean.class);
            var error=assertThrows(InvocationTargetException.class,()->adapter.invoke(null,mesh,1f,.15f,.15f,true));
            assertInstanceOf(IllegalStateException.class,error.getCause());
            assertReleased(loader,mesh);
        }
    }

    private void assertReleased(ClassLoader loader,Object mesh) throws Exception {
        assertEquals(true,mesh.getClass().getField("closed").get(mesh));
        var buffer=loader.loadClass("com.moulberry.axiom.core_rendering.AxiomDrawBuffer");
        for(String field:List.of("created","uploads","closes"))assertEquals(1,buffer.getField(field).get(null),field);
        var renderer=loader.loadClass("com.moulberry.axiom.core_rendering.AxiomRenderer");
        for(String field:List.of("r","g","b","a"))assertEquals(1f,renderer.getField(field).get(null),field);
    }

    @Test void emptyPreviewAllocatesNothing() throws Exception {
        try(var loader=renderFixture()) {
            var meshClass=loader.loadClass("com.mojang.blaze3d.vertex.MeshData");
            loader.loadClass("cn.axiomroads.loft.AxiomRenderCompat").getMethod("lines",meshClass,float.class,float.class,float.class,boolean.class)
                .invoke(null,null,1f,1f,1f,true);
            assertEquals(0,loader.loadClass("com.moulberry.axiom.core_rendering.AxiomDrawBuffer").getField("created").get(null));
        }
    }

    @Test void previewLineEmitsWhiteVerticesWithUnitDirectionAndSkipsDegenerateSegments() throws Exception {
        try(var loader=fixture(Map.of(
            "com.mojang.blaze3d.vertex.PoseStack","public class PoseStack { public static class Pose {} }",
            "net.minecraft.world.phys.Vec3","public class Vec3 { public final double x,y,z; public Vec3(double x,double y,double z){this.x=x;this.y=y;this.z=z;} }",
            "com.mojang.blaze3d.vertex.VertexConsumer","""
                public interface VertexConsumer {
                    VertexConsumer addVertex(PoseStack.Pose pose,float x,float y,float z);
                    VertexConsumer setColor(int r,int g,int b,int a);
                    VertexConsumer setNormal(PoseStack.Pose pose,float x,float y,float z);
                }
                """),"PreviewLines")) {
            var consumer=loader.loadClass("com.mojang.blaze3d.vertex.VertexConsumer");
            var poseClass=loader.loadClass("com.mojang.blaze3d.vertex.PoseStack$Pose");
            var vecClass=loader.loadClass("net.minecraft.world.phys.Vec3");
            var pose=poseClass.getConstructor().newInstance();
            var ctor=vecClass.getConstructor(double.class,double.class,double.class);
            var from=ctor.newInstance(10d,20d,-10d);var to=ctor.newInstance(13d,24d,-10d);
            var events=new ArrayList<String>();var points=new ArrayList<List<Object>>();
            var proxy=java.lang.reflect.Proxy.newProxyInstance(loader,new Class<?>[]{consumer},(self,method,args)->{
                events.add(method.getName());
                if(method.getName().equals("setColor")) assertArrayEquals(new Object[]{255,255,255,255},args);
                else {
                    assertSame(pose,args[0]);
                    if(method.getName().equals("setNormal"))assertArrayEquals(new Object[]{pose,.6f,.8f,0f},args);
                    else points.add(List.of(args[1],args[2],args[3]));
                }
                return self;
            });
            var line=loader.loadClass("cn.axiomroads.loft.PreviewLines").getMethod("line",consumer,poseClass,vecClass,vecClass);
            line.invoke(null,proxy,pose,from,to);
            assertEquals(List.of("addVertex","setColor","setNormal","addVertex","setColor","setNormal"),events);
            assertEquals(List.of(List.of(10f,20f,-10f),List.of(13f,24f,-10f)),points);
            line.invoke(null,proxy,pose,from,from);
            line.invoke(null,proxy,pose,from,ctor.newInstance(Double.NaN,0d,0d));
            assertEquals(6,events.size());
        }
    }
}
