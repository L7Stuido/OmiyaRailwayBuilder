package cn.axiomroads.loft;

import cn.axiomroads.loft.core.RoadConnections;
import cn.axiomroads.loft.core.RoadPlan.*;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

/** Independently read the actual model UVs / textures, rather than reasserting the facing table. */
class RoadTextureCompatibilityTest {
    private static final int SIZE=64;
    private static JsonObject json(JarFile jar,String name)throws IOException {
        try(var reader=new InputStreamReader(jar.getInputStream(jar.getJarEntry(name)),StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }
    private static boolean[][] top(JarFile jar,Tile tile)throws IOException {
        String name=tile.blockId().split(":")[1];
        var variant=json(jar,"assets/k_roads/blockstates/"+name+".json").getAsJsonObject("variants")
            .getAsJsonObject("facing="+tile.facing().property());
        String modelName=variant.get("model").getAsString().split(":")[1];
        var block=json(jar,"assets/k_roads/models/"+modelName+".json");
        var model=json(jar,"assets/k_roads/models/"+block.get("parent").getAsString().split(":")[1]+".json");
        var face=model.getAsJsonArray("elements").get(0).getAsJsonObject().getAsJsonObject("faces").getAsJsonObject("up");
        String texture=block.getAsJsonObject("textures").get(face.get("texture").getAsString().substring(1)).getAsString().split(":")[1];
        var image=ImageIO.read(jar.getInputStream(jar.getJarEntry("assets/k_roads/textures/"+texture+".png")));
        var uv=face.getAsJsonArray("uv");boolean[][] pixels=new boolean[SIZE][SIZE];
        for(int z=0;z<SIZE;z++)for(int x=0;x<SIZE;x++) {
            double u=uv.get(0).getAsDouble()+(x+.5)/SIZE*(uv.get(2).getAsDouble()-uv.get(0).getAsDouble());
            double v=uv.get(1).getAsDouble()+(z+.5)/SIZE*(uv.get(3).getAsDouble()-uv.get(1).getAsDouble());
            int rgb=image.getRGB((int)(u*image.getWidth()/16),(int)(v*image.getHeight()/16));
            int red=(rgb>>16)&255,green=(rgb>>8)&255;
            pixels[z][x]=red>140&&green>100;
        }
        int degrees=(variant.has("y")?variant.get("y").getAsInt():0)+(face.has("rotation")?face.get("rotation").getAsInt():0);
        for(int step=0;step<degrees/90;step++) {
            boolean[][] rotated=new boolean[SIZE][SIZE];
            for(int z=0;z<SIZE;z++)for(int x=0;x<SIZE;x++)rotated[z][x]=pixels[SIZE-1-x][z];
            pixels=rotated;
        }
        return pixels;
    }
    private static boolean[] edge(boolean[][] pixels,Facing side) {
        boolean[] result=new boolean[SIZE];
        for(int i=0;i<SIZE;i++)result[i]=switch(side) {
            case NORTH -> pixels[0][i];case SOUTH -> pixels[SIZE-1][i];
            case EAST -> pixels[i][SIZE-1];case WEST -> pixels[i][0];
        };
        return result;
    }
    @Test void advertisedExitsAndNeighborAlignmentMatchActualFullAndHalfTextures()throws Exception {
        try(var jar=new JarFile(System.getProperty("roads.jar"))) {
            for(Kind kind:List.of(Kind.WHITE,Kind.YELLOW,Kind.DOUBLE_YELLOW)) {
                Map<Tile,boolean[][]> samples=new LinkedHashMap<>();
                for(boolean half:new boolean[]{false,true})for(boolean turn:new boolean[]{false,true})for(Facing facing:Facing.values()) {
                    Tile tile=new Tile(kind,turn,facing,half);var pixels=top(jar,tile);samples.put(tile,pixels);
                    Set<Facing> actual=new HashSet<>();
                    for(Facing side:Facing.values())for(boolean mark:edge(pixels,side))if(mark) {actual.add(side);break;}
                    assertEquals(actual,RoadConnections.exits(tile),tile.toString());
                }
                for(var a:samples.entrySet())for(var b:samples.entrySet())for(Facing side:Facing.values()) {
                    if(!RoadConnections.exits(a.getKey()).contains(side)||!RoadConnections.exits(b.getKey()).contains(RoadConnections.opposite(side)))continue;
                    boolean[] left=edge(a.getValue(),side),right=edge(b.getValue(),RoadConnections.opposite(side));
                    int overlap=0,markedLeft=0,markedRight=0;
                    for(int i=0;i<SIZE;i++) {if(left[i])markedLeft++;if(right[i])markedRight++;if(left[i]&&right[i])overlap++;}
                    assertTrue(overlap>=Math.min(markedLeft,markedRight)/2,"Visible texture gap: "+a.getKey()+" / "+b.getKey()+" side "+side);
                }
            }
        }
    }
}
