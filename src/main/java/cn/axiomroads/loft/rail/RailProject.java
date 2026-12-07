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
    private static final int LIMIT=32;
    static int active(CompoundTag draft){return draft.getCompound(KEY).getInt("Active");}
    static ListTag others(CompoundTag draft){return draft.getCompound(KEY).getList("Routes",Tag.TAG_COMPOUND);}
    static CompoundTag load(CompoundTag tag){
        var routes=tag.getList("Routes",Tag.TAG_COMPOUND);var ids=new HashSet<Integer>();
        require(routes.size()<LIMIT,"工程路径数量超限");
        ids.add(tag.getInt("Active"));
        for(var value:routes){var entry=(CompoundTag)value;
            require(ids.add(entry.getInt("Id"))&&entry.contains("Settings",Tag.TAG_COMPOUND)&&!entry.getCompound("Settings").contains(KEY),"工程路径编号重复或格式无效");
        }
        for(int id:ids)require(id>=0&&id<LIMIT,"工程路径编号无效");
        return tag.copy();
    }
    static CompoundTag slot(CompoundTag draft,int target,boolean fresh){
        int old=active(draft);
        var records=(ListTag)others(draft).copy();
        require(records.size()<LIMIT-1||!fresh,"一个工程最多 32 条路径");
        CompoundTag result;
        if(fresh){
            target=old+1;
            for(var t:records)target=Math.max(target,((CompoundTag)t).getInt("Id")+1);
            result=draft.copy();result.put("PathPoints",new ListTag());result.put("RailAnchors",new CompoundTag());
            result.remove("RailExisting");result.remove("RailSpanGroup");result.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.LEGACY));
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
    /** Offset the control polygon using the intersection of adjacent parallel tangents. */
    static CompoundTag parallel(CompoundTag draft,int count,double spacing){
        var state=RailMapDocument.decode(draft);
        require(count>=2&&count<=8&&Double.isFinite(spacing)&&spacing>=2&&spacing<=32,"股数 2～8，间距 2～32 格");
        require(state.points().size()>=2&&state.alignment().mode()!=2&&!draft.contains("RailExisting")
            &&!RailAnchors.load(draft.getCompound("RailAnchors")).any(),"请用未接线的控制点线路作基准");
        var source=state.points();
        int original=active(draft);
        var next=draft;
        for(int lane=1;lane<count;lane++){
            next=slot(next,0,true);
            next.put("RailAlignment",draft.getCompound("RailAlignment").copy());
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
            var copy=new RailMapDocument(next);
            copy.change(copy.state().points(points));
            next=copy.encode(draft.getString("RailDimension"));
        }
        return slot(next,original,false);
    }
    static void linkBranch(CompoundTag branch,int parent){
        var project=branch.getCompound(KEY);var links=project.getCompound("Parents");
        links.putInt(Integer.toString(active(branch)),parent);project.put("Parents",links);
    }
    static void linkEnd(CompoundTag branch,int parent){
        var project=branch.getCompound(KEY);var links=project.getCompound("EndParents");
        links.putInt(Integer.toString(active(branch)),parent);project.put("EndParents",links);
    }
    static SortedSet<Integer> connected(CompoundTag project){
        var ids=new TreeSet<Integer>();ids.add(project.getInt("Active"));
        for(int i=0;i<LIMIT;i++){
            int n=ids.size();
            for(var links:List.of(project.getCompound("Parents"),project.getCompound("EndParents")))for(int child=0;child<LIMIT;child++){
                String key=Integer.toString(child);if(!links.contains(key,Tag.TAG_INT))continue;
                int parent=links.getInt(key);require(parent>=0&&parent<LIMIT&&parent!=child,"工程分岔父路径编号无效");
                if(ids.contains(child)||ids.contains(parent)){ids.add(child);ids.add(parent);}
            }
            if(ids.size()==n)break;
        }
        return ids;
    }
    static CompoundTag next(CompoundTag draft){
        require(!others(draft).isEmpty(),"工程中只有当前路径");
        var ids=new TreeSet<Integer>();for(var t:others(draft))ids.add(((CompoundTag)t).getInt("Id"));
        Integer id=ids.higher(active(draft));return slot(draft,id==null?ids.first():id,false);
    }
    static void points(CompoundTag settings,V first,V end){
        var points=new ListTag();
        for(var v:List.of(first,end)){var p=BlockPos.containing(RailPlan.vec(v));var t=new CompoundTag();
            t.putInt("X",p.getX());t.putInt("Y",p.getY());t.putInt("Z",p.getZ());points.add(t);}
        settings.put("PathPoints",points);settings.putInt("CurveType",4);settings.putBoolean("Looped",false);
        settings.putBoolean("ConnectedLoftRail",true);settings.putInt("ConnectedLoftShape",2);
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
