package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;

/** Detect centre-line crossings before clipping road markings. */
final class RoadJunctions {
    record Link(RoadAxis main,double s,RoadAxis branch,double t,Node node) {}
    private record Hit(double a,double b){}
    private final Design design;
    final List<Link> links=new ArrayList<>();
    final List<Issue> issues=new ArrayList<>();

    // Keys are ordinal along the first route. A new span can precede an
    // existing crossing even when it belongs to the second route of a pair.
    static Design retainSettings(Design before,Design after,int id){
        var old=affected(before,id);
        var available=affected(after,id);
        var settings=new HashMap<>(before.options());
        settings.keySet().removeIf(k->k.first()==id||k.second()==id);
        for(Node node:old){
            Key key=node.key();
            if(!before.options().containsKey(key))continue;
            Node match=available.stream()
                .filter(n->n.key().first()==key.first()&&n.key().second()==key.second())
                .min(Comparator.comparingDouble(n->n.center().distance(node.center()))).orElse(null);
            if(match!=null){
                settings.put(match.key(),node.settings());
                available.remove(match);
            }
        }
        return new Design(after.roads(),settings,after.leftHand(),after.halves(),after.clearance());
    }
    private static List<Node> affected(Design design,int id){
        var ids=new HashSet<Integer>();
        for(Key key:design.options().keySet()){
            if(key.first()==id)ids.add(key.second());
            if(key.second()==id)ids.add(key.first());
        }
        var route=design.roads().stream().filter(r->r.id()==id).findFirst().orElseThrow();
        if(route.points().size()<2)return new ArrayList<>();
        var axis=new RoadAxis(route);
        var junctions=new RoadJunctions(design,List.of());
        for(var other:design.roads()){
            if(!ids.contains(other.id())||other.points().size()<2)continue;
            if(other.id()==id)junctions.intersections(axis,axis);
            else if(other.id()<id)junctions.intersections(new RoadAxis(other),axis);
            else junctions.intersections(axis,new RoadAxis(other));
        }
        return new ArrayList<>(junctions.links.stream().map(Link::node).toList());
    }

    RoadJunctions(Design design,List<RoadAxis> axes){
        this.design=design;
        for(int i=0;i<axes.size();i++)for(int j=i;j<axes.size();j++){
            RoadAxis a=axes.get(i), b=axes.get(j);
            if(a.route.existing()&&b.route.existing())continue;
            if(a==b&&a.route.points().size()<4)continue;
            intersections(a,b);
        }
    }

