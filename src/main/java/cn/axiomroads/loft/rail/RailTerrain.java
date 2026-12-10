package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Shared immutable survey and structural-template choices. No live world in Selection. */
public final class RailTerrain {
    public enum Kind { BED, FILL, BRIDGE, CUT, TUNNEL, UNKNOWN }
    public record Segment(Kind kind,double start,double end) {}
    public record Config(RailTemplate bridge,RailTemplate tunnel,int clearance,RailTemplate earthworks,RailTemplate portal,RailTemplate pier,int pierSpacing,int pierMin,int pierMax,int embed,int slopeRise) {
        public Config(RailTemplate bridge,RailTemplate tunnel,int clearance){this(bridge,tunnel,clearance,null,null,null,24,2,64,2);}
        public Config(RailTemplate bridge,RailTemplate tunnel,int clearance,RailTemplate earthworks,RailTemplate portal,RailTemplate pier,int pierSpacing,int pierMin,int pierMax,int embed){this(bridge,tunnel,clearance,earthworks,portal,pier,pierSpacing,pierMin,pierMax,embed,0);}
        public Config {
            require(clearance>=4&&clearance<=16,"地形净空高度必须为 4～16 格");
            require(pierSpacing>=1&&pierSpacing<=256&&pierMin>=0&&pierMax>=Math.max(1,pierMin)&&pierMax<=384&&embed>=0&&embed<=64,"桥柱间距／最小最大高度／入土深度无效");
            require(slopeRise>=0&&slopeRise<=16,"护坡外扩高度须为 1～16 格，或 0 按模板自动计算");
        }
        public void write(FriendlyByteBuf b){for(var t:new RailTemplate[]{bridge,tunnel,earthworks,portal,pier}){b.writeBoolean(t!=null);if(t!=null)t.write(b);}b.writeVarInt(clearance);b.writeVarInt(pierSpacing);b.writeVarInt(pierMin);b.writeVarInt(pierMax);b.writeVarInt(embed);b.writeVarInt(slopeRise);}
        public static Config read(FriendlyByteBuf b){var slots=new RailTemplate[5];for(int i=0;i<5;i++)slots[i]=b.readBoolean()?RailTemplate.read(b):null;return new Config(slots[0],slots[1],b.readVarInt(),slots[2],slots[3],slots[4],b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt());}
        public boolean extras(){return earthworks!=null||portal!=null||pier!=null;}
        public void validate(RailRequest request) {
            for(var t:new RailTemplate[]{bridge,tunnel,earthworks,portal,pier})if(t!=null) {
                alignment(request.base(),t);
                for(var s:t.seeds()) {
                    RailStructures.validateSeed(s);
                }
            }
            for(var t:new RailTemplate[]{earthworks,portal,pier})if(t!=null)RailTerrainWorks.validate(t);
        }
    }
    /** Translation in the ordinary bed's path frame; source clipboard remains intact. */
    public record Alignment(double lateral,double height) {
        static final Alignment NONE=new Alignment(0,0);
    }
    private record Marker(double x,double y,Block block) {}
    static double center(RailTemplate t){var m=markers(t);require(!m.isEmpty(),"模板需要轨道标记");return (m.getFirst().x()+m.getLast().x())/2;}
    static double railHeight(RailTemplate t){return markers(t).stream().mapToDouble(Marker::y).min().orElseThrow();}
    private static List<Marker> markers(RailTemplate t) {
        var columns=new HashMap<String,Marker>();
        for(var s:t.seeds())if(s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock) {
            var marker=new Marker(s.x()-t.pivot()+s.offsetX(),s.y()+s.offsetY(),s.state().getBlock());
            var previous=columns.putIfAbsent(s.x()+":"+s.y(),marker);
            require(previous==null||previous.equals(marker),"模板「"+t.name()+"」同一轨道列的材质或微调位置不一致");
        }
        return columns.values().stream().sorted(Comparator.comparingDouble(Marker::x).thenComparingDouble(Marker::y)).toList();
    }
    public static Alignment alignment(RailTemplate base,RailTemplate template) {
        var reference=markers(base);var source=markers(template);
        String prefix="模板「"+template.name()+"」无法自动对齐：";
        require(!source.isEmpty(),prefix+"需要 Create／RailX 直轨标记");
        require(!reference.isEmpty()&&reference.size()==source.size(),prefix+"轨道股数须与普通路基一致");
        double dx=reference.getFirst().x()-source.getFirst().x(),dy=reference.getFirst().y()-source.getFirst().y();
        for(int i=0;i<reference.size();i++) {
            var a=reference.get(i);var b=source.get(i);
            require(a.block()==b.block(),prefix+"第 "+(i+1)+" 股轨道材质须与普通路基一致（按左至右对应）");
            require(Math.abs(a.x()-b.x()-dx)<1e-6,prefix+"各股轨道的线间距须与普通路基一致");
            require(Math.abs(a.y()-b.y()-dy)<1e-6,prefix+"各股轨道之间的相对高差须与普通路基一致");
        }
        return new Alignment(dx,dy);
    }
    public record Selection(Config config,List<Segment> segments,RailTerrainSurface surface) {
        public Selection(Config config,List<Segment> segments){this(config,segments,RailTerrainSurface.EMPTY);}
        public Selection {segments=List.copyOf(segments);require(!segments.isEmpty()&&segments.size()<=4001,"地形区段数量无效");}
        public Kind at(double s) {for(var e:segments)if(s<e.end()-1e-8)return e.kind();return segments.getLast().kind();}
        public RailTemplate template(RailTemplate base,double s) {return switch(at(s)){case BRIDGE->config.bridge();case TUNNEL->config.tunnel();default->base;};}
        public void validate() {
            for(var s:segments) {
                require(s.kind()!=Kind.UNKNOWN,"地形结果尚未完成相邻区段归并，请重新勘测");
                require(s.kind()!=Kind.CUT&&s.kind()!=Kind.FILL||config.earthworks()!=null,"里程 "+(int)s.start()+"～"+(int)s.end()+" 需要挖填方，请保存合并挖填方模板并重新勘测");
                require(s.kind()!=Kind.BRIDGE||config.bridge()!=null,"请保存桥梁模板，或调整悬空区段");
                require(s.kind()!=Kind.TUNNEL||config.tunnel()!=null,"请保存隧道模板，或调整山体区段");
            }
        }
        public String summary(){var text=new StringJoiner("，");for(var k:Kind.values()){double len=segments.stream().filter(s->s.kind()==k).mapToDouble(s->s.end()-s.start()).sum();if(len>0)text.add(label(k)+" "+Math.round(len)+"m");}return text.toString();}
    }
    public static String label(Kind k){return switch(k){case BED->"路基";case FILL->"填方";case BRIDGE->"桥梁";case CUT->"挖方";case TUNNEL->"隧道";case UNKNOWN->"未确定";};}
    static List<Segment> segments(List<Kind> kinds,double length) {
        return segments(kinds,length,new BitSet());
    }
    private record Run(Kind kind,int start,int end) {int size(){return end-start;}}
    private static List<Run> runs(List<Kind> kinds) {
        var result=new ArrayList<Run>();
        for(int start=0;start<kinds.size();) {int end=start+1;while(end<kinds.size()&&kinds.get(end)==kinds.get(start))end++;result.add(new Run(kinds.get(start),start,end));start=end;}
        return result;
    }
    private static Kind neighbour(List<Run> runs,int index) {
        if(runs.size()==1)return Kind.BED;
        if(index==0)return runs.get(1).kind();
        if(index==runs.size()-1)return runs.get(index-1).kind();
        var before=runs.get(index-1);var after=runs.get(index+1);
        return before.size()>=after.size()?before.kind():after.kind();
    }
    static List<Segment> segments(List<Kind> kinds,double length,BitSet water) {
        require(!kinds.isEmpty()&&Double.isFinite(length)&&length>0,"地形分类长度无效");
        var copy=new ArrayList<>(kinds);double step=length/kinds.size();
        for(int i=water.nextSetBit(0);i>=0&&i<copy.size();i=water.nextSetBit(i+1))copy.set(i,Kind.BRIDGE);
        // Unknown intervals inherit a neighbouring style, never an unknown style.
        var original=runs(copy);
        for(int i=0;i<original.size();i++)if(original.get(i).kind()==Kind.UNKNOWN) {
            var run=original.get(i);Collections.fill(copy.subList(run.start(),run.end()),neighbour(original,i));
        }
        // Recompute after each merge; run count strictly decreases (no oscillation).
        while(true) {
            var current=runs(copy);if(current.size()==1)break;
            int chosen=-1;
            for(int i=0;i<current.size();i++) {
                var run=current.get(i);int wet=water.nextSetBit(run.start());
                if(run.size()*step>=5-1e-8||wet>=0&&wet<run.end())continue;
                if(chosen<0||run.size()<current.get(chosen).size())chosen=i;
            }
            if(chosen<0)break;
            var run=current.get(chosen);Collections.fill(copy.subList(run.start(),run.end()),neighbour(current,chosen));
        }
        return runs(copy).stream().map(r->new Segment(r.kind(),r.start()*step,r.end()*step)).toList();
    }
    /** Incremental full-width vertical columns; server owns loading/time budget. */
    static final class Scan {
        final RailPath path;final RailRequest request;final Config config;final int count,left,right,low,high,railY,roof,coreLeft,coreRight;
        final List<Kind> kinds=new ArrayList<>();long hash=0xcbf29ce484222325L;int reads,index,x,y;
        final BitSet water=new BitSet();int columnHigh;boolean columnStarted;
        final Map<Long,RailTerrainSurface.Column> surfaces=new LinkedHashMap<>();
        final List<RailTerrainSurface.Probe> extras;int extraIndex,top=Integer.MIN_VALUE;boolean extraMode;
        final Map<Long,RailTerrainSurface.Probe> coverage=new HashMap<>();
        private int coordinateIndex=-1,coordinateX=Integer.MIN_VALUE;
        private int worldX,worldY,worldZ;int coordinateCalculations;
        private boolean columnWaterMarked;
        private record Traits(boolean solid,boolean unsafe,boolean water,boolean fluid) {}
        private final Map<net.minecraft.world.level.block.state.BlockState,Traits> traits=new IdentityHashMap<>();
        boolean slopeExtension;
        int ground;boolean columnBlocked,columnCover=true,blocked,covered=true,deep,shallow,special;
        Scan(RailRequest r,RailPlan reference,Config c) {
            request=r;path=reference.path;config=c;c.validate(r);count=(int)Math.ceil(path.length());
            int l=(int)Math.floor(-r.base().pivot()),rightBound=(int)Math.ceil(r.base().width()-r.base().pivot()-1);
            for(var t:new RailTemplate[]{c.bridge(),c.tunnel()})if(t!=null){
                var shift=alignment(r.base(),t);
                l=Math.min(l,(int)Math.floor(shift.lateral()-t.pivot()));
                rightBound=Math.max(rightBound,(int)Math.ceil(shift.lateral()+t.width()-t.pivot()-1));
            }
            coreLeft=l;coreRight=rightBound;
            int bottom=-16,upper=0;
            for(var t:new RailTemplate[]{c.earthworks(),c.portal(),c.pier()})if(t!=null) {
                var shift=alignment(r.base(),t);
                double radius=Math.max(Math.abs(shift.lateral()-t.pivot()-center(r.base())),Math.abs(shift.lateral()+t.width()-t.pivot()-1-center(r.base())));
                l=Math.min(l,(int)Math.floor(center(r.base())-radius)-1);rightBound=Math.max(rightBound,(int)Math.ceil(center(r.base())+radius)+1);
                bottom=Math.min(bottom,(int)Math.floor(shift.height())-1);upper=Math.max(upper,(int)Math.ceil(shift.height()+t.height()));
            }
            if(c.pier()!=null)bottom=Math.min(bottom,-c.pierMax()-c.embed()-2);
            left=l;right=rightBound;
            railY=(int)Math.floor(railHeight(r.base()));
            roof=railY+c.clearance();low=bottom;high=Math.max(roof+4,upper);x=left;y=low;ground=low-1;
            require((double)count*((long)right-left+1)*((long)high-low+1)<=12_000_000,"地形勘测超过 1200 万读格，请缩小模板或分段施工");
            extras=new ArrayList<>(c.extras()?RailTerrainSurface.probes(path,left,right,low,high):List.of());
        }
        boolean done(){return index==count&&extraIndex==extras.size();}
        BlockPos position(){
            if(extraMode){var probe=extras.get(extraIndex);return new BlockPos(probe.x(),y,probe.z());}
            if(coordinateIndex!=index||coordinateX!=x) {
                var p=path.offset((index+.5)*path.length()/count,x,0);
                worldX=(int)Math.floor(p.x()+1e-7);worldY=(int)Math.floor(p.y()+1e-7);worldZ=(int)Math.floor(p.z()+1e-7);
                coordinateIndex=index;coordinateX=x;coordinateCalculations++;
            }
            // Metre-spaced samples may land exactly on voxel boundaries. Suppress
            // sub-ULP world-coordinate interpolation noise instead of skipping a
            // column when two consecutive stations round to the same prior cell.
            return new BlockPos(worldX,worldY+y,worldZ);
        }
        void read(ServerLevel level) {
            read(level,level::getBlockState);
        }
        void read(ServerLevel level,java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> reader) {
            require(step(level,reader),"地形读取尚未就绪");
        }
        /** A deferred chunk load leaves this exact voxel pending. */
        boolean step(ServerLevel level,java.util.function.Function<BlockPos,net.minecraft.world.level.block.state.BlockState> reader) {
            var pos=position();
            var state=reader.apply(pos);if(state==null)return false;
            if(!columnStarted) {
                columnWaterMarked=false;
                columnHigh=extraMode?extras.get(extraIndex).high():high;
                if(config.earthworks()!=null) {
                    int ceiling=level.getHeight(Heightmap.Types.WORLD_SURFACE,pos.getX(),pos.getZ())-1;
                    columnHigh=Math.max(columnHigh,extraMode?ceiling:ceiling-(pos.getY()-y));
                }
                columnStarted=true;
            }
            require(++reads<=12_000_000,"地形勘测超过 1200 万读格，请分段施工");
            hash=(hash^pos.asLong())*0x100000001b3L;hash=(hash^Block.getId(state))*0x100000001b3L;
            var flags=traits.computeIfAbsent(state,s->new Traits(!s.isAir()&&s.getFluidState().isEmpty()&&!s.canBeReplaced(),s.hasBlockEntity()||s.getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock,s.getFluidState().is(FluidTags.WATER),!s.getFluidState().isEmpty()));
            boolean solid=flags.solid();
            // Keep the ground datum within the original survey band. Detached
            // overhead blocks are cleared, not mistaken for the embankment ground.
            int terrainHigh=extraMode?extras.get(extraIndex).high():high;
            if(solid&&y<=terrainHigh)top=Math.max(top,pos.getY());
            boolean unsafe=flags.unsafe();
            if(extraMode) {
                var probe=extras.get(extraIndex);if(unsafe&&!slopeExtension)kinds.set(Math.clamp((int)(probe.station()*count/path.length()),0,count-1),Kind.UNKNOWN);
                if(flags.water()&&!columnWaterMarked) {
                    var center=path.at(probe.station());var tangent=path.frame(probe.station(),0,0,false,0).tangent();
                    double lateral=((probe.x()+.5-center.x())*tangent.z()-(probe.z()+.5-center.z())*tangent.x())/tangent.horizontal();
                    if(y<center.y()+railY&&lateral>=coreLeft-.5&&lateral<=coreRight+.5){markWater(pos,probe.station());columnWaterMarked=true;}
                }
                if(++y<=columnHigh)return true;
                recordSurface(probe.x(),probe.z(),probe.low(),columnHigh,top);recordCoverage(probe);top=Integer.MIN_VALUE;columnStarted=false;extraIndex++;advanceExtra();return true;
            }
            if(unsafe)special=true;
            if(y<railY&&x>=coreLeft&&x<=coreRight&&flags.water()&&!columnWaterMarked){markWater(pos,(index+.5)*path.length()/count);columnWaterMarked=true;}
            if(y<0&&solid)ground=y;
            if(y>=railY+1&&y<roof&&(solid||flags.fluid()))columnBlocked=true;
            if(y>=roof&&y<=high&&!solid)columnCover=false;
            if(++y<=columnHigh)return true;
            recordSurface(pos.getX(),pos.getZ(),pos.getY()-(columnHigh-low),pos.getY(),top);top=Integer.MIN_VALUE;columnStarted=false;
            recordCoverage(new RailTerrainSurface.Probe(pos.getX(),pos.getZ(),pos.getY()-columnHigh+low,pos.getY()-columnHigh+high,(index+.5)*path.length()/count));
            if(x>=coreLeft&&x<=coreRight){blocked|=columnBlocked;covered&=columnCover;deep|=ground< -4;shallow|=ground< -1;}
            y=low;ground=low-1;columnBlocked=false;columnCover=true;
            if(++x<=right)return true;
            kinds.add(special?Kind.UNKNOWN:blocked?(covered?Kind.TUNNEL:Kind.CUT):deep?Kind.BRIDGE:shallow?Kind.FILL:Kind.BED);
            index++;x=left;blocked=false;covered=true;deep=false;shallow=false;special=false;
            if(index==count){extraMode=true;advanceExtra();}
            return true;
        }
        private void recordSurface(int x,int z,int low,int high,int top){long key=RailTerrainSurface.key(x,z);var old=surfaces.get(key);surfaces.put(key,new RailTerrainSurface.Column(x,z,old==null?low:Math.min(old.low(),low),old==null?high:Math.max(old.high(),high),old==null?top:Math.max(old.top(),top)));}
        private void markWater(BlockPos pos,double station) {
            var p=path.at(station);var t=path.frame(station,0,0,false,0).tangent();double horizontal=t.horizontal();
            double center=station+((pos.getX()+.5-p.x())*t.x()+(pos.getZ()+.5-p.z())*t.z())/horizontal;
            double extent=.5*(Math.abs(t.x())+Math.abs(t.z()))/horizontal,scale=count/path.length();
            int from=Math.clamp((int)Math.floor((center-extent+1e-7)*scale),0,count-1);
            int to=Math.clamp((int)Math.ceil((center+extent-1e-7)*scale),from+1,count);
            water.set(from,to);
        }
        private void advanceExtra(){
            while(extraIndex<extras.size()&&covered(extras.get(extraIndex)))extraIndex++;
            if(extraIndex<extras.size())y=extras.get(extraIndex).low();
        }
        boolean covered(RailTerrainSurface.Probe p){var old=coverage.get(RailTerrainSurface.key(p.x(),p.z()));return old!=null&&old.low()<=p.low()&&old.high()>=p.high();}
        private void recordCoverage(RailTerrainSurface.Probe p) {
            long key=RailTerrainSurface.key(p.x(),p.z());var old=coverage.get(key);
            coverage.put(key,new RailTerrainSurface.Probe(p.x(),p.z(),old==null?p.low():Math.min(p.low(),old.low()),old==null?p.high():Math.max(p.high(),old.high()),p.station()));
        }
        void extend(List<RailTerrainSurface.Probe> probes) {
            require(done(),"上一轮护坡勘测尚未完成");extras.addAll(probes);extraMode=true;slopeExtension=true;advanceExtra();
        }
        Selection selection(){require(done(),"地形勘测未完成");return new Selection(config,segments(kinds,path.length(),water),new RailTerrainSurface(surfaces));}
    }
}
