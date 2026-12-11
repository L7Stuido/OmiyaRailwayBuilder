package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.rail.RailExistingRoute.Edge;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Shortest-path union on loaded native track. No rail graph or world state is modified. */
final class RailEndpointSurvey {
    record Link(Edge edge,double length) {}
    record Coverage(List<Edge> edges,List<Edge> spine) {}
    private record Visit(BlockPos pos,double distance) {}
    private record Segment(BlockPos first,BlockPos second){
        static Segment of(Edge edge){
            return edge.from().compareTo(edge.to())<0?new Segment(edge.from(),edge.to()):new Segment(edge.to(),edge.from());
        }
    }
    private final Level level;
    private final Map<BlockPos,List<Link>> adjacent=new HashMap<>();
    private RailEndpointSurvey(Level level){this.level=level;}

    static List<RailExistingRoute> routes(Level level,Collection<BlockPos> endpoints){
        var points=new TreeSet<>(endpoints);
        require(points.size()>=2,"请 Ctrl 选择至少两个实轨端点");
        for(var pos:points)require(level.hasChunkAt(pos)&&level.getBlockState(pos).getBlock() instanceof ITrackBlock,
            "补网端点已变化或区块未加载："+pos.toShortString());
        var survey=new RailEndpointSurvey(level);
        return survey.chains(shortestUnion(points,p->survey.adjacent.computeIfAbsent(p,survey::read)));
    }

    private List<Link> read(BlockPos from){
        var result=new ArrayList<Link>();
        if(level.getBlockEntity(from) instanceof TrackBlockEntity node){
            for(var curve:node.getConnections().values()){
                var to=curve.bePositions.getSecond();
                if(!level.hasChunkAt(to)||!(level.getBlockEntity(to) instanceof TrackBlockEntity end))continue;
                var reverse=end.getConnections().get(from);
                if(reverse==null||!reverse.equalsSansMaterial(curve.secondary()))continue;
                result.add(new Link(Edge.read(level,curve),(curve.primary?curve:reverse).getLength()+1));
            }
        }
        if(RailExistingRoute.ordinary(level,from)){
            var state=level.getBlockState(from);
            var axes=((ITrackBlock)state.getBlock()).getTrackAxes(level,from,state);
            if(axes.size()==1){
                var axis=axes.getFirst();
                var step=new BlockPos((int)Math.signum(axis.x),(int)Math.signum(axis.y),(int)Math.signum(axis.z));
                for(int sign:new int[]{-1,1}){
                    var to=from.offset(step.multiply(sign));
                    if(!RailExistingRoute.ordinary(level,to)||level.getBlockState(to).getBlock()!=state.getBlock())continue;
                    // Adjacent cells on parallel lines or distinct grades may touch without connecting.
                    try{var edge=RailExistingRoute.straight(level,from,to);result.add(new Link(edge,Math.sqrt(from.distSqr(to))));}
                    catch(IllegalArgumentException incompatible){continue;}
                }
            }
        }
        result.sort(Comparator.comparing(l->l.edge().to()));
        return result;
    }

    static Coverage shortestUnion(SortedSet<BlockPos> points,java.util.function.Function<BlockPos,List<Link>> graph){
        var union=new LinkedHashMap<Segment,Edge>();var reached=new HashSet<BlockPos>();
        var spine=new ArrayList<Edge>();double longest=0;
        var later=new TreeSet<>(points);
        int visits=0;
        for(var source:points){
            later.remove(source);
            var targets=new HashSet<>(later);
            var distances=new HashMap<BlockPos,Double>();var parents=new HashMap<BlockPos,Edge>();
            var throughLengths=new HashMap<BlockPos,Double>();BlockPos longestTip=null;
            var queue=new PriorityQueue<>(Comparator.comparingDouble(Visit::distance).thenComparing(Visit::pos));
            queue.add(new Visit(source,0));distances.put(source,0.0);
            var included=new HashSet<BlockPos>();
            while(!targets.isEmpty()&&!queue.isEmpty()){
                var visit=queue.remove();var at=visit.pos();
                if(visit.distance()>distances.get(at))continue;
                require(++visits<=250000,"勘测范围过大，请分组选择端点");
                if(targets.remove(at)){
                    reached.add(at);reached.add(source);
                    for(var tip=at;!tip.equals(source)&&included.add(tip);){
                        double length=throughLengths.get(tip);
                        if(length>longest){longest=length;longestTip=tip;}
                        var edge=parents.get(tip);union.putIfAbsent(Segment.of(edge),edge);tip=edge.from();
                    }
                    if(targets.isEmpty())break;
                }
                for(var link:graph.apply(at)){
                    var edge=link.edge();var to=edge.to();double weight=visit.distance()+link.length();
                    if(weight>4001||weight>=distances.getOrDefault(to,Double.POSITIVE_INFINITY))continue;
                    var before=parents.get(at);
                    throughLengths.put(to,link.length()+(before!=null&&through(before,edge)?throughLengths.get(at):0));
                    distances.put(to,weight);parents.put(to,edge);queue.add(new Visit(to,weight));
                }
            }
            if(longestTip!=null){
                spine.clear();var edge=parents.get(longestTip);
                while(edge!=null){
                    spine.add(edge);var before=parents.get(edge.from());
                    if(before==null||!through(before,edge))break;
                    edge=before;
                }
                Collections.reverse(spine);
            }
        }
        for(var pos:points)require(reached.contains(pos),"端点没有可达的已选实轨，请检查区块、轨道连接和区间长度："+pos.toShortString());
        return new Coverage(List.copyOf(union.values()),List.copyOf(spine));
    }

