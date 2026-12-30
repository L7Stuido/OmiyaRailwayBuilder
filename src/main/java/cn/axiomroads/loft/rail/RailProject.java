package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** PathTool owns only the active path. Inactive paths are flat settings records, never nested projects. */
final class RailProject {
    static final String KEY="RailProject";
    static final int FILE_BYTES=1_048_576;
    static int active(CompoundTag draft){return draft.getCompound(KEY).getInt("Active");}
    static ListTag others(CompoundTag draft){return draft.getCompound(KEY).getList("Routes",Tag.TAG_COMPOUND);}
    static CompoundTag load(CompoundTag tag){
        var routes=tag.getList("Routes",Tag.TAG_COMPOUND);var ids=new HashSet<Integer>();
        ids.add(tag.getInt("Active"));
        for(var value:routes){var entry=(CompoundTag)value;
            require(ids.add(entry.getInt("Id"))&&entry.contains("Settings",Tag.TAG_COMPOUND)&&!entry.getCompound("Settings").contains(KEY),"工程路径编号重复或格式无效");
        }
        for(int id:ids)require(id>=0&&id<Integer.MAX_VALUE,"工程路径编号无效");
        return tag.copy();
    }
    static CompoundTag slot(CompoundTag draft,int target,boolean fresh){
        int old=active(draft);
        var records=(ListTag)others(draft).copy();
        CompoundTag result;
        if(fresh){
            var occupied=routes(draft).keySet();
            for(target=0;occupied.contains(target);target++){}
            result=draft.copy();result.remove(RailLaneLevel.Y);result.putBoolean("RailTrackAxis",true);result.put("PathPoints",new ListTag());result.put("RailAnchors",new CompoundTag());
            result.remove("RailExisting");result.remove("RailExistingBed");result.remove("RailSpanGroup");result.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.LEGACY));
        }else{
            CompoundTag found=null;
            for(var t:records)if(((CompoundTag)t).getInt("Id")==target){found=(CompoundTag)t;break;}
            require(found!=null,"请选择工程里的其他路径");
            result=found.getCompound("Settings").copy();records.remove(found);
        }
        var saved=draft.copy();saved.remove(KEY);
        var entry=new CompoundTag();entry.putInt("Id",old);entry.put("Settings",saved);records.add(entry);
        var project=draft.getCompound(KEY).copy();project.putInt("Active",target);project.put("Routes",records);result.put(KEY,project);
        return result;
    }
    static SortedMap<Integer,CompoundTag> routes(CompoundTag draft){
        var routes=new TreeMap<Integer,CompoundTag>();
        routes.put(active(draft),draft);
        for(var value:others(draft)){
            var entry=(CompoundTag)value;
            routes.put(entry.getInt("Id"),entry.getCompound("Settings"));
        }
        return routes;
    }
    /** A branch owns its anchors, so removing a parent also removes dependent drafts. */
    static SortedSet<Integer> removalSet(CompoundTag draft,int target){
        var routes=routes(draft);
        require(routes.containsKey(target),"找不到这条股道");
        var project=draft.getCompound(KEY);
        var removed=new TreeSet<Integer>();
        removed.add(target);
        boolean changed;
        do {
            changed=false;
            for(int id:routes.keySet()){
                String key=Integer.toString(id);
                for(String field:List.of("Parents","EndParents")){
                    var links=project.getCompound(field);
                    if(links.contains(key,Tag.TAG_INT)&&removed.contains(links.getInt(key)))changed|=removed.add(id);
                }
                String selection=project.getCompound("Surveys").getString(key);
                if(!selection.isEmpty())for(String lane:selection.split(","))
                    if(removed.stream().anyMatch(parent->Integer.toString(parent+1).equals(lane.trim())))changed|=removed.add(id);
            }
        }while(changed);
        return removed;
    }
    static CompoundTag remove(CompoundTag draft,int target){
        var removed=removalSet(draft,target);
        var survivors=routes(draft);
        removed.forEach(survivors::remove);
        int active=active(draft);
        var next=draft.copy();
        if(survivors.isEmpty()){
            next.remove(RailLaneLevel.Y);next.getCompound(KEY).remove(RailLaneLevel.Y);
            active=0;next.putBoolean("RailTrackAxis",true);
            next.put("PathPoints",new ListTag());
            next.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.nodes(0)));
            next.put("RailAnchors",new CompoundTag());
            next.remove("RailExisting");
            next.remove("RailExistingBed");
            next.remove("RailSpanGroup");
        }else if(removed.contains(active)){
            active=survivors.keySet().stream().filter(id->!survivors.get(id).contains("RailExisting"))
                .findFirst().orElse(survivors.firstKey());
            next=slot(draft,active,false);
        }
        var project=next.getCompound(KEY);
        var entries=project.getList("Routes",Tag.TAG_COMPOUND);
        entries.removeIf(tag->removed.contains(((CompoundTag)tag).getInt("Id")));
        project.put("Routes",entries);
        for(String field:List.of("Parents","EndParents","Surveys","StartFractions","EndFractions","PendingRebind"))
            for(int id:removed)project.getCompound(field).remove(Integer.toString(id));
        project.putIntArray("Skipped",Arrays.stream(project.getIntArray("Skipped")).filter(id->!removed.contains(id)).toArray());
        project.putInt("Active",active);
        next.put(KEY,project);
        return next;
    }
    /** Offset the control polygon using the intersection of adjacent parallel tangents. */
    static CompoundTag parallel(CompoundTag draft,int count,double spacing){
        var state=RailMapDocument.decode(draft);
        require(count>=2&&Double.isFinite(spacing)&&spacing>=2&&spacing<=32,"至少 2 股，间距 2～32 格");
        require(state.points().size()>=2&&state.alignment().mode()!=2&&!draft.contains("RailExisting")
            &&!RailAnchors.load(draft.getCompound("RailAnchors")).any(),"请用未接线的控制点线路作基准");
        var source=state.points();
        var next=draft.copy();
        var project=next.getCompound(KEY);
        var records=others(next);
        var occupied=routes(draft).keySet();
        var prototype=new CompoundTag();
        for(String key:draft.getAllKeys())if(!key.equals(KEY))prototype.put(key,draft.get(key).copy());
        prototype.put("RailAnchors",new CompoundTag());prototype.remove("RailSpanGroup");
        int id=0;
        long fileBytes=draft.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        for(int lane=1;lane<count;lane++){
            var points=new ArrayList<V>();
            for(int i=0;i<source.size();i++){
                var p=source.get(i);
                var before=i==0?source.get(1).sub(p):p.sub(source.get(i-1));
                var after=i+1==source.size()?before:source.get(i+1).sub(p);
                require(before.horizontal()>.01&&after.horizontal()>.01,"相邻控制点平面距离太短");
                var n1=new V(before.z(),0,-before.x()).mul(1/before.horizontal());
                var n2=new V(after.z(),0,-after.x()).mul(1/after.horizontal());
                double divisor=1+n1.dot(n2);
                require(divisor>.1,"折返点不能生成平行股道");
                points.add(p.add(n1.add(n2).mul(lane*spacing/divisor)));
            }
            var copy=new RailMapDocument(prototype);
            copy.change(state.points(points));
            while(occupied.contains(id))id++;
            var entry=new CompoundTag();entry.putInt("Id",id++);
            entry.put("Settings",copy.encode(draft.getString("RailDimension")));
            fileBytes+=entry.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length+1;
            require(fileBytes<=FILE_BYTES,"平行复制后的工程超过线路文件的 1 MiB 容量");
            records.add(entry);
        }
        project.put("Routes",records);next.put(KEY,project);
        return next;
    }
    static void linkBranch(CompoundTag branch,int parent){
        var project=branch.getCompound(KEY);var links=project.getCompound("Parents");
        links.putInt(Integer.toString(active(branch)),parent);project.put("Parents",links);
    }
    static void linkEnd(CompoundTag branch,int parent){
        var project=branch.getCompound(KEY);var links=project.getCompound("EndParents");
        links.putInt(Integer.toString(active(branch)),parent);project.put("EndParents",links);
    }
    static boolean pendingRebind(CompoundTag project,int id){
        var pending=project.getCompound("PendingRebind");
        return !pending.isEmpty()&&connected(project,id).stream().anyMatch(k->pending.getBoolean(Integer.toString(k)));
    }
    static SortedSet<Integer> connected(CompoundTag project){
        return connected(project,project.getInt("Active"));
    }
    static SortedSet<Integer> connected(CompoundTag project,int root){
        var neighbours=new HashMap<Integer,List<Integer>>();
        for(var links:List.of(project.getCompound("Parents"),project.getCompound("EndParents")))for(String key:links.getAllKeys()){
            int child=Integer.parseInt(key),parent=links.getInt(key);
            require(links.contains(key,Tag.TAG_INT)&&child>=0&&parent>=0&&child!=parent,"工程分岔父路径编号无效");
            neighbours.computeIfAbsent(parent,k->new ArrayList<>()).add(child);
            neighbours.computeIfAbsent(child,k->new ArrayList<>()).add(parent);
        }
        var ids=new TreeSet<Integer>();ids.add(root);
        var queue=new ArrayDeque<Integer>();queue.add(root);
        while(!queue.isEmpty())for(int id:neighbours.getOrDefault(queue.removeFirst(),List.of()))
            if(ids.add(id))queue.addLast(id);
        return ids;
    }
    static CompoundTag next(CompoundTag draft){
        require(!others(draft).isEmpty(),"工程中只有当前路径");
        var ids=new TreeSet<Integer>();for(var t:others(draft))ids.add(((CompoundTag)t).getInt("Id"));
        Integer id=ids.higher(active(draft));return slot(draft,id==null?ids.first():id,false);
    }
    static CompoundTag bedDraft(CompoundTag draft,List<RailExistingRoute> routes){
        require(!routes.isEmpty(),"请先选择实轨区间");
        var next=slot(draft,0,true);
        var main=routes.getFirst();
        next.put("RailExisting",main.save());
        next.putBoolean("RailExistingBed",true);
        if(routes.size()>1)next.put("RailSpanGroup",new RailSpanGroup(routes.subList(1,routes.size()),false,-1).save());
        for(String key:List.of("RailTerrainAdaptive","RailTunnel","RailClearVegetation","RailSeparatePoles","RailWires"))
            next.putBoolean(key,false);
        next.putBoolean("RailBlocksPreview",true);
        points(next,main.edges().getFirst().entry(),main.edges().getLast().exit());
        return next;
    }
    static void points(CompoundTag settings,V first,V end){
        var points=new ListTag();
        for(var v:List.of(first,end)){var p=BlockPos.containing(RailPlan.vec(v));var t=new CompoundTag();
            t.putInt("X",p.getX());t.putInt("Y",p.getY());t.putInt("Z",p.getZ());points.add(t);}
        settings.put("PathPoints",points);settings.putInt("CurveType",4);settings.putBoolean("Looped",false);
        settings.putBoolean("ConnectedLoftRail",true);settings.putInt("ConnectedLoftShape",2);
    }
    static CompoundTag startContinuation(CompoundTag draft,RailAnchors anchors,RailTemplate template){
        var row=anchors.group().starts();
        var center=RailTransition.baseline(row,RailTransition.height(template,row.size()));
        var tangent=RailAnchors.Group.direction(row);
        var next=slot(draft,0,true);
        var project=next.getCompound(KEY);
        project.putIntArray("Skipped",routes(next).keySet().stream().filter(id->id!=active(next)).mapToInt(Integer::intValue).toArray());
        next.putBoolean("RailSnap",false);next.putBoolean("RailOverrideGrade",false);
        next.putFloat("RailGrade",(float)(1000*tangent.y()/tangent.horizontal()));
        next.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.nodes(0)));
        next.put("RailAnchors",anchors.save());
        if(row.size()>1){
            var options=RailPlacement.editorSettings(next.getCompound("RailBridgeFine"));
            next.put("RailBridgeFine",new RailPlacement(RailExistingRoute.EMPTY,options.bridge(),RailPlacement.Side.TEMPLATE).save());
        }
        points(next,center,center);next.getList("PathPoints",Tag.TAG_COMPOUND).remove(1);
        return next;
    }
    static CompoundTag finishContinuation(CompoundTag draft,List<RailAnchors.Anchor> ends,RailTemplate template){
        var current=RailAnchors.load(draft.getCompound("RailAnchors"));
        require(current.group()!=null&&current.end()==null,"请先选择起点整体续建");
        var anchors=RailAnchors.grouped(current.group().starts(),ends,current.seam());
        var next=draft.copy();var points=next.getList("PathPoints",Tag.TAG_COMPOUND);
        require(!points.isEmpty()&&points.size()<16,"请给终点预留一个控制点");
        var center=RailTransition.baseline(ends,RailTransition.height(template,ends.size()));
        var point=new CompoundTag();var pos=BlockPos.containing(RailPlan.vec(center));
        point.putInt("X",pos.getX());point.putInt("Y",pos.getY());point.putInt("Z",pos.getZ());
        points.add(point);next.put("RailAnchors",anchors.save());
        return next;
    }
    static CompoundTag extend(CompoundTag draft,RailAnchors.Anchor anchor,int turn){
        require(anchor!=null,"当前维度没有可用的施工终点");
        var next=slot(draft,0,true);
        double grade=anchor.tangent().y()/anchor.tangent().horizontal()*1000;
        int heading=Math.floorMod((int)Math.round(RailAlignment.bearing(anchor.tangent())*128/Math.PI),256);
        var leg=turn==0?new RailAlignment.Leg(false,32,150,0,0):new RailAlignment.Leg(true,0,150,turn*15,0);
        var spec=new RailAlignment.Spec(2,List.of(),150,0,heading,false,List.of(leg),List.of(),true,24);
        next.putBoolean("RailOverrideGrade",true);next.putBoolean("RailSnap",false);
        next.put("RailAlignment",RailAlignmentIO.save(spec));next.putFloat("RailGrade",(float)grade);
        next.put("RailAnchors",new RailAnchors(anchor,null).save());
        points(next,anchor.center(),anchor.center().add(anchor.tangent().mul(32)));
        return next;
    }
}
