package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.core.RailPath;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import java.util.*;
import java.util.function.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** One drag edits a detached project. Links come from the saved parent of each endpoint. */
final class RailMapDrag {
    private record Joint(RailMapPoint parent,RailAnchors.Anchor anchor){}
    private final CompoundTag before;
    private final Map<Integer,CompoundTag> originals;
    private final List<Joint> joints=new ArrayList<>();
    private final Set<Integer> whole=new HashSet<>();
    private final Set<RailMapPoint> moved;
    private final Set<RailMapPoint> selected;
    private final Map<Integer,List<RailMapPoint>> lanes=new LinkedHashMap<>();
    private final Map<Integer,RailPath> originalPaths=new HashMap<>();
    private final Function<CompoundTag,RailPlan> design;

    RailMapDrag(CompoundTag before,Map<Integer,List<RailMapPoint>> handles,Collection<RailMapPoint> selection,Function<CompoundTag,RailPlan> design){
        this.before=before;this.selected=new LinkedHashSet<>(selection);this.design=design;
        var project=before.getCompound(RailProject.KEY);
        originals=RailProject.routes(before);
        var connected=new TreeSet<Integer>();var picked=new LinkedHashSet<>(selected);
        for(int lane:selected.stream().map(RailMapPoint::lane).distinct().toList()){
            if(!connected.contains(lane))connected.addAll(RailProject.connected(project,lane));
            if(picked.containsAll(handles.get(lane)))whole.add(lane);
        }
        var neighbours=new HashMap<RailMapPoint,List<RailMapPoint>>();
        var fixed=new HashSet<RailMapPoint>();var plans=new HashMap<Integer,RailPlan>();
        for(int id:connected){
            var route=originals.get(id);require(route!=null,"工程缺少关联股道 "+(id+1));
            var anchors=RailAnchors.load(route.getCompound("RailAnchors"));
            for(boolean first:List.of(true,false)){
                var a=first?anchors.start():anchors.end();if(a==null)continue;
                int index=first?0:route.getList("PathPoints",Tag.TAG_COMPOUND).size()-1;
                var child=handles.getOrDefault(id,List.of()).stream().filter(p->p.control()==index).findFirst().orElse(null);
                if(child==null)continue;
                String key=Integer.toString(id);
                var parents=project.getCompound(first?"Parents":"EndParents");
                // Old same-parent crossovers saved only the start-parent id.
                if(!first&&!parents.contains(key))parents=project.getCompound("Parents");
                RailMapPoint parent=null;
                if(parents.contains(key,Tag.TAG_INT)&&!(first&&anchors.seam()!=null)){
                    int owner=parents.getInt(key);
                    var available=handles.getOrDefault(owner,List.of());
                    parent=available.stream().filter(p->Double.isFinite(p.station())&&p.position().distance(a.center())<1e-5).findFirst().orElse(null);
                    if(parent==null&&!available.isEmpty()){
                        var plan=plans.computeIfAbsent(owner,k->design.apply(originals.get(k)));
                        var station=plan.nodeStations.get(a.pos());
                        if(station!=null){
                            parent=available.stream().filter(p->Math.abs(p.station()-station)<1e-5).findFirst()
                                .orElseGet(()->new RailMapPoint(owner,-1,station,a.center(),plan.path.at(station)));
                        }
                    }
                }
                if(parent==null){fixed.add(child);continue;}
                joints.add(new Joint(parent,a));
                neighbours.computeIfAbsent(parent,k->new ArrayList<>()).add(child);
                neighbours.computeIfAbsent(child,k->new ArrayList<>()).add(parent);
                if(whole.contains(parent.lane()))picked.add(parent);
            }
        }
        var queue=new ArrayDeque<>(picked);
        while(!queue.isEmpty()){
            var p=queue.remove();
            require(!fixed.contains(p),"该接点绑定了既有实轨或缺少父线草稿，无法平移");
            for(var other:neighbours.getOrDefault(p,List.of()))if(picked.add(other))queue.add(other);
        }
        moved=Collections.unmodifiableSet(picked);
        for(var p:moved)lanes.computeIfAbsent(p.lane(),k->new ArrayList<>()).add(p);
    }
    Set<RailMapPoint> points(){return moved;}
    boolean whole(int lane){return whole.contains(lane);}
    Set<Integer> lanes(){return lanes.keySet();}
    CompoundTag original(int lane){return originals.get(lane);}
    record Result(CompoundTag draft,Map<Integer,Set<Integer>> selectedControls){}

    private List<Integer> moveLane(int id,CompoundTag route,V delta,Function<CompoundTag,RailPath> pathFor){
        var group=lanes.get(id);
        boolean fractional=Math.abs(delta.x()-Math.rint(delta.x()))>1e-9||Math.abs(delta.z()-Math.rint(delta.z()))>1e-9;
        boolean locked=route.getCompound("RailAlignment").getInt("StraightMask")!=0&&Double.isFinite(group.getFirst().station());
        boolean needPath=locked||fractional||group.stream().anyMatch(p->p.control()<0);
        var path=needPath?originalPaths.computeIfAbsent(id,k->pathFor.apply(originals.get(k))):null;
        return RailMapPoint.move(route,group,delta,path);
    }

    // Preview only the edited geometry. Turnout rebinding and construction checks run on release.
    Map<Integer,RailPath> preview(V delta,Function<CompoundTag,RailPath> pathFor){
        var paths=new LinkedHashMap<Integer,RailPath>();
        for(int id:lanes.keySet()){
            if(whole(id))continue;
            var source=originals.get(id);
            if(source.getList("PathPoints",Tag.TAG_COMPOUND).size()<2)continue;
            var route=new CompoundTag();
            for(String key:source.getAllKeys())if(!key.equals(RailProject.KEY))route.put(key,source.get(key).copy());
            moveLane(id,route,delta,pathFor);
            var path=pathFor.apply(route);
            path.trackStations();
            paths.put(id,path);
        }
        return paths;
    }

    Result apply(V delta,IntConsumer highlight,Function<CompoundTag,RailPath> pathFor){
        var next=before.copy();var routes=RailProject.routes(next);
        var indices=new HashMap<Integer,Set<Integer>>();
        for(var entry:lanes.entrySet()){
            int id=entry.getKey();highlight.accept(id);var route=routes.get(id);
            if(whole(id)){RailMapPoint.translate(route,delta);continue;}
            var group=entry.getValue();
            var changed=moveLane(id,route,delta,pathFor);
            for(int i=0;i<group.size();i++)if(selected.contains(group.get(i)))
                indices.computeIfAbsent(id,k->new HashSet<>()).add(changed.get(i));
        }
        var targets=new HashMap<Integer,Map<BlockPos,V>>();
        for(var joint:joints)if(moved.contains(joint.parent()))
            targets.computeIfAbsent(joint.parent().lane(),k->new HashMap<>()).put(joint.anchor().pos(),joint.anchor().center().add(delta));
        RailProjectBindings.update(before,next,lanes.keySet(),design,highlight,targets);
        return new Result(next,indices);
    }
}