    private static boolean through(Edge a,Edge b){return a.b().dot(b.a())<-.999&&a.exit().distance(b.entry())<.001;}

    private List<RailExistingRoute> chains(Coverage coverage){
        var graph=new TreeMap<BlockPos,List<Edge>>();
        for(var edge:coverage.edges()){
            graph.computeIfAbsent(edge.from(),k->new ArrayList<>()).add(edge);
            graph.computeIfAbsent(edge.to(),k->new ArrayList<>()).add(edge.reversed());
        }
        // Pair opposing tangents, favouring the straighter continuation at a switch.
        // Two outlets on the same side stay in different wire runs.
        var turns=new HashMap<Edge,Edge>();
        var spine=coverage.spine();
        for(int i=1;i<spine.size();i++){
            var a=spine.get(i-1).reversed();var b=spine.get(i);turns.put(a,b);turns.put(b,a);
        }
        for(var exits:graph.values()){
            exits.sort(Comparator.comparing(Edge::to));
            while(true){
                Edge first=null,second=null;double best=Double.NEGATIVE_INFINITY;
                for(int i=0;i<exits.size();i++)for(int j=i+1;j<exits.size();j++){
                    var a=exits.get(i);var b=exits.get(j);
                    if(turns.containsKey(a)||turns.containsKey(b)||a.a().dot(b.a())>=-.999||a.entry().distance(b.entry())>=.001)continue;
                    double score=-a.exit().sub(a.entry()).unit().dot(b.exit().sub(b.entry()).unit());
                    if(score>best){best=score;first=a;second=b;}
                }
                if(first==null)break;
                turns.put(first,second);turns.put(second,first);
            }
        }
        var starts=graph.values().stream().flatMap(Collection::stream)
            .sorted(Comparator.comparing(turns::containsKey)).toList();
        var used=new HashSet<Segment>();var routes=new ArrayList<RailExistingRoute>();
        for(var start:starts){
            if(used.contains(Segment.of(start)))continue;
            var chain=new ArrayList<Edge>();var seen=new HashSet<BlockPos>();seen.add(start.from());
            for(var edge=start;edge!=null&&!seen.contains(edge.to())&&used.add(Segment.of(edge));edge=turns.get(edge.reversed())){
                seen.add(edge.to());chain.add(edge);
            }
            routes.add(new RailExistingRoute(compact(chain)));
        }
        routes.sort(Comparator.comparingDouble((RailExistingRoute r)->r.edges().stream().mapToDouble(e->e.entry().distance(e.exit())).sum()).reversed());
        return routes;
    }

    private List<Edge> compact(List<Edge> chain){
        var result=new ArrayList<Edge>();
        for(int i=0;i<chain.size();){
            var first=chain.get(i++);var last=first;
            if(first.straight()){
                int count=1;
                while(i<chain.size()&&count<96&&chain.get(i).straight()&&
                    !(level.getBlockEntity(last.to()) instanceof TrackBlockEntity be&&!be.getConnections().isEmpty())){
                    last=chain.get(i++);count++;
                }
            }
            result.add(first==last?first:RailExistingRoute.straight(level,first.from(),last.to()));
        }
        return result;
    }
}
