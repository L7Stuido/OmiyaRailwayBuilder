package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import java.util.function.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Rebind descendants in dependency order on a detached project. Publish only after validation. */
final class RailProjectBindings {
    /** Refresh saved adjacency against the named parent only. Keep the selected order for surveys and receipts. */
    static Map<Integer,RailRequest> resolve(CompoundTag project,Map<Integer,RailRequest> selected){
        var resolved=new LinkedHashMap<>(selected);
        var designs=new HashMap<Integer,Map<BlockPos,RailAnchors.Anchor>>();
        var starts=project.getCompound("Parents");var ends=project.getCompound("EndParents");
        var pending=new LinkedHashSet<>(selected.keySet());
        while(!pending.isEmpty()){
            int count=pending.size();
            for(var it=pending.iterator();it.hasNext();){
                int id=it.next();String key=Integer.toString(id);
                if(depends(starts,key,pending)||depends(ends,key,pending))continue;
                var request=selected.get(id);
                var anchors=request.anchors();
                if(anchors.group()!=null){it.remove();continue;}
                var start=anchors.start();var end=anchors.end();
                for(boolean first:List.of(true,false)){
                    var links=first?starts:ends;
                    var saved=first?start:end;
                    if(saved==null||anchors.seam()!=null&&first)continue;
                    boolean legacy=!first&&!links.contains(key)&&starts.contains(key);
                    if(legacy)links=starts;
                    if(!links.contains(key,Tag.TAG_INT))continue;
                    int parent=links.getInt(key);
                    if(!selected.containsKey(parent))continue;
                    var nodes=designs.computeIfAbsent(parent,k->new RailPlan(resolved.get(k)).designNodes());
                    var candidate=nodes.get(saved.pos());
                    if(candidate!=null)candidate=candidate.facing(saved.tangent());
                    if(candidate==null||!candidate.sameFrame(saved)||saved.junction()&&!candidate.junction()){
                        if(legacy)continue;
                        throw new IllegalArgumentException("第 "+(id+1)+" 股所接的第 "+(parent+1)+" 股节点已改变，请重新选择（"+saved.pos().toShortString()+"）");
                    }
                    if(first)start=candidate;else end=candidate;
                }
                resolved.put(id,request.anchored(new RailAnchors(start,end,anchors.seam())));it.remove();
            }
            require(count!=pending.size(),"股道连接包含循环");
        }
        return resolved;
    }

