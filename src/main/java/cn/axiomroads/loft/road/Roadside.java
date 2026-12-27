package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.road.RoadProject.Block;
import java.util.*;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

/** Place discrete equipment once per template station, independently of the pavement raster. */
public final class Roadside {
    private record Part(BlockPos offset, BlockState state) {}
    private static final class Fixture {
        final List<Part> lamp = new ArrayList<>();
        final List<Part> bars = new ArrayList<>();
    }
    private final Map<Integer,Map<Integer,Fixture>> rows = new TreeMap<>();
    private final int min, max, base, period;

    Roadside(int min, int max, int base, int period) {
        this.min = min;
        this.max = max;
        this.base = base;
        this.period = period;
    }

    boolean isEmpty() { return rows.isEmpty(); }

    private static boolean railing(BlockState state) {
        return state.getBlock() instanceof IronBarsBlock || state.getBlock() instanceof FenceBlock;
    }

    /** Only open a measured verge where it becomes a driving surface. Record original
     * states so a later edit cannot turn a planned fixture removal into a blind erase. */
    public static Map<BlockPos,BlockState> openings(RoadProject.Design design,RoadProject.Plan plan,
                                                   Function<BlockPos,BlockState> read) {
        var roads=design.roads().stream().filter(r->r.existing()&&r.points().size()>1).map(RoadAxis::new).toList();
        if(roads.isEmpty())return Map.of();
        var remove=new HashMap<BlockPos,BlockState>();
        for(Block cell:plan.blocks()){
            if(!cell.modified()||cell.walk())continue;
            var base=new BlockPos(cell.x(),cell.y(),cell.z());
            var foot=base.above();
            var state=read.apply(foot);
            if(state.isAir())continue;
            var p=new V(cell.x()+.5,cell.top()*.5,cell.z()+.5);
            boolean verge=false;
            for(var axis:roads){
                var near=axis.nearest(p);
                if(Math.abs(near.position().y()-p.y())>1)continue;
                int sign=p.sub(near.position()).dot(RoadProject.side(axis.dir(near.s())))<0?-1:1;
                double depth=near.distance()-axis.half();
                if(depth>=-.75&&depth<=Math.max(1,axis.route.profile().verge(sign))+.5){
                    verge=true;
                    break;
                }
            }
            if(!verge)continue;
            if(state.getBlock() instanceof SlabBlock&&RoadDiscovery.pavement(read.apply(base))){
                remove.put(foot,state);
                foot=foot.above();
                state=read.apply(foot);
            }
            if(railing(state)){
                remove.put(foot,state);
            }else if(RoadTemplate.id(state).equals("yuushya:utility_pole")){
                var parts=new HashMap<BlockPos,BlockState>();
                while(parts.size()<32&&RoadTemplate.id(state).equals("yuushya:utility_pole")){
                    parts.put(foot,state);
                    foot=foot.above();
                    state=read.apply(foot);
                }
                // Confirm the facing and support of the head before removing a whole lamp.
                for(Direction dir:Direction.Plane.HORIZONTAL){
                    var head=foot.relative(dir);
                    var lamp=read.apply(head);
                    if(RoadTemplate.id(lamp).equals("yuushya:road_light")&&lamp.hasProperty(HORIZONTAL_FACING)
                        &&lamp.getValue(HORIZONTAL_FACING)==dir.getOpposite()){
                        remove.putAll(parts);
                        remove.put(head,lamp);
                    }
                }
            }
        }
        return remove;
    }

    boolean capture(BlockPos pos, BlockState state, Map<BlockPos,BlockState> source) {
        if (pos.getY() <= base) return false;
        boolean bar = railing(state);
        BlockPos anchor = pos;
        if (!bar) {
            String name = RoadTemplate.id(state);
            if (name.equals("yuushya:road_light")) {
                // The road_light model extends backwards into its support, one cell
                // in the block's facing direction and one level below the head.
                anchor = pos.relative(state.getValue(HORIZONTAL_FACING));
                BlockState support = source.get(anchor.below());
                if (support == null || !RoadTemplate.id(support).equals("yuushya:utility_pole")) return false;
            } else if (!name.equals("yuushya:utility_pole")) return false;
        }
        int x = anchor.getX();
        if (x >= min && x <= max) return false;
        var fixture = rows.computeIfAbsent(x, ignored -> new HashMap<>())
            .computeIfAbsent(anchor.getZ(), ignored -> new Fixture());
        var offset = pos.subtract(new BlockPos(x, base, anchor.getZ()));
        (bar ? fixture.bars : fixture.lamp).add(new Part(offset, state));
        return true;
    }

