package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailWireGeometry;
import net.minecraft.core.BlockPos;
import java.util.*;

/** Join only adjacent terrain sections, using the endpoints of each local wire run. */
final class RailTerrainWires {
    enum Family { CEE_CONTACT, CEE_POWER, PW_CONTACT, PW_POWER }
    private record Key(Object run,int port) {}
    private record End(Object run,BlockPos pos,int port,double station,double lateral,double height,Family family) {}
    private static final class Ends {
        End first,last;
        Ends(End e){first=last=e;}
        void add(End e){if(e.station()<first.station())first=e;if(e.station()>last.station())last=e;}
    }
    private final Map<Integer,Map<Key,Ends>> sections=new HashMap<>();
    void add(int section,Object run,BlockPos pos,int port,double station,double lateral,double height,Family family) {
        if(section<0)return;
        var e=new End(run,pos,port,station,lateral,height,family);
        var endpoints=sections.computeIfAbsent(section,k->new LinkedHashMap<>());
        endpoints.compute(new Key(run,port),(k,old)->{if(old==null)return new Ends(e);old.add(e);return old;});
    }
    void connect(RailPlan plan,RailCatenaryRepair repair) {
        for(int i=1;i<plan.terrain.segments().size();i++) {
            var before=sections.getOrDefault(i-1,Map.of()).values().stream().map(e->e.last).toList();
            var after=sections.getOrDefault(i,Map.of()).values().stream().map(e->e.first).toList();
            if(before.isEmpty()||after.isEmpty())continue; // An unelectrified section is an intentional gap.
            var used=new HashSet<End>();var linked=new HashSet<End>();
            record Pair(End a,End b,double score) {}
            var pairs=new ArrayList<Pair>();
            for(var a:before)for(var b:after)if(a.family()==b.family()&&a.station()<b.station()&&!a.pos().equals(b.pos())) {
                boolean contact=a.family()==Family.CEE_CONTACT||a.family()==Family.PW_CONTACT;
                if(contact&&Math.abs(a.lateral()-b.lateral())>.75)continue;
                pairs.add(new Pair(a,b,Math.abs(a.lateral()-b.lateral())*100+Math.abs(a.height()-b.height())));
            }
            pairs.sort(Comparator.comparingDouble(Pair::score).thenComparingDouble(p->p.a().lateral()).thenComparingInt(p->p.a().port()).thenComparingInt(p->p.b().port()));
            for(var pair:pairs) {
                var a=pair.a();var b=pair.b();if(used.contains(a)||used.contains(b))continue;
                used.add(a);used.add(b);linked.add(a);linked.add(b);
                switch(a.family()) {
                    case CEE_CONTACT -> {plan.wires.add(new RailPlan.Wire(a.pos(),b.pos()));repair.join(a.run(),b.run());}
                    case CEE_POWER -> plan.terminalWires.add(new RailPlan.TerminalWire(a.pos(),a.port(),b.pos(),b.port()));
                    case PW_CONTACT, PW_POWER -> {
                        plan.pwWires.add(new RailPlan.PWWire(a.pos(),b.pos(),a.port(),b.port()));
                        if(a.family()==Family.PW_CONTACT) {
                            var from=RailPlan.point(plan.pwPosition(a.pos(),a.port(),false));var to=RailPlan.point(plan.pwPosition(b.pos(),b.port(),false));
                            if(RailWireGeometry.deviation(plan.path,b.lateral(),a.station(),b.station(),from,to)>.75)
                                plan.issue(b.pos(),"地形区段交界的 P&W 接触线偏离超过 0.75 格，请缩短两侧模板周期或调整交界网架");
                        }
                    }
                }
            }
            if(linked.size()<before.size()+after.size()) {
                double station=plan.terrain.segments().get(i).start();
                plan.notices.add("里程 "+Math.round(station)+"m 网架交界有未接续端口：仅连接同一模组同类接点；请检查股数、位置或 CEE／P&W 转换");
            }
        }
    }
}