    static CompoundTag update(CompoundTag before,CompoundTag after,Function<CompoundTag,RailPlan> design,IntConsumer highlight){
        return update(before,after,Set.of(RailProject.active(after)),design,highlight);
    }
    static CompoundTag update(CompoundTag before,CompoundTag after,Set<Integer> roots,Function<CompoundTag,RailPlan> design,IntConsumer highlight){
        return update(before,after,roots,design,highlight,Map.of());
    }
    static CompoundTag update(CompoundTag before,CompoundTag after,Set<Integer> roots,Function<CompoundTag,RailPlan> design,IntConsumer highlight,
                              Map<Integer,Map<BlockPos,V>> movedJoints){
        var project=after.getCompound(RailProject.KEY);
        var old=RailProject.routes(before);var routes=RailProject.routes(after);
        var starts=project.getCompound("Parents");var ends=project.getCompound("EndParents");
        var affected=new LinkedHashSet<>(roots);
        var deferred=project.getCompound("PendingRebind");
        for(int root:roots)for(int linked:RailProject.connected(project,root))
            if(deferred.getBoolean(Integer.toString(linked)))affected.add(linked);
        boolean added;
        do{
            added=false;
            for(int id:routes.keySet()){
                String key=Integer.toString(id);
                if(depends(starts,key,affected)||depends(ends,key,affected))added|=affected.add(id);
            }
        }while(added);
        // Independent lanes can be drafted before a civil template has been saved.
        affected.removeIf(id->{
            if(RailProject.connected(project,id).size()>1)return false;
            deferred.remove(Integer.toString(id));return true;
        });
        if(affected.isEmpty())return after;
        var oldPlans=new HashMap<Integer,RailPlan>();
        var newPlans=new HashMap<Integer,RailPlan>();
        int editing=affected.iterator().next();
        try{

            var pending=new LinkedHashSet<>(affected);
            while(!pending.isEmpty()){
                int count=pending.size();
                for(var it=pending.iterator();it.hasNext();){
                    int id=it.next();String key=Integer.toString(id);
                    if(depends(starts,key,pending)||depends(ends,key,pending))continue;
                    editing=id;
                    var settings=routes.get(id);var anchors=RailAnchors.load(settings.getCompound("RailAnchors"));
                    var start=anchors.start();var end=anchors.end();
                    for(boolean first:List.of(true,false)){
                        var links=first?starts:ends;
                        var anchor=first?start:end;
                        if(anchor==null)continue;
                        // Older same-parent crossovers stored only their start parent.
                        boolean legacy=!first&&!links.contains(key)&&starts.contains(key);
                        if(!legacy&&!links.contains(key))continue;
                        int parent=(legacy?starts:links).getInt(key);
                        if(!affected.contains(parent))continue;
                        var updated=newPlans.get(parent);
                        var candidates=updated.designNodes();
                        var unchanged=candidates.get(anchor.pos());
                        boolean sameCenter=unchanged!=null&&(!anchor.junction()||unchanged.junction())
                            &&unchanged.center().distance(anchor.center())<1e-6;
                        String field=first?"StartFractions":"EndFractions";
                        var fractions=project.getCompound(field);
                        RailAnchors.Anchor replacement;
                        double fraction;
                        var target=movedJoints.getOrDefault(parent,Map.of()).get(anchor.pos());
                        if(target!=null){
                            replacement=candidates.values().stream().filter(n->!anchor.junction()||n.junction())
                                .min(Comparator.comparingDouble(n->n.center().distance(target))).orElse(null);
                            require(replacement!=null&&replacement.center().distance(target)<1,
                                "拖动后的接点无法对齐，请调整相邻控制点或锁角直段");
                            replacement=replacement.facing(anchor.tangent());
                            fraction=updated.nodeStations.get(replacement.pos())/updated.path.length();
                        }else if(sameCenter){
                            replacement=unchanged.facing(anchor.tangent());
                            fraction=updated.nodeStations.get(replacement.pos())/updated.path.length();
                        }else{
                            RailAnchors.Anchor previous=null;
                            RailPlan prior=null;
                            if(legacy||!fractions.contains(key)){
                                try{prior=oldPlans.computeIfAbsent(parent,k->design.apply(old.get(k)));}
                                catch(IllegalArgumentException invalidOldDraft){/* Repair using the saved anchor below. */}
                                if(prior!=null)previous=prior.designNodes().get(anchor.pos());
                                if(legacy&&previous==null)continue;
                            }
                            double station=fractions.contains(key)?fractions.getDouble(key):
                                previous==null?Double.NaN:prior.nodeStations.get(anchor.pos())/prior.path.length();
                            replacement=candidates.values().stream().filter(candidate->candidate.junction()==anchor.junction())
                                .min(Comparator.comparingDouble(candidate->Double.isFinite(station)?
                                    Math.abs(updated.nodeStations.get(candidate.pos())/updated.path.length()-station):candidate.center().distance(anchor.center())))
                                .orElseThrow(()->new IllegalArgumentException("此处没有可用的同类轨道节点"));
                            fraction=Double.isFinite(station)?station:updated.nodeStations.get(replacement.pos())/updated.path.length();
                            replacement=replacement.facing(anchor.tangent());
                        }
                        if(first)start=replacement;else end=replacement;
                        fractions.putDouble(key,fraction);project.put(field,fractions);
                        var points=settings.getList("PathPoints",Tag.TAG_COMPOUND);
                        if(!points.isEmpty()){
                            var pos=updated.path.at(updated.nodeStations.get(replacement.pos()));
                            if(settings.getBoolean("RailTrackAxis"))pos=new cn.axiomroads.loft.core.RailPath.V(replacement.center().x(),pos.y(),replacement.center().z());
                            var point=points.getCompound(first?0:points.size()-1);
                            point.putInt("X",(int)Math.floor(pos.x()));point.putInt("Y",(int)Math.floor(pos.y()));point.putInt("Z",(int)Math.floor(pos.z()));
                        }
                    }
                    settings.put("RailAnchors",new RailAnchors(start,end,anchors.seam()).save());
                    var plan=design.apply(settings);plan.validatePlacement();newPlans.put(id,plan);it.remove();
                }
                require(count!=pending.size(),"股道连接包含循环");
            }
            var checked=new HashSet<Integer>();
            for(int id:affected)if(!checked.contains(id)){
                var group=RailProject.connected(project,id);
                checked.addAll(group);
                var requests=new ArrayList<RailRequest>();
                for(int member:group){
                    var plan=newPlans.computeIfAbsent(member,k->design.apply(routes.get(k)));
                    requests.add(plan.designRequest());
                }
                // Anchors on already built track are verified by the server on placement.
                boolean allDrafts=true;
                for(int member:group){
                    var anchors=newPlans.get(member).anchors();
                    for(var anchor:new RailAnchors.Anchor[]{anchors.start(),anchors.end()}){
                        if(anchor!=null&&group.stream().noneMatch(other->other!=member&&newPlans.get(other).nodes.containsKey(anchor.pos())))allDrafts=false;
                    }
                }
                if(allDrafts)RailBatch.compile(requests);
            }
            for(int id:affected)deferred.remove(Integer.toString(id));
            if(deferred.isEmpty())project.remove("PendingRebind");
            return after;
        }catch(IllegalArgumentException ex){
            highlight.accept(editing);
            throw new IllegalArgumentException("第 "+(editing+1)+" 股改线未应用 · "+ex.getMessage(),ex);
        }
    }
    private static boolean depends(CompoundTag links,String key,Set<Integer> ids){
        return links.contains(key,Tag.TAG_INT)&&ids.contains(links.getInt(key));
    }
}