    void place(RoadAxis axis, Map<Long,Block> verge, Map<BlockPos,BlockState> states) {
        for (var row : rows.entrySet()) {
            int x = row.getKey();
            int side = x < min ? -1 : 1;
            int depth = x < min ? min - x : x - max;
            if (depth > axis.route.profile().verge(side)) continue;
            double offset = side * (axis.half() + depth - .5);
            Block previous = null;
            Fixture last = null;
            for (int station = 0; station <= Math.round(axis.length); station++) {
                Fixture current = row.getValue().get(station % period);
                if (current == null) {
                    previous = null;
                    continue;
                }
                Block ground = nearest(axis.offset(station, offset), station, offset, verge);
                if (ground != null) {
                    if (!current.lamp.isEmpty()) placeLamp(current.lamp, ground, states);
                    placeBars(current.bars, ground, states);
                    if (previous != null) {
                        var bars = current.bars.isEmpty() ? last.bars : current.bars;
                        bridge(bars, previous, ground, verge, states);
                    }
                }
                previous = ground;
                last = current;
            }
        }
    }

    private static Block nearest(V target, double station, double offset, Map<Long,Block> verge) {
        int x = (int)Math.floor(target.x()), z = (int)Math.floor(target.z());
        int y = (int)Math.ceil(target.y()) - 1;
        Block best = null;
        double distance = 1.5;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            double error = Math.hypot(x + dx + .5 - target.x(), z + dz + .5 - target.z());
            if (error >= distance) continue;
            for (int dy = -1; dy <= 1; dy++) {
                Block cell = verge.get(BlockPos.asLong(x + dx, y + dy, z + dz));
                if (cell == null || Math.abs(cell.along() - station) > 1.25
                    || Math.abs(cell.lateral() - offset) > 1) continue;
                best = cell;
                distance = error;
                break;
            }
        }
        return best;
    }

    private static void placeLamp(List<Part> parts, Block ground, Map<BlockPos,BlockState> states) {
        Rotation rotation = Rotation.values()[ground.rotation()];
        var base = new BlockPos(ground.x(), ground.y(), ground.z());
        var lamp = new HashMap<BlockPos,BlockState>();
        for (Part part : parts) {
            BlockPos pos = base.offset(part.offset.rotate(rotation));
            BlockState old = states.get(pos);
            if (old != null && !old.isAir() && !railing(old)) return;
            var state = part.state;
            if (state.hasProperty(HORIZONTAL_FACING))
                state = state.setValue(HORIZONTAL_FACING, rotation.rotate(state.getValue(HORIZONTAL_FACING)));
            lamp.put(pos, state);
        }
        states.putAll(lamp);
    }

    private static void placeBars(List<Part> parts, Block ground, Map<BlockPos,BlockState> states) {
        for (Part part : parts) {
            var pos = new BlockPos(ground.x(), ground.y() + part.offset.getY(), ground.z());
            states.putIfAbsent(pos, part.state);
        }
    }

    // Diagonally adjacent bars cannot connect. Follow the sidewalk through
    // an orthogonal step, never using the roadway or a junction cutout.
    private static void bridge(List<Part> bars, Block from, Block to, Map<Long,Block> verge,
                               Map<BlockPos,BlockState> states) {
        if (bars.isEmpty() || from.y() != to.y()) return;
        int x = from.x(), z = from.z();
        while (Math.abs(x - to.x()) + Math.abs(z - to.z()) > 1) {
            int nextX = x + Integer.signum(to.x() - x);
            int nextZ = z + Integer.signum(to.z() - z);
            Block across = x == nextX ? null : verge.get(BlockPos.asLong(nextX, from.y(), z));
            Block along = z == nextZ ? null : verge.get(BlockPos.asLong(x, from.y(), nextZ));
            Block step = across;
            if (along != null && (across == null || Math.abs(along.lateral()) < Math.abs(across.lateral()))) step = along;
            if (step == null || Math.abs(step.along() - from.along()) > 2) return;
            placeBars(bars, step, states);
            x = step.x();
            z = step.z();
        }
    }

    static void connectBars(Map<BlockPos,BlockState> states) {
        var iterator = states.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            BlockState state = entry.getValue();
            if (!railing(state)) continue;
            BlockPos pos = entry.getKey();
            boolean linked = false;
            boolean besidePole = false;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos neighbor = pos.relative(dir);
                BlockState adjacent = states.get(neighbor);
                boolean connected = false;
                if (adjacent != null) {
                    boolean solid = adjacent.isFaceSturdy(EmptyBlockGetter.INSTANCE, neighbor, dir.getOpposite());
                    connected = state.getBlock() instanceof IronBarsBlock bars ? bars.attachsTo(adjacent, solid)
                        : ((FenceBlock)state.getBlock()).connectsTo(adjacent, solid, dir);
                    besidePole |= RoadTemplate.id(adjacent).equals("yuushya:utility_pole");
                }
                linked |= connected;
                state = state.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(dir), connected);
            }
            if (!linked && besidePole) iterator.remove();
            else entry.setValue(state);
        }
    }
}