    private void intersections(RoadAxis a,RoadAxis b){
        var hits=new ArrayList<Hit>();
        var sorted=new ArrayList<>(b.segments);
        sorted.sort(Comparator.comparingDouble(p->Math.min(p.a().x(),p.b().x())));
        var first=new ArrayList<>(a.segments);
        first.sort(Comparator.comparingDouble(p->Math.min(p.a().x(),p.b().x())));
        int begin=0;
        for(var p:first){
            double xmin=Math.min(p.a().x(),p.b().x()), xmax=Math.max(p.a().x(),p.b().x());
            while(begin<sorted.size()&&Math.max(sorted.get(begin).a().x(),sorted.get(begin).b().x())<xmin)begin++;
            for(int j=begin;j<sorted.size();j++){
                var q=sorted.get(j);
                if(Math.min(q.a().x(),q.b().x())>xmax)break;
                if(a==b&&q.control()<=p.control()+1)continue;
                if(Math.min(p.a().z(),p.b().z())>Math.max(q.a().z(),q.b().z())||
                    Math.min(q.a().z(),q.b().z())>Math.max(p.a().z(),p.b().z()))continue;
                double divisor=cross(p.direction(),q.direction());
                if(Math.abs(divisor)<1e-7)continue;
                V delta=q.a().sub(p.a());
                double u=cross(delta,q.direction())/divisor, v=cross(delta,p.direction())/divisor;
                if(u<-.001||v<-.001||u>p.length()+.001||v>q.length()+.001)continue;
                add(hits,p.start()+u,q.start()+v);
            }
        }
        if(a!=b){
            snap(a,b,false,hits);
            snap(b,a,true,hits);
        }
        hits.sort(Comparator.comparingDouble(Hit::a).thenComparingDouble(Hit::b));
        for(int index=0;index<hits.size();index++){
            Hit hit=hits.get(index);
            var key=new Key(a.route.id(),b.route.id(),index);
            if(!end(b,hit.b)&&(end(a,hit.a)||b.route.existing()))classify(key,b,hit.b,a,hit.a);
            else classify(key,a,hit.a,b,hit.b);
        }
    }
    private static void add(List<Hit> hits,double a,double b){
        for(Hit hit:hits)if(Math.abs(hit.a-a)<.1&&Math.abs(hit.b-b)<.1)return;
        hits.add(new Hit(a,b));
    }
    private static boolean end(RoadAxis a,double s){return s<.1||a.length-s<.1;}
    private static void snap(RoadAxis main,RoadAxis branch,boolean swap,List<Hit> hits){
        for(double t:new double[]{0,branch.length}){
            V tip=branch.at(t);
            var near=main.nearest(tip);
            if(near.distance()>main.half()+Math.max(2,branch.half())+.25)continue;
            if(hits.stream().anyMatch(h->Math.abs((swap?h.a:h.b)-t)<=main.half()+branch.half()))continue;
            V behind=branch.at(t==0?Math.min(branch.length,8):Math.max(0,t-8));
            if(near.distance()>.15&&main.nearest(behind).distance()<=near.distance()+.05)continue;
            if(swap)add(hits,t,near.s());else add(hits,near.s(),t);
        }
    }
    private void classify(Key key,RoadAxis main,double s,RoadAxis branch,double t){
        var options=design.options().getOrDefault(key,Settings.defaults());
        V pos=main.at(s);
        double gap=Math.abs(pos.y()-branch.at(t).y());
        Join kind=options.kind();
        boolean terminal=end(branch,t);
        boolean entering=(t>branch.length/2)==(branch.route.flow()!=Flow.REVERSE);
        double dot=main.dir(s).dot(branch.dir(t))*branch.route.travel();
        if(kind==Join.AUTO){
            if(gap>.5)kind=Join.OVERPASS;
            else if(terminal&&!end(main,s)&&branch.route.flow()!=Flow.BOTH&&Math.abs(dot)>=Math.cos(Math.PI/6)){
                kind=entering?Join.MERGE:Join.EXIT;
            }else if(end(main,s)&&terminal&&Math.abs(dot)>.92)kind=Join.CONTINUE;
            else if((main.route.highway()||branch.route.highway())&&!terminal){
                kind=Join.OVERPASS;
            }else kind=Join.CROSS;
        }
        if(kind==Join.OVERPASS&&gap+1e-6<design.clearance()+1)
            issues.add(new Issue(pos,"分层净空不足，请调高上层或指定平交"));
        if(kind==Join.CONTINUE&&!(end(main,s)&&terminal))
            issues.add(new Issue(pos,"接续需要两条道路的端点"));
        if(kind==Join.MERGE||kind==Join.EXIT){
            if(!terminal||end(main,s))issues.add(new Issue(pos,"匝道需要支路端点接入主路中段"));
            if(main.route.flow()!=Flow.BOTH&&dot*main.route.travel()<=0)
                issues.add(new Issue(pos,"匝道与目标车道逆向，请反转支路"));
        }
        var arms=new ArrayList<ArmKey>();
        for(int sign:new int[]{-1,1}){
            if((sign<0?s:main.length-s)>.1)arms.add(new ArmKey(main.route.id(),sign));
            if((sign<0?t:branch.length-t)>.1)arms.add(new ArmKey(branch.route.id(),sign));
        }
        links.add(new Link(main,s,branch,t,new Node(key,pos,kind,List.copyOf(arms),options)));
    }
}
