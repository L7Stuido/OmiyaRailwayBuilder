package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailWireGeometry;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import java.util.*;

/** Choose a whole run of holder cells together, including the wire between each pair. */
final class RailCatenaryRepair {
    private record Holder(BlockPos pos,BlockPos original,V target,double station) {}
    private final Map<Object,List<Holder>> runs=new LinkedHashMap<>();
    void add(Object run,BlockPos pos,BlockPos original,V target,double station) {
        runs.computeIfAbsent(run,k->new ArrayList<>()).add(new Holder(pos,original,target,station));
    }
    private final Map<Object,RailPath> tracks=new HashMap<>();
    private final Set<BlockPos> pinned=new HashSet<>();
    void pin(BlockPos pos){pinned.add(pos);}
    void track(Object run,RailPath path){tracks.put(run,path);}
    private final Map<Object,Object> aliases=new HashMap<>();
    private Object root(Object key) {while(aliases.containsKey(key))key=aliases.get(key);return key;}
    void join(Object before,Object after) {
        var a=root(before);var b=root(after);if(a.equals(b))return;
        var first=runs.get(a);var second=runs.remove(b);
        if(first!=null&&second!=null){first.addAll(second);first.sort(Comparator.comparingDouble(Holder::station));aliases.put(b,a);}
    }
    void finish(RailPlan plan,boolean repair,boolean wires) {
        for(var entry:runs.entrySet()) {
            var run=entry.getValue();var path=tracks.getOrDefault(entry.getKey(),plan.path);
            var chosen=run.stream().map(Holder::pos).toList();
            var spans=new ArrayList<List<V>>();spans.add(List.of());
            for(int i=1;i<run.size();i++)spans.add(wires?spanTargets(path,run.get(i-1),run.get(i)):List.of());
            if(repair) {
                var own=new HashSet<>(chosen);var candidates=new ArrayList<List<BlockPos>>();
                for(var holder:run) {
                    if(pinned.contains(holder.pos())){candidates.add(List.of(holder.pos()));continue;}
                    var cells=new ArrayList<BlockPos>();
                    var tangent=path.frame(holder.station(),0,0,false,0).tangent();
                    for(int dx=-RailPlan.REPAIR_HORIZONTAL;dx<=RailPlan.REPAIR_HORIZONTAL;dx++)for(int dz=-RailPlan.REPAIR_HORIZONTAL;dz<=RailPlan.REPAIR_HORIZONTAL;dz++) {
                        var pos=holder.original().offset(dx,0,dz);var occupied=plan.blocks.get(pos);
                        double lateral=Math.abs((pos.getX()+.5-holder.target().x())*tangent.z()-(pos.getZ()+.5-holder.target().z())*tangent.x())/tangent.horizontal();
                        if(lateral<=.75&&(occupied==null||occupied.isAir()||own.contains(pos)))cells.add(pos);
                    }
                    candidates.add(cells);
                }
                var costs=new ArrayList<double[]>();var parents=new ArrayList<int[]>();
                for(int i=0;i<run.size();i++) {
                    var cells=candidates.get(i);var cost=new double[cells.size()];Arrays.fill(cost,Double.POSITIVE_INFINITY);
                    var parent=new int[cells.size()];Arrays.fill(parent,-1);
                    for(int j=0;j<cells.size();j++) {
                        double movement=cells.get(j).distSqr(run.get(i).pos())*.05;
                        if(i==0){cost[j]=movement;continue;}
                        for(int k=0;k<candidates.get(i-1).size();k++) {
                            var from=candidates.get(i-1).get(k);var to=cells.get(j);
                            if(from.equals(to))continue;
                            double error=spanError(spans.get(i),from,to);
                            if(error>.75)continue;
                            double value=costs.get(i-1)[k]+movement+error*error*.01;
                            if(value<cost[j]){cost[j]=value;parent[j]=k;}
                        }
                    }
                    costs.add(cost);parents.add(parent);
                }
                var last=costs.getLast();int best=-1;double cost=Double.POSITIVE_INFINITY;
                for(int i=0;i<last.length;i++)if(last[i]<cost){best=i;cost=last[i];}
                if(best>=0) {
                    var result=new ArrayList<BlockPos>(Collections.nCopies(run.size(),BlockPos.ZERO));
                    for(int i=run.size()-1;i>=0;i--){result.set(i,candidates.get(i).get(best));best=parents.get(i)[best];}
                    if(new HashSet<>(result).size()==result.size()){relocate(plan,run,result);chosen=result;}
                }
            }
            if(wires)for(int i=1;i<run.size();i++){
                var a=run.get(i-1);var b=run.get(i);var start=RailPlan.point(chosen.get(i-1).getBottomCenter());var end=RailPlan.point(chosen.get(i).getBottomCenter());
                var tangent=path.frame(b.station(),0,0,false,0).tangent();var delta=b.target().sub(path.at(b.station()));
                double lateral=(delta.x()*tangent.z()-delta.z()*tangent.x())/tangent.horizontal();
                double deviation=spanError(spans.get(i),chosen.get(i-1),chosen.get(i));
                double fromOffset=RailWireGeometry.lateralOffset(path,lateral,start,a.station()),toOffset=RailWireGeometry.lateralOffset(path,lateral,end,b.station());
                plan.addContactSpan(new RailPlan.ContactSpan(start,end,b.station()-a.station(),Math.max(deviation,Math.max(Math.abs(fromOffset),Math.abs(toOffset))),
                    fromOffset,toOffset,a.station(),b.station()));
                if(deviation>.75)plan.issue(chosen.get(i),"CEE 接触线偏离超过 0.75 格，请缩短杆距或调整模板");
            }
        }
    }
    private static List<V> spanTargets(RailPath path,Holder a,Holder b) {
        var tangent=path.frame(b.station(),0,0,false,0).tangent();var delta=b.target().sub(path.at(b.station()));
        double lateral=(delta.x()*tangent.z()-delta.z()*tangent.x())/tangent.horizontal();var points=new ArrayList<V>();
        for(int i=1;i<32;i++) {
            var target=path.offset(a.station()+(b.station()-a.station())*i/32,lateral,0);
            points.add(new V(target.x(),0,target.z()));
        }
        return points;
    }
    private static double spanError(List<V> points,BlockPos from,BlockPos to) {
        var a=new V(from.getX()+.5,0,from.getZ()+.5);var b=new V(to.getX()+.5,0,to.getZ()+.5);double error=0;
        for(var point:points)error=Math.max(error,RailPath.distanceToSegment(point,a,b));
        return error;
    }
    private static void relocate(RailPlan plan,List<Holder> run,List<BlockPos> chosen) {
        var mapping=new HashMap<BlockPos,BlockPos>();var states=new ArrayList<net.minecraft.world.level.block.state.BlockState>();
        for(int i=0;i<run.size();i++) {
            var old=run.get(i).pos();mapping.put(old,chosen.get(i));states.add(plan.blocks.remove(old));
            plan.holders.remove(old);plan.electricalNodes.remove(old);if(!old.equals(chosen.get(i)))plan.repaired++;
        }
        for(int i=0;i<run.size();i++) {
            var pos=chosen.get(i);var state=states.get(i);plan.blocks.put(pos,state);plan.holders.add(pos);
            plan.electricalNodes.put(pos,Map.copyOf(((com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock<?>)state.getBlock()).getNodePositions(null,pos,state)));
        }
        plan.tailPorts.replaceAll((key,p)->mapping.containsKey(p.pos())?new RailSeam.Port(key,mapping.get(p.pos()),p.state(),p.config(),p.distance(),p.sequence()):p);
        plan.wires.replaceAll(w->new RailPlan.Wire(mapping.getOrDefault(w.from(),w.from()),mapping.getOrDefault(w.to(),w.to())));
    }
}
