package cn.axiomroads.loft.road;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;

/** Missing client chunks have unknown contents until Axiom supplies the section. */
public record RoadPlacement(Map<BlockPos,BlockState> targets, Map<BlockPos,BlockState> expected) {
    public static RoadPlacement preview(Level level, Map<BlockPos,BlockState> blocks, boolean keep,
                                        Predicate<BlockPos> allowed) {
        return preview(level,blocks,keep,allowed,Map.of());
    }
    static RoadPlacement preview(Level level, Map<BlockPos,BlockState> blocks, boolean keep,
                                 Predicate<BlockPos> allowed,Map<BlockPos,BlockState> surveyed) {
        var expected = new HashMap<>(surveyed);
        var iterator = blocks.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            BlockPos pos = entry.getKey();
            if (level.isOutsideBuildHeight(pos)) {
                throw new IllegalArgumentException("方块 " + pos.toShortString() + " 超出本维度 Y 范围 "
                    + level.getMinBuildHeight() + " 至 " + (level.getMaxBuildHeight() - 1));
            }
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) continue;
            BlockState state = chunk.getBlockState(pos);
            if(surveyed.containsKey(pos)&&!state.equals(surveyed.get(pos)))
                throw new IllegalStateException("勘测后路侧发生变化，请重新预览 "+pos.toShortString());
            if (state.equals(entry.getValue())) {
                iterator.remove();
                continue;
            }
            check(pos, state, keep, allowed);
            expected.put(pos, state);
        }
        if (blocks.isEmpty()) throw new IllegalArgumentException("无待铺方块，请绘制道路或连接既有路");
        return new RoadPlacement(blocks, expected);
    }

    private static void check(BlockPos pos, BlockState state, boolean keep, Predicate<BlockPos> allowed) {
        if (!allowed.test(pos)) throw new IllegalArgumentException("目标蒙版截断道路 " + pos.toShortString());
        if (keep && !state.isAir()) throw new IllegalArgumentException("保留已有方块限制施工 " + pos.toShortString());
    }

    public boolean needsChange(BlockPos pos, BlockState state, boolean keep, Predicate<BlockPos> allowed) {
        BlockState known = expected.get(pos);
        if (known != null && !known.equals(state))
            throw new IllegalStateException("预览后现场有变化，请复核 " + pos.toShortString());
        if (targets.get(pos).equals(state)) return false;
        check(pos, state, keep, allowed);
        return true;
    }

    public boolean needsRemoteRead(Level level) {
        for (BlockPos pos : targets.keySet()) {
            if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return true;
        }
        return false;
    }

    // Axiom packs section coordinates using BlockPos, not SectionPos.
    private static long section(BlockPos pos) {
        return BlockPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }

    public LongSet sections() {
        var keys = new LongOpenHashSet();
        for (BlockPos pos : targets.keySet()) keys.add(section(pos));
        return keys;
    }

    public static BlockState read(Long2ObjectMap<PalettedContainer<BlockState>> sections, BlockPos pos) {
        long key = section(pos);
        var states = sections.get(key);
        if (states != null) return states.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
        // The protocol explicitly returns null for a section made entirely of air.
        if (sections.containsKey(key)) return Blocks.AIR.defaultBlockState();
        throw new IllegalStateException("Axiom 未返回该区域，请核对远程编辑权限和距离 " + pos.toShortString());
    }
}
