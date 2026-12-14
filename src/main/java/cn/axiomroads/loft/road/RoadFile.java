package cn.axiomroads.loft.road;

import com.google.gson.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;

public final class RoadFile {
    private static final Gson JSON=new GsonBuilder().enableComplexMapKeySerialization().create();
    public record Project(Design design,Map<Integer,RoadTemplate> templates) {}
    private RoadFile(){}
    public static void save(Path file,String dimension,Project project) throws IOException {
        var root=new CompoundTag();
        root.putString("Dimension",dimension);
        root.putByteArray("Design",JSON.toJson(project.design).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var templates=new ListTag();
        project.templates.forEach((slot,template)->{
            var entry=new CompoundTag();
            entry.putInt("Slot",slot);
            entry.putInt("Width",template.profile.width()+template.profile.left()+template.profile.right());
            entry.putInt("Depth",template.depth());
            var states=new ListTag();
            template.source.forEach((pos,state)->{
                var data=NbtUtils.writeBlockState(state);
                data.putLong("Position",pos.asLong());
                states.add(data);
            });
            entry.put("States",states);
            templates.add(entry);
        });
        root.put("Templates",templates);
        Files.createDirectories(file.getParent());
        Path temp=Files.createTempFile(file.getParent(),"roads-",".nbt");
        try{
            NbtIo.writeCompressed(root,temp);
            Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
    }
    public static Project load(Path file,String dimension) throws IOException {
        var root=NbtIo.readCompressed(file,NbtAccounter.create(64*1024*1024));
        if(!root.getString("Dimension").equals(dimension))throw new IOException("工程维度不同");
        var design=JSON.fromJson(new String(root.getByteArray("Design"),java.nio.charset.StandardCharsets.UTF_8),Design.class);
        var templates=new HashMap<Integer,RoadTemplate>();
        for(var item:root.getList("Templates",10)){
            var entry=(CompoundTag)item;
            var data=new HashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
            for(var tag:entry.getList("States",10)){
                var state=(CompoundTag)tag;
                if(!BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(state.getString("Name"))))
                    throw new IOException("缺少模板方块 "+state.getString("Name"));
                data.put(BlockPos.of(state.getLong("Position")),NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),state));
            }
            templates.put(entry.getInt("Slot"),new RoadTemplate(data,entry.getInt("Width"),entry.getInt("Depth")));
        }
        for(var r:design.roads())if(r.template()!=0&&!templates.containsKey(r.template()))throw new IOException("缺少道路断面");
        if(design.roads().isEmpty())throw new IOException("工程中没有路线");
        return new Project(design.renumber(),templates);
    }
}
