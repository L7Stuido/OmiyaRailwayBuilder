package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.level.Level;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Immutable, directed native curve references. Server validation compares both ends before any writes. */
public record RailExistingRoute(List<Edge> edges) {
    static final RailExistingRoute EMPTY=new RailExistingRoute(List.of());
    public record Edge(BlockPos from,BlockPos to,V start,V end,V a,V b,V upA,V upB,double handle,BlockState state,BlockState endState,String material,boolean straight) {
        public Edge {
            start=canonical(start);end=canonical(end);a=canonical(a);b=canonical(b);
            upA=canonical(upA);upB=canonical(upB);
            require(!from.equals(to)&&start.finite()&&end.finite()&&start.distance(end)<=256
                &&start.distance(RailPlan.point(from.getCenter()))<=3&&end.distance(RailPlan.point(to.getCenter()))<=3,
                "既有轨道端点无效");
            for(var vector:List.of(a,b,upA,upB))require(vector.finite()&&Math.abs(vector.length()-1)<.0001,"既有轨道方向无效");
            require(Double.isFinite(handle)&&handle>=0&&handle<=256,"既有曲线手柄超限");
        }
        // DoubleTag normalizes negative zero. Keep live and deserialized signatures identical.
        private static V canonical(V v){return new V(v.x()+0.0,v.y()+0.0,v.z()+0.0);}
        private double polygonLength(){return 2*handle+start.add(a.mul(handle)).distance(end.add(b.mul(handle)));}
        static Edge read(Level level,BezierConnection c){return read(level::getBlockState,c);}
        static Edge read(java.util.function.Function<BlockPos,BlockState> state,BezierConnection c){
            var from=c.bePositions.getFirst();var to=c.bePositions.getSecond();
            // Create renders the primary connection. Its radius can differ when the two axes are swapped.
            return new Edge(from,to,RailPlan.point(c.starts.getFirst()),RailPlan.point(c.starts.getSecond()),
                RailPlan.point(c.axes.getFirst()),RailPlan.point(c.axes.getSecond()),RailPlan.point(c.normals.getFirst()),
                RailPlan.point(c.normals.getSecond()),(c.primary?c:c.secondary()).getHandleLength(),state.apply(from),
                state.apply(to),c.getMaterial().id.toString(),false);
        }
        V entry(){return start.sub(a.mul(.5));}
        V exit(){return end.sub(b.mul(.5));}
        Edge reversed(){return new Edge(to,from,end,start,b,a,upB,upA,handle,endState,state,material,straight);}
        private void sample(List<V> points,List<V> normals){
            append(points,normals,entry(),upA);
            var p1=start.add(a.mul(handle));var p2=end.add(b.mul(handle));
            int count=Math.max(4,(int)Math.ceil((handle*2+p1.distance(p2))*4));
            for(int i=0;i<=count;i++){
                double u=(double)i/count;
                var left=start.lerp(p1,u).lerp(p1.lerp(p2,u),u);
                var right=p1.lerp(p2,u).lerp(p2.lerp(end,u),u);
                append(points,normals,left.lerp(right,u),upA.lerp(upB,u).unit());
            }
            append(points,normals,exit(),upB);
        }
    }
    public RailExistingRoute {
        edges=List.copyOf(edges);
        require(edges.size()<=512,"单次补网最多 512 段原生曲线");
        double budget=0,sampleBudget=0;Edge previous=null;
        Set<BlockPos> nodes=new HashSet<>();
        for(var edge:edges){
            require(nodes.add(edge.from()),"补网区间包含回环，请分段选择");
            if(previous!=null)require(previous.to().equals(edge.from())&&previous.exit().distance(edge.entry())<.001
                &&previous.b().dot(edge.a())<-.999,"轨道节点未沿相同股道连续通过");
            sampleBudget+=edge.polygonLength();require(sampleBudget<=8192,"补网曲线采样规模超限");
            budget+=edge.start().distance(edge.end())+1;
            require(budget<=4001,"补网区间超过 4000 米");
            previous=edge;
        }
        if(previous!=null)require(nodes.add(previous.to()),"请拆分闭合的补网区间");
    }
    public boolean active(){return !edges.isEmpty();}
    boolean sameAlignment(RailExistingRoute other){
        if(edges.size()!=other.edges.size())return false;
        for(int i=0;i<edges.size();i++){
            var a=edges.get(i);var b=other.edges.get(i);
            if(!a.from.equals(b.from)||!a.to.equals(b.to)||!a.material.equals(b.material)||a.straight!=b.straight
                ||a.start.distance(b.start)>.001||a.end.distance(b.end)>.001||Math.abs(a.handle-b.handle)>.001
                ||a.a.distance(b.a)>1e-5||a.b.distance(b.b)>1e-5||a.upA.distance(b.upA)>1e-5||a.upB.distance(b.upB)>1e-5)return false;
        }
        return true;
    }
    /** Join open chains at physical degree-two nodes before spacing their masts. */
    static void joinContinuations(List<RailExistingRoute> routes,java.util.function.Predicate<BlockPos> branched){
        var neighbours=new HashMap<BlockPos,Set<BlockPos>>();
        for(var route:routes)for(var edge:route.edges){
            neighbours.computeIfAbsent(edge.from,k->new HashSet<>()).add(edge.to);
            neighbours.computeIfAbsent(edge.to,k->new HashSet<>()).add(edge.from);
        }
        for(int i=0;i<routes.size();i++){
            var chain=routes.get(i);
            for(int j=i+1;j<routes.size();j++){
                var other=routes.get(j);
                boolean joined=false;
                for(boolean prepend:List.of(false,true)){
                    var tip=prepend?chain.edges.getFirst().reversed():chain.edges.getLast();
                    if(neighbours.get(tip.to).size()!=2||branched.test(tip.to))continue;
                    var forward=other.edges.getFirst();var reverse=other.edges.getLast().reversed();
                    var next=tip.to.equals(forward.from)?forward:reverse;
                    if(!tip.to.equals(next.from)||tip.b.dot(next.a)>-.999||tip.exit().distance(next.entry())>=.001||tip.upB.dot(next.upA)<.999)continue;
                    var extension=next==forward?other.edges:other.edges.reversed().stream().map(Edge::reversed).toList();
                    var edges=new ArrayList<Edge>();
                    if(prepend)edges.addAll(extension.reversed().stream().map(Edge::reversed).toList());
                    edges.addAll(chain.edges);
                    if(!prepend)edges.addAll(extension);
                    if(edges.getFirst().from.equals(edges.getLast().to)||edges.size()>512
                        ||edges.stream().mapToDouble(e->e.start.distance(e.end)+1).sum()>4001
                        ||edges.stream().mapToDouble(Edge::polygonLength).sum()>8192
                        ||edges.stream().map(Edge::from).distinct().count()!=edges.size()
                        ||edges.stream().anyMatch(e->e.from.equals(edges.getLast().to)))continue;
                    chain=new RailExistingRoute(edges);routes.set(i,chain);routes.remove(j);joined=true;break;
                }
                if(joined)j=i;
            }
        }
    }
    private static void append(List<V> points,List<V> normals,V p,V n){
        if(points.isEmpty()||points.getLast().distance(p)>1e-7){points.add(p);normals.add(n);}
    }
    RailPath geometry(){return geometry(false);}
    RailPath geometry(boolean reverse){
        require(active(),"请先选择补网区间");
        var points=new ArrayList<V>();var normals=new ArrayList<V>();
        for(var edge:edges)edge.sample(points,normals);
        if(reverse){Collections.reverse(points);Collections.reverse(normals);}
        return RailPath.sampled(points,normals);
    }
    static TrackBlockEntity node(Level level,BlockPos pos){
        require(level.hasChunkAt(pos),"轨道区块尚未加载，请分段选取："+pos.toShortString());
        require(level.getBlockEntity(pos) instanceof TrackBlockEntity,"请选择真实曲线轨道节点："+pos.toShortString());
        return (TrackBlockEntity)level.getBlockEntity(pos);
    }
    private static boolean ordinary(Level level,BlockPos pos){
        return level.hasChunkAt(pos)&&level.getBlockState(pos).getBlock() instanceof com.simibubi.create.content.trains.track.TrackBlock
            &&!(level.getBlockState(pos).getBlock() instanceof com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlock);
    }
    private static BlockPos step(BlockPos from,BlockPos to){
        var d=to.subtract(from);int n=Math.max(Math.abs(d.getX()),Math.abs(d.getZ()));
        require(n>0&&Math.abs(d.getY())<=n,"普通轨道区间方向无效");
        var step=new BlockPos(Integer.signum(d.getX()),Integer.signum(d.getY()),Integer.signum(d.getZ()));
        require(step.multiply(n).equals(d),"普通轨道区间须沿同一原生轨轴，请在转弯或变坡处分段");return step;
    }
    private static int cells(BlockPos from,BlockPos to){return Math.max(Math.abs(to.getX()-from.getX()),Math.abs(to.getZ()-from.getZ()));}
    private static Edge straight(Level level,BlockPos from,BlockPos to){
        var direction=step(from,to);int count=cells(from,to);require(count<=128,"普通直轨参考段超限");
        var axis=RailPlan.point(net.minecraft.world.phys.Vec3.atLowerCornerOf(direction)).unit();
        var initial=level.getBlockState(from);V a=null,b=null,up=null,lastUp=null;
        for(int i=0;i<=count;i++){
            var pos=from.offset(direction.multiply(i));
            require(ordinary(level,pos),"轨道不连续或区块未加载："+pos.toShortString());
            var state=level.getBlockState(pos);var track=(com.simibubi.create.content.trains.track.ITrackBlock)state.getBlock();
            var axes=track.getTrackAxes(level,pos,state);
            require(state.getBlock()==initial.getBlock()&&axes.size()==1&&Math.abs(RailPlan.point(axes.getFirst()).unit().dot(axis))>1-1e-8,"普通直轨材质或方向变化，请分段选取："+pos.toShortString());
            if(i!=0&&i!=count)require(!(level.getBlockEntity(pos) instanceof TrackBlockEntity node)||node.getConnections().isEmpty(),"区间内存在曲线分支，请在节点处分段");
            var center=RailPlan.point(pos.getBottomCenter()).add(new V(0,track.getElevationAtCenter(level,pos,state),0));
            var normal=RailPlan.point(track.getUpNormal(level,pos,state)).unit();
            if(i==0){a=center;up=normal;}
            require(center.distance(a.add(RailPlan.point(net.minecraft.world.phys.Vec3.atLowerCornerOf(direction)).mul(i)))<1e-5&&normal.dot(up)>1-1e-6,"轨道高程或倾角变化，请分段选取");
            b=center;lastUp=normal;
        }
        var start=a.add(axis.mul(.5));var end=b.sub(axis.mul(.5));
        return new Edge(from,to,start,end,axis,axis.mul(-1),up,lastUp,start.distance(end)/3,initial,level.getBlockState(to),initial.getBlockHolder().unwrapKey().orElseThrow().location().toString(),true);
    }
    private static RailExistingRoute straightBetween(Level level,BlockPos start,BlockPos end){
        var direction=step(start,end);int count=cells(start,end);require(count<=4000,"补网区间超过 4000 米");var result=new ArrayList<Edge>();
        for(int i=0;i<count;i+=96){
            var from=start.offset(direction.multiply(i));var to=start.offset(direction.multiply(Math.min(count,i+96)));
            if(i>0)require(!(level.getBlockEntity(from) instanceof TrackBlockEntity node)||node.getConnections().isEmpty(),"请在曲线分支处拆分区间");
            result.add(straight(level,from,to));
        }
        return new RailExistingRoute(result);
    }
    void referencePositions(java.util.function.Consumer<BlockPos> add){
        for(var e:edges){
            add.accept(e.from());add.accept(e.to());
            if(e.straight){var step=step(e.from,e.to);for(int i=1;i<cells(e.from,e.to);i++)add.accept(e.from.offset(step.multiply(i)));}
        }
    }
    static RailExistingRoute between(Level level,BlockPos start,BlockPos end){
        require(!start.equals(end),"补网起终点必须不同");
        if(ordinary(level,start)&&ordinary(level,end)&&(!(level.getBlockEntity(start) instanceof TrackBlockEntity s)||s.getConnections().isEmpty()
            ||!(level.getBlockEntity(end) instanceof TrackBlockEntity e)||e.getConnections().isEmpty()))return straightBetween(level,start,end);
        node(level,start);
        record Walk(BlockPos at,Walk parent,Edge edge,int depth,double length){}
        var queue=new ArrayDeque<Walk>();queue.add(new Walk(start,null,null,0,0));
        RailExistingRoute selected=null;int explored=0;
        while(!queue.isEmpty()){
            var walk=queue.removeFirst();if(walk.depth()>=512)continue;
            var be=node(level,walk.at());
            for(var curve:be.getConnections().values()){
                var next=curve.bePositions.getSecond();
                if(walk.parent()!=null&&walk.parent().at().equals(next)||!level.hasChunkAt(next))continue;
                double length=walk.length()+curve.getLength()+1;if(length>4001)continue;
                boolean loop=false;for(var parent=walk;parent!=null;parent=parent.parent())if(parent.at().equals(next)){loop=true;break;}
                if(loop)continue;
                require(++explored<=2048,"沿线分岔较多，请用「经此股道」分段选取");
                var edge=Edge.read(level,curve);
                if(walk.edge()!=null&&(walk.edge().exit().distance(edge.entry())>=.001||walk.edge().b().dot(edge.a())>=-.999))continue;
                var reverse=node(level,next).getConnections().get(walk.at());
                require(reverse!=null&&reverse.equalsSansMaterial(curve.secondary()),"轨道连接不完整："+next.toShortString());
                var branch=new Walk(next,walk,edge,walk.depth()+1,length);
                if(!next.equals(end)){queue.addLast(branch);continue;}
                require(selected==null,"有多条可达股道，请先右键目标股的中间节点，选择「经此股道」");
                var edges=new ArrayList<Edge>();
                for(var p=branch;p.edge()!=null;p=p.parent())edges.add(p.edge());
                Collections.reverse(edges);selected=new RailExistingRoute(edges);
            }
        }
        if(selected==null&&ordinary(level,start)&&ordinary(level,end))return straightBetween(level,start,end);
        require(selected!=null,"未找到连续区间。请在道岔处分段，并检查沿线区块是否已加载");
        return selected;
    }
    void verify(Level level){
        for(var edge:edges){
            if(edge.straight()){
                require(edge.equals(straight(level,edge.from(),edge.to())),"普通直轨已变化，请重新识别");
                if(edge!=edges.getFirst())require(!(level.getBlockEntity(edge.from()) instanceof TrackBlockEntity n)||n.getConnections().isEmpty(),"区间内新增了曲线分支");
                continue;
            }
            var source=node(level,edge.from());
            // Named native edges identify the selected outlet even at a turnout.
            var curve=source.getConnections().get(edge.to());
            var reverse=node(level,edge.to()).getConnections().get(edge.from());
            require(curve!=null&&reverse!=null&&reverse.equalsSansMaterial(curve.secondary())&&
                edge.equals(Edge.read(level,curve)),"补网参考轨道已变化，请重新识别："+edge.from().toShortString());
        }
    }
    private static ListTag vector(V v){
        var tag=new ListTag();for(double d:new double[]{v.x(),v.y(),v.z()})tag.add(DoubleTag.valueOf(d));return tag;
    }
    private static V vector(CompoundTag tag,String key){
        var list=tag.getList(key,Tag.TAG_DOUBLE);require(list.size()==3,"轨道向量数据不完整");
        return new V(list.getDouble(0),list.getDouble(1),list.getDouble(2));
    }
    ListTag save(){
        var list=new ListTag();
        for(var e:edges){
            var tag=new CompoundTag();tag.putLong("From",e.from.asLong());tag.putLong("To",e.to.asLong());
            tag.put("S",vector(e.start));tag.put("E",vector(e.end));tag.put("A",vector(e.a));tag.put("B",vector(e.b));
            tag.put("N",vector(e.upA));tag.put("M",vector(e.upB));tag.putDouble("H",e.handle);
            tag.put("State",NbtUtils.writeBlockState(e.state));tag.put("EndState",NbtUtils.writeBlockState(e.endState));tag.putString("Material",e.material);if(e.straight)tag.putBoolean("Straight",true);list.add(tag);
        }
        return list;
    }
    static RailExistingRoute load(ListTag list){
        require(list.size()<=512,"补网区间过大");
        var edges=new ArrayList<Edge>();
        for(var item:list){var t=(CompoundTag)item;edges.add(new Edge(BlockPos.of(t.getLong("From")),BlockPos.of(t.getLong("To")),
            vector(t,"S"),vector(t,"E"),vector(t,"A"),vector(t,"B"),vector(t,"N"),vector(t,"M"),t.getDouble("H"),NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),t.getCompound("State")),NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),t.getCompound("EndState")),t.getString("Material"),t.getBoolean("Straight")));}
        return new RailExistingRoute(edges);
    }
}
