import java.nio.file.Path;
import java.util.Map;
import net.fabricmc.mappingio.MappingReader;
import net.fabricmc.mappingio.MappingWriter;
import net.fabricmc.mappingio.adapter.MappingNsRenamer;
import net.fabricmc.mappingio.adapter.MappingSourceNsSwitch;
import net.fabricmc.mappingio.format.MappingFormat;
import net.fabricmc.mappingio.tree.MemoryMappingTree;

class JoinMappings {
    public static void main(String[] args) throws Exception {
        var tree = new MemoryMappingTree();
        MappingReader.read(Path.of(args[0]), tree);
        var merged = new MappingNsRenamer(tree, Map.of("source", "named", "target", "official"));
        MappingReader.read(Path.of(args[1]), new MappingSourceNsSwitch(merged, "target"));
        try (var writer = MappingWriter.create(Path.of(args[2]), MappingFormat.TINY_2_FILE)) {
            tree.accept(writer);
        }
    }
}
