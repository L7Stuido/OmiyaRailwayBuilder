package cn.axiomroads.loft;

import cn.axiomroads.loft.core.*;
import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.path.PathRasterizer;
import com.moulberry.axiom.utils.BlockHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import java.util.*;

/** Only called for the new option. All placement still uses Axiom's own region/history. */
public final class AxiomLoftRasterizer {
    private final PathRasterizer.Custom original;
    private final List<BlockState> palette = new ArrayList<>();
    private final ConnectedLoft engine;
    private final LoftTemplate template;
    private final LoftOptions options;
    private final Map<Integer,RoadPlan.Kind> markers = new HashMap<>();
    private double station;

    public AxiomLoftRasterizer(PathRasterizer.Custom original, LoftOptions options) {
        this.original = original;
        this.options = options;
        ChunkedBlockRegion source = original.sourceRegion();
        BlockPos min = source.min(), max = source.max();
        int w = max.getX() - min.getX() + 1, h = max.getY() - min.getY() + 1, d = max.getZ() - min.getZ() + 1;
        long volume = (long)w * h * d;
        if (w <= 0 || h <= 0 || d <= 0 || volume > 2_000_000)
            throw new IllegalStateException("Clipboard exceeds 2,000,000 cells or is empty");
        int[] data = new int[(int)volume];
        palette.add(Blocks.AIR.defaultBlockState());
        Map<BlockState, Integer> ids = new HashMap<>();
        for (int z = 0; z < d; z++) for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            BlockState state = source.getBlockStateOrNull(min.getX() + x, min.getY() + y, min.getZ() + z);
            if (state == null || state.isAir()) continue;
            int id = state.is(Blocks.STRUCTURE_VOID) ? -1 : ids.computeIfAbsent(state, s -> {
                palette.add(s); return palette.size() - 1;
            });
            data[(z * h + y) * w + x] = id;
        }
        template = new LoftTemplate(w, h, d, data);
        for(int id=1;id<palette.size();id++) {
            String name=BuiltInRegistries.BLOCK.getKey(palette.get(id).getBlock()).toString();
            for(var kind:RoadPlan.Kind.values())if(name.equals(kind.marker))markers.put(id,kind);
        }
        Set<Integer> lineStates=new HashSet<>();
        if(options.roads())markers.forEach((id,kind)->{if(kind!=RoadPlan.Kind.ASPHALT)lineStates.add(id);});
        engine = new ConnectedLoft(template, 2_000_000,lineStates,markers.keySet());
    }

    public void segment(Vector3d from, Vector3d to, int index, float minPartial, float partialLength) {
        double length = from.distance(to);
        if (length < 1e-9) return;
        // Keep Axiom's curve/easing/clipboard pivot, but replace slice rasterization and ownership.
        int count = Math.max(1, (int)Math.ceil(length * 4));
        ConnectedLoft.Frame previous = frame(from, to, 0, station, index, minPartial);
        for (int i = 1; i <= count; i++) {
            double t = (double)i / count;
            ConnectedLoft.Frame next = frame(from, to, t, station + length * t, index, minPartial + partialLength * (float)t);
            engine.segment(previous, next);
            previous = next;
        }
        station += length;
    }

    private ConnectedLoft.Frame frame(Vector3d a, Vector3d b, double t, double s, int index, float partial) {
        float eased = original.easings()[index].apply(partial);
        double left, right, u;
        if (eased < 0.5) { left = original.nodeAngles()[index]; right = original.lineAngles()[index]; u = eased * 2; }
        else { left = original.lineAngles()[index]; right = original.nodeAngles()[index + 1]; u = (eased - 0.5) * 2; }
        double yaw = left + ConnectedLoft.wrap(right - left) * u;
        return new ConnectedLoft.Frame(s, new GridLine.Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t), yaw);
    }

    public void finish(ChunkedBlockRegion target, MaskElement mask, MaskContext context) {
        var result=engine.finish();var voxels=result.voxels();
        Map<GridLine.Cell,RoadPlan.Tile> roads=options.roads()
            ? RoadPlan.select(voxels,template,markers,engine.heights(),options.halves(),result.lineRuns()) : Map.of();
        var roadStates=RoadBlocks.resolve(roads.values());
        Map<Long, BlockState> rotated = new HashMap<>();
        for (var entry : voxels.entrySet()) {
            var cell = entry.getKey(); var voxel = entry.getValue();
            if (!AxiomMaskCompat.test(mask, context, cell.x(), cell.y(), cell.z())) continue;
            var road=roads.get(cell);
            if(road!=null) {
                target.addBlockWithoutDirty(cell.x(),cell.y(),cell.z(),roadStates.get(road));
                continue;
            }
            int id = Math.max(0, voxel.state());
            var rotation = BlockHelper.rotationFromRadians(-voxel.yaw());
            long key = (long)id * 4 + rotation.ordinal();
            BlockState state = rotated.computeIfAbsent(key, ignored -> BlockHelper.rotateY(palette.get(id), rotation));
            target.addBlockWithoutDirty(cell.x(), cell.y(), cell.z(), state);
        }
    }
}
