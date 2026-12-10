package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import java.util.*;
import java.util.function.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Rebind descendants in dependency order on a detached project. Publish only after validation. */
final class RailProjectBindings {
    static CompoundTag update(CompoundTag before,CompoundTag after,Function<CompoundTag,RailPlan> design,IntConsumer highlight){
        return update(before,after,Set.of(RailProject.active(after)),design,highlight);
    }
    static CompoundTag update(CompoundTag before,CompoundTag after,Set<Integer> roots,Function<CompoundTag,RailPlan> design,IntConsumer highlight){
        var project=after.getCompound(RailProject.KEY);
        var old=RailProject.routes(before);var routes=RailProject.routes(after);
        var starts=project.getCompound("Parents");var ends=project.getCompound("EndParents");
        var affected=new LinkedHashSet<>(roots);
        boolean added;
        do{
            added=false;
            for(int id:routes.keySet()){
                String key=Integer.toString(id);
                if(depends(starts,key,affected)||depends(ends,key,affected))added|=affected.add(id);
            }
        }while(added);
        // Independent lanes can be drafted before a civil template has been saved.
        affected.removeIf(id->RailProject.connected(project,id).size()==1);
        if(affected.isEmpty())return after;
        var oldPlans=new HashMap<Integer,RailPlan>();
        var newPlans=new HashMap<Integer,RailPlan>();
        int editing=affected.iterator().next();
        try{
            var occupied=new HashSet<BlockPos>();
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
                        var prior=oldPlans.computeIfAbsent(parent,k->design.apply(old.get(k)));
                        if(legacy&&!prior.nodes.containsKey(anchor.pos()))continue;
                        var updated=newPlans.get(parent);
                        var previous=prior.designNodes().get(anchor.pos());
                        require(previous!=null,"原连接节点已变化，请重选接点");
                        String field=first?"StartFractions":"EndFractions";
                        var fractions=project.getCompound(field);
                        double fraction=fractions.contains(key)?fractions.getDouble(key):prior.nodeStations.get(anchor.pos())/prior.path.length();
                        var replacement=updated.designNodes().values().stream().filter(candidate->candidate.junction()==anchor.junction())
                            .min(Comparator.comparingDouble(candidate->Math.abs(updated.nodeStations.get(candidate.pos())/updated.path.length()-fraction))).orElseThrow(()->new IllegalArgumentException("此处没有可用的同类轨道节点"));
                        var unchanged=updated.designNodes().get(anchor.pos());
                        boolean sameCenter=unchanged!=null&&unchanged.junction()==anchor.junction()&&unchanged.center().distance(previous.center())<1e-6;
                        if(sameCenter)replacement=unchanged;
                        require(occupied.add(replacement.pos()),"两个接点落入同一轨道节点");
                        if(previous.tangent().dot(anchor.tangent())<0)replacement=replacement.facing(replacement.tangent().mul(-1));
                        if(first)start=replacement;else end=replacement;
                        fractions.putDouble(key,sameCenter?updated.nodeStations.get(replacement.pos())/updated.path.length():fraction);project.put(field,fractions);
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
                if(group.size()>RailBatch.LIMIT)continue;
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
