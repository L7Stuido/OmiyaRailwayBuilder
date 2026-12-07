package cn.axiomroads.loft.rail;

import net.minecraft.core.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.util.*;
import java.util.function.Function;
import static cn.axiomroads.loft.core.RailPath.require;

/** Read-only, incremental vegetation discovery; merges removals only after a complete scan. */
public final class RailVegetation {
    public record Options(boolean enabled,int margin,int above) {
        public static final Options OFF=new Options(false,2,8);
        public Options {require(margin>=0&&margin<=8&&above>=0&&above<=32,"植被清理外扩须为 0～8 格，上方余量须为 0～32 格");}
        void write(FriendlyByteBuf b){b.writeBoolean(enabled);b.writeVarInt(margin);b.writeVarInt(above);}
        static Options read(FriendlyByteBuf b){return new Options(b.readBoolean(),b.readVarInt(),b.readVarInt());}
    }
    static boolean wood(BlockState s){return !s.hasBlockEntity()&&(s.is(BlockTags.LOGS)||s.is(Blocks.MANGROVE_ROOTS)||s.is(Blocks.MUDDY_MANGROVE_ROOTS));}
    static boolean leaf(BlockState s){return !s.hasBlockEntity()&&s.is(BlockTags.LEAVES)&&(!s.hasProperty(BlockStateProperties.PERSISTENT)||!s.getValue(BlockStateProperties.PERSISTENT));}
    static boolean plant(BlockState s){return !s.hasBlockEntity()&&(s.getBlock() instanceof BushBlock||s.is(Blocks.VINE)||s.is(Blocks.GLOW_LICHEN)||s.is(Blocks.HANGING_ROOTS)||s.is(Blocks.MOSS_CARPET)||s.is(Blocks.SUGAR_CANE)||s.is(Blocks.BAMBOO)||s.is(Blocks.CACTUS));}
    private static boolean ground(BlockState s){return s.is(BlockTags.DIRT)||s.is(BlockTags.SAND)||s.is(Blocks.MUD)||s.is(Blocks.MOSS_BLOCK)||s.is(Blocks.SNOW_BLOCK)||s.is(Blocks.FARMLAND);}
    private static int leafDistance(BlockState s){return s.hasProperty(BlockStateProperties.DISTANCE)?s.getValue(BlockStateProperties.DISTANCE):7;}
    static BlockState replacement(BlockState state){return state.getFluidState().isEmpty()?Blocks.AIR.defaultBlockState():state.getFluidState().createLegacyBlock();}
    /** Completed survey data only; never retain traversal queues or a reference plan. */
    record Result(Map<BlockPos,BlockState> removals,int trees,int skipped) {
        Result {removals=Collections.unmodifiableMap(new LinkedHashMap<>(removals));}
        void apply(RailPlan target,boolean fromSurvey) {
            for(var e:removals.entrySet())target.blocks.putIfAbsent(e.getKey(),replacement(e.getValue()));
            require(target.blocks.size()<=RailPlan.BLOCK_LIMIT,"线路与整树清理总规模超过施工上限，请分段施工");
            target.vegetationBefore.putAll(removals);target.vegetationTrees=trees;target.vegetationSkipped=skipped;
            target.vegetationPrepared=true;target.vegetationFromSurvey=fromSurvey;
        }
    }
    private record Probe(BlockPos pos,int depth,int distance) {}
    private static final int MAX_READS=12_000_000,MAX_PROBES=1_000_000,MAX_CLEAR=200_000,MAX_WOOD=8192;
    private static final List<BlockPos> NEIGHBORS;
    static {
        var list=new ArrayList<BlockPos>();for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++)if(x!=0||y!=0||z!=0)list.add(new BlockPos(x,y,z));NEIGHBORS=List.copyOf(list);
    }
    static final class Scan {
        enum Phase { CORRIDOR, PLANTS, SEEK, WOOD, ROOT, CROWN, NEIGHBOR, OWNERSHIP, DONE }
        final RailPlan plan;final LinkedHashMap<Long,int[]> columns=new LinkedHashMap<>();
        final Map<BlockPos,BlockState> removals=new LinkedHashMap<>(),tree=new LinkedHashMap<>(),leaves=new LinkedHashMap<>();
        final Set<BlockPos> seeds=new LinkedHashSet<>(),processedWood=new HashSet<>(),logs=new LinkedHashSet<>(),externalLogs=new HashSet<>();
        final Map<BlockPos,Integer> seekSeen=new HashMap<>(),crownDistance=new HashMap<>(),otherDistance=new HashMap<>();
        final Set<BlockPos> woodSeen=new HashSet<>(),plantSeen=new HashSet<>();
        final Set<BlockPos> ownershipLeaves=new HashSet<>();
        final Map<BlockPos,Integer> neighborSeen=new HashMap<>();
        // Registry/tag tests repeat for millions of air, leaf and log samples.
        // Scope this cache to a survey so a tag reload cannot leave stale traits.
        final Map<BlockState,Integer> traits=new IdentityHashMap<>();
        final ArrayDeque<Probe> neighbor=new ArrayDeque<>();
        final ArrayDeque<Probe> seek=new ArrayDeque<>(),crown=new ArrayDeque<>(),owners=new ArrayDeque<>();
        final ArrayDeque<BlockPos> woody=new ArrayDeque<>(),roots=new ArrayDeque<>(),plants=new ArrayDeque<>();
        final Iterator<Map.Entry<Long,int[]>> columnIterator;Iterator<BlockPos> seedIterator;
        Map.Entry<Long,int[]> column;int y,reads,trees,skipped;BlockPos origin;boolean hasLeaves,rooted;
        Phase phase=Phase.CORRIDOR;
        Scan(RailPlan plan,Options options) {
            this(plan,options,RailFootprint.bounds(plan));
        }
        Scan(RailPlan plan,Options options,RailFootprint.Bounds bounds) {
            this(plan,corridor(plan,options,bounds));
        }
        private static List<RailTerrainSurface.Probe> corridor(RailPlan plan,Options options,RailFootprint.Bounds bounds) {
            double left=bounds.left()-options.margin(),right=bounds.right()+options.margin();
            double bottom=bounds.bottom()-1,top=Math.max(bounds.top(),6)+options.above();
            return RailTerrainSurface.probes(plan.path,(int)Math.floor(left),(int)Math.ceil(right),(int)Math.floor(bottom),(int)Math.ceil(top));
        }
        Scan(RailPlan plan,List<RailTerrainSurface.Probe> probes) {
            this.plan=plan;
            long volume=0;
            for(var p:probes) {
                columns.put(new BlockPos(p.x(),0,p.z()).asLong(),new int[]{p.low(),p.high()});volume+=(long)p.high()-p.low()+1;
                require(columns.size()<=400_000&&volume<=MAX_READS,"植被清理范围过大，请减小外扩／上方余量或分段施工");
            }
            columnIterator=columns.entrySet().iterator();nextColumn();
        }
        boolean done(){return phase==Phase.DONE;}
        String progress(){return "植被累计检查 "+reads+" 次（含空气与重复检查），识别 "+trees+" 棵树，预计清理 "+removals.size()+" 格";}
        private void nextColumn(){column=columnIterator.hasNext()?columnIterator.next():null;if(column!=null)y=column.getValue()[0];}
        private BlockPos columnPos(){var p=BlockPos.of(column.getKey());return new BlockPos(p.getX(),y,p.getZ());}
        private void remove(BlockPos p,BlockState s){removals.putIfAbsent(p,s);require(removals.size()<=MAX_CLEAR,"植被清理超过 20 万格，请分段施工");}
        private void seekNeighbors(BlockPos p,int depth,int distance) {
            if(depth>=6)return;
            for(var d:Direction.values()){var n=p.relative(d);if(depth+1<seekSeen.getOrDefault(n,99)){seekSeen.put(n,depth+1);seek.add(new Probe(n,depth+1,distance));}}
            require(seekSeen.size()<=MAX_PROBES,"树冠寻根范围过大，请分段施工");
        }
        private void addPlant(BlockPos p,BlockState s) {
            remove(p,s);
            // Tall plants and hanging vines must not leave a floating half/column.
            if(s.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)||s.is(Blocks.SUGAR_CANE)||s.is(Blocks.BAMBOO)||s.is(Blocks.CACTUS)||s.is(Blocks.VINE)||s.is(Blocks.HANGING_ROOTS))
                for(var n:List.of(p.above(),p.below()))if(plantSeen.add(n))plants.add(n);
        }
        private void startTree() {
            tree.clear();woodSeen.clear();roots.clear();hasLeaves=false;rooted=false;
            while(seedIterator.hasNext()) {var p=seedIterator.next();if(processedWood.contains(p))continue;origin=p;woody.add(p);woodSeen.add(p);return;}
            for(var p:logs)for(var d:Direction.values())queueCrown(p.relative(d),1);
            phase=Phase.CROWN;
        }
        private void queueCrown(BlockPos p,int depth){if(depth<=7&&depth<crownDistance.getOrDefault(p,99)){crownDistance.put(p,depth);crown.add(new Probe(p,depth,0));}require(crownDistance.size()<=MAX_PROBES,"树冠计算范围过大，请分段施工");}
        private void neighborFrom(BlockPos p,int depth,int distance) {
            if(depth>=6)return;
            for(var d:Direction.values()){var n=p.relative(d);if(depth+1<neighborSeen.getOrDefault(n,99)){neighborSeen.put(n,depth+1);neighbor.add(new Probe(n,depth+1,distance));}}
            require(neighborSeen.size()<=MAX_PROBES,"相邻树冠归属计算范围过大，请分段施工");
        }
        /** Returns false when the caller deferred a chunk load; does not consume that probe. */
        boolean step(Function<BlockPos,BlockState> reader) {
            if(phase==Phase.OWNERSHIP) {
                if(!owners.isEmpty()) {var p=owners.remove();if(p.depth()<6)for(var d:Direction.values()){var n=p.pos().relative(d);if(ownershipLeaves.contains(n)&&p.depth()+1<otherDistance.getOrDefault(n,99)){otherDistance.put(n,p.depth()+1);owners.add(new Probe(n,p.depth()+1,0));}}return true;}
                for(var e:leaves.entrySet())if(crownDistance.get(e.getKey())<otherDistance.getOrDefault(e.getKey(),99))remove(e.getKey(),e.getValue());
                phase=Phase.DONE;return true;
            }
            if(phase==Phase.CORRIDOR&&column==null){phase=Phase.PLANTS;return true;}
            if(phase==Phase.PLANTS&&plants.isEmpty()){phase=Phase.SEEK;return true;}
            if(phase==Phase.SEEK&&seek.isEmpty()){seedIterator=seeds.iterator();phase=Phase.WOOD;startTree();return true;}
            if(phase==Phase.WOOD&&woody.isEmpty()){for(var p:tree.keySet())if(!tree.containsKey(p.below()))roots.add(p.below());phase=Phase.ROOT;return true;}
            if(phase==Phase.ROOT&&roots.isEmpty()) {
                if(rooted&&hasLeaves){for(var e:tree.entrySet()){logs.add(e.getKey());remove(e.getKey(),e.getValue());}trees++;}else if(!tree.isEmpty())skipped++;
                phase=Phase.WOOD;startTree();return true;
            }
            if(phase==Phase.CROWN&&crown.isEmpty()) {
                ownershipLeaves.addAll(leaves.keySet());
                for(var e:leaves.entrySet())neighborFrom(e.getKey(),0,leafDistance(e.getValue()));
                phase=Phase.NEIGHBOR;return true;
            }
            if(phase==Phase.NEIGHBOR&&neighbor.isEmpty()){for(var p:externalLogs){otherDistance.put(p,0);owners.add(new Probe(p,0,0));}phase=Phase.OWNERSHIP;return true;}
            if(done())return true;
            BlockPos pos=switch(phase){case CORRIDOR->columnPos();case PLANTS->plants.peek();case SEEK->seek.peek().pos();case WOOD->woody.peek();case ROOT->roots.peek();case CROWN->crown.peek().pos();case NEIGHBOR->neighbor.peek().pos();default->throw new IllegalStateException();};
            BlockState state=reader.apply(pos);if(state==null)return false;
            require(++reads<=MAX_READS,"植被扫描超过 1200 万读格，请分段施工");
            int flags=traits.computeIfAbsent(state,s->s.isAir()?0:(wood(s)?1:leaf(s)?2:plant(s)?4:0));
            switch(phase) {
                case CORRIDOR->{if(flags==1)seeds.add(pos);else if(flags==2){remove(pos,state);seekNeighbors(pos,0,leafDistance(state));}else if(flags==4)addPlant(pos,state);if(++y>column.getValue()[1])nextColumn();}
                case PLANTS->{plants.remove();if(flags==4)addPlant(pos,state);require(plantSeen.size()<=MAX_PROBES,"植被竖向延伸范围过大");}
                case SEEK->{var probe=seek.remove();if(flags==1)seeds.add(pos);else if(flags==2&&leafDistance(state)<=probe.distance())seekNeighbors(pos,probe.depth(),leafDistance(state));}
                case WOOD->{
                    woody.remove();if(flags==2){hasLeaves=true;break;}if(flags!=1)break;
                    require(Math.abs(pos.getX()-origin.getX())<=64&&Math.abs(pos.getZ()-origin.getZ())<=64&&Math.abs(pos.getY()-origin.getY())<=96,"树木超出整树搜索范围（水平 64／竖向 96 格），尚未施工，请分段或手动处理巨树");
                    tree.put(pos,state);processedWood.add(pos);require(tree.size()<=MAX_WOOD,"单棵相连树干／根系超过 8192 格，尚未施工");
                    for(var d:NEIGHBORS){var n=pos.offset(d);if(woodSeen.add(n))woody.add(n);}
                }
                case ROOT->{roots.remove();rooted|=ground(state);}
                case CROWN->{var probe=crown.remove();if(flags==1&&!logs.contains(pos))externalLogs.add(pos);if(flags==2&&probe.depth()<=6){leaves.put(pos,state);for(var d:Direction.values())queueCrown(pos.relative(d),probe.depth()+1);}}
                case NEIGHBOR->{var probe=neighbor.remove();if(flags==1&&!logs.contains(pos))externalLogs.add(pos);else if(flags==2&&leafDistance(state)<=probe.distance()){ownershipLeaves.add(pos);neighborFrom(pos,probe.depth(),leafDistance(state));}}
                default->throw new IllegalStateException();
            }
            return true;
        }
        BlockState cleared(BlockPos pos,BlockState state){return removals.containsKey(pos)?replacement(removals.get(pos)):state;}
        Result result(){require(done(),"植被扫描尚未结束");return new Result(removals,trees,skipped);}
        void finish(){finish(plan);}
        void finish(RailPlan target) {
            result().apply(target,false);
        }
    }
    static void verify(net.minecraft.server.level.ServerLevel level,RailPlan plan) {
        require(!plan.vegetation().enabled()||plan.vegetationPrepared,"清理植被须通过分批施工队列扫描");
        // Adaptive builds use the saved survey, including its clearing list.
        // Undo snapshots still capture the live blocks immediately before writes.
        if(plan.vegetationFromSurvey)return;
        for(var e:plan.vegetationBefore.entrySet())require(level.getBlockState(e.getKey()).equals(e.getValue()),"扫描后植被已变化，尚未施工，请重新提交："+e.getKey().toShortString());
    }
}
