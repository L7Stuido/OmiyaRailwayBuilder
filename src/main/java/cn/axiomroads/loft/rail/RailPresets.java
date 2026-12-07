package cn.axiomroads.loft.rail;

import net.minecraft.nbt.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Portable, editable SNBT bundles. No world coordinates or old graph identities. */
public final class RailPresets {
    static final List<String> SLOTS=List.of("Base","Pole","Bridge","Tunnel","Earthworks","Portal","Pier");
    record Data(Map<String,RailTemplate> templates,CompoundTag settings) {
        Data {templates=Map.copyOf(templates);settings=settings.copy();}
    }
    static CompoundTag encode(Data data) {
        require(!data.templates().isEmpty(),"请先保存至少一个模板槽");
        var tag=new CompoundTag();tag.putInt("PresetVersion",1);
        for(var e:data.templates().entrySet()){require(SLOTS.contains(e.getKey()),"未知模板槽位");tag.put(e.getKey(),e.getValue().save());}
        tag.put("Settings",data.settings().copy());return tag;
    }
    static Data decode(CompoundTag tag) {
        require(!tag.contains("PresetVersion")||tag.getInt("PresetVersion")==1,"此预设版本不受支持，请更新模组");
        var templates=new LinkedHashMap<String,RailTemplate>();
        for(var key:SLOTS)if(tag.contains(key))templates.put(key,RailTemplate.load(tag.getCompound(key)));
        require(!templates.isEmpty(),"预设未包含任何模板");
        return new Data(templates,tag.getCompound("Settings"));
    }
    static Path file(Path directory,String name) {
        require(name!=null&&!name.isBlank()&&name.length()<=100&&!name.matches(".*[\\\\/:*?\"<>|].*")&&!name.equals(".")&&!name.equals("..")&&!name.endsWith(".")&&!name.endsWith(" "),"预设名称无效，请使用普通文件名");
        String stem=name.toUpperCase(Locale.ROOT).split("\\.",2)[0];require(!stem.matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]"),"预设名称不能使用系统保留名");
        var root=directory.toAbsolutePath().normalize();var file=root.resolve(name+".snbt").normalize();require(file.getParent().equals(root),"预设必须位于预设目录");return file;
    }
    static void save(Path directory,String name,Data data) throws IOException {
        var file=file(directory,name);Files.createDirectories(file.getParent());
        var temporary=Files.createTempFile(file.getParent(),"preset-",".tmp");
        try {
            Files.writeString(temporary,new SnbtPrinterTagVisitor().visit(encode(data)),StandardCharsets.UTF_8);
            try{Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException e){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temporary);}
    }
    static Data load(Path directory,String name) throws IOException {
        try{return decode(TagParser.parseTag(Files.readString(file(directory,name),StandardCharsets.UTF_8)));}
        catch(com.mojang.brigadier.exceptions.CommandSyntaxException e){throw new IllegalArgumentException("预设 SNBT 格式错误："+e.getMessage(),e);}
    }
    static List<String> list(Path directory) throws IOException {
        if(!Files.isDirectory(directory))return List.of();
        try(var stream=Files.list(directory)){return stream.filter(Files::isRegularFile).map(p->p.getFileName().toString()).filter(n->n.endsWith(".snbt")).map(n->n.substring(0,n.length()-5)).sorted().toList();}
    }
}
