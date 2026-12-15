package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.GridLine;
import cn.axiomroads.loft.core.RoadConnections;
import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.core.RoadPlan;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;

/** Resolve pavement first. Paint is applied only to the surviving surface on that level. */
final class RoadSurface {
    private final Design design;
    private final Map<Long,List<Block>> columns=new LinkedHashMap<>();
    private final List<Issue> issues;
    private final List<Runnable> paint=new ArrayList<>();
    private final List<Runnable> gorePaint=new ArrayList<>();
    private final Set<String> reported=new HashSet<>();
    private int size;

    RoadSurface(Design design,List<Issue> issues){
        this.design=design;
        this.issues=issues;
    }
    void problem(V point,String reason){
        if(reported.add(reason))issues.add(new Issue(point,reason));
    }
    private int height(double y){return design.halves()?(int)Math.round(y*2):2*(int)Math.round(y);}
    private static int rotation(V direction){
        return Math.floorMod((int)Math.round(Math.atan2(-direction.x(),direction.z())/(Math.PI/2)),4);
    }
    private void put(Block block,boolean replace){
        var list=columns.computeIfAbsent(key(block.x(),block.z()),ignored->new ArrayList<>(1));
        for(int i=0;i<list.size();i++){
            Block old=list.get(i);
            int diff=Math.abs(old.top()-block.top());
            if(diff>=2*(design.clearance()+1))continue;
            V at=new V(block.x()+.5,block.top()*.5,block.z()+.5);
            if(diff>2 && old.road()!=block.road())problem(at,"重叠道路净空不足");
            if(old.walk()!=block.walk()){
                if(replace||!block.walk())list.set(i,block);
                return;
            }
            if(!old.modified()&&!block.modified()&&old.road()!=block.road()&&!block.walk())
                problem(at,"道路边界重叠，请检查车道间距和接点");
            if(replace||!old.modified()&&block.modified()||old.modified()==block.modified()&&
                Math.abs(block.lateral())<Math.abs(old.lateral()))list.set(i,block);
            return;
        }
        if(++size>2_000_000)throw new IllegalArgumentException("超过 Axiom 放样容量，请分段预览");
        list.add(block);
    }

    record Section(V center,V tangent,double station,double low,double high,boolean modified) {
        V point(double offset){return center.add(side(tangent).mul(offset));}
        Section reversed(){return new Section(center,tangent.mul(-1),station,-high,-low,modified);}
    }

    void strip(RoadAxis axis,Section a,Section b,boolean sidewalk,int sign){
        Profile profile=axis.route.profile();
        double w=profile.verge(sign);
        if(sidewalk&&w==0)return;
        double a1=a.low, a2=a.high,b1=b.low,b2=b.high;
        if(sidewalk){
            if(sign<0){a2=a1;b2=b1;a1-=w;b1-=w;}
            else {a1=a2;b1=b2;a2+=w;b2+=w;}
        }
        V p=a.point(a1),q=a.point(a2),r=b.point(b2),s=b.point(b1);
        V delta=flat(b.center.sub(a.center));
        double len2=delta.dot(delta);
        boolean modified=a.modified||b.modified;
        polygon(List.of(p,q,r,s),(x,z)->{
            V relative=new V(x+.5,0,z+.5).sub(a.center);
            double t=len2<1e-8?0:Math.clamp(relative.dot(delta)/len2,0,1);
            V center=a.center.lerp(b.center,t), dir=a.tangent.lerp(b.tangent,t);
            double offset=side(dir).dot(relative.sub(delta.mul(t)));
            if(sidewalk){
                double edge=sign<0?a.low+(b.low-a.low)*t:a.high+(b.high-a.high)*t;
                offset=sign*profile.half()+offset-edge;
            }
            put(new Block(x,z,height(center.y()),axis.route.id(),a.station+(b.station-a.station)*t,
                offset,0,rotation(dir),sidewalk,modified,sidewalk&&modified),false);
        });
    }

    interface Pixel {void accept(int x,int z);}
    static void polygon(List<V> points,Pixel draw){
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        for(V v:points){min=Math.min(min,v.z());max=Math.max(max,v.z());}
        double[] cuts=new double[points.size()];
        for(int z=(int)Math.ceil(min-.5);z+.5<max;z++){
            int count=0;
            V a=points.getLast();
            for(V b:points){
                if((a.z()>z+.5)!=(b.z()>z+.5))
                    cuts[count++]=a.x()+(b.x()-a.x())*(z+.5-a.z())/(b.z()-a.z());
                a=b;
            }
            Arrays.sort(cuts,0,count);
            for(int k=1;k<count;k+=2)
                for(int x=(int)Math.ceil(cuts[k-1]-.5);x+.5<cuts[k];x++)draw.accept(x,z);
        }
    }
    void fill(List<V> polygon,RoadAxis surface,double s,RoadAxis grade,double station,int verge,boolean replace){
        V base=grade.at(station),dir=grade.dir(station);
        polygon(polygon,(x,z)->{
            double u=new V(x+.5,0,z+.5).sub(base).dot(dir);
            double y=grade.at(station+u).y();
            double lateral=verge==0?0:verge*(surface.half()+.5);
            put(new Block(x,z,height(y),surface.route.id(),s,lateral,0,rotation(surface.dir(s)),verge!=0,true,false),replace);
        });
    }

    private void mark(int x,int z,double y,int code,int facing){
        var list=columns.get(key(x,z));
        if(list==null)return;
        for(int i=0;i<list.size();i++){
            Block old=list.get(i);
            if(!old.walk()&&Math.abs(old.top()*.5-y)<1.25){
                list.set(i,old.mark(code,facing));
                return;
            }
        }
    }
    void area(List<V> polygon,int code,int facing){
        paint.add(()->polygon(polygon,(x,z)->mark(x,z,polygon.getFirst().y(),code,facing)));
    }
    private record Dot(int x,int z,double y){}
    // A KRoads 118 stripe fills the half opposite its facing. At a stair step
    // turn the inner tile so the two halves touch across their shared edge.
    void stopLine(V start,V end,int inward){
        var dots=new ArrayList<Dot>();
        GridLine.trace(new GridLine.Point(start.x(),0,start.z()),new GridLine.Point(end.x(),0,end.z()),
            c->dots.add(new Dot(c.x(),c.z(),start.y())));
        paint.add(()->{
            for(int i=0;i<dots.size();i++){
                Dot p=dots.get(i);
                int before=i==0?-1:direction(p,dots.get(i-1)).ordinal();
                int after=i+1==dots.size()?-1:direction(p,dots.get(i+1)).ordinal();
                int facing=inward;
                if(before==inward||after==inward){
                    int other=before==inward?after:before;
                    facing=((other<0?inward:other)+2)%4;
                }
                mark(p.x,p.z,p.y,118,facing);
            }
        });
    }
    private record Endpoint(int x,int z,int y,int code){}
    private final Map<Endpoint,List<Dot>> ends=new HashMap<>();

    private Endpoint endpoint(Dot dot,int code){
        return new Endpoint(dot.x,dot.z,height(dot.y),code);
    }

    // Join before clipping: a turn can straddle two sections, so neither
    // section alone has both neighbours needed to choose the paved corner.
    private void join(List<Dot> dots,int code,boolean atStart){
        Dot tip=atStart?dots.getFirst():dots.getLast();
        List<Dot> other=ends.remove(endpoint(tip,code));
        if(other==null)return;
        boolean otherStartsHere=same(other.getFirst(),tip);
        Dot from=otherStartsHere?other.get(1):other.get(other.size()-2);
        Dot to=atStart?dots.get(1):dots.get(dots.size()-2);
        if(same(from,to))return;
        if(otherStartsHere==atStart)Collections.reverse(other);
        ends.remove(endpoint(atStart?other.getFirst():other.getLast(),code),other);
        if(atStart)dots.addAll(0,other.subList(0,other.size()-1));
        else dots.addAll(other.subList(1,other.size()));
        other.clear();
    }
    private boolean paved(Dot dot){
        var list=columns.get(key(dot.x,dot.z));
        if(list==null)return false;
        for(Block block:list)if(!block.walk()&&Math.abs(block.top()*.5-dot.y)<1.25)return true;
        return false;
    }
    // The line visits every touched cell, whereas pavement tests cell centres. At
    // an outside corner use the other four-connected elbow inside the pavement.
    private void followPavement(List<Dot> dots){
        // A shallow diagonal may run outside for several cells. Propagate
        // the corrected corner from either end of that run.
        moveCorners(dots,1);
        moveCorners(dots,-1);
        for(int i=dots.size()-1;i>=2;i--){
            if(i>=dots.size())continue;
            if(same(dots.get(i),dots.get(i-2))){
                dots.remove(i);
                dots.remove(i-1);
            }
        }
    }
    private void moveCorners(List<Dot> dots,int step){
        for(int i=step>0?1:dots.size()-2;i>0&&i+1<dots.size();i+=step){
            Dot current=dots.get(i);
            if(paved(current))continue;
            Dot before=dots.get(i-1),after=dots.get(i+1);
            if(before.x==after.x||before.z==after.z)continue;
            Dot alternate=new Dot(before.x+after.x-current.x,before.z+after.z-current.z,current.y);
            if(paved(alternate))dots.set(i,alternate);
        }
    }
    void line(List<V> path,int code){
        if(path.size()<2||code==0)return;
        var dots=new ArrayList<Dot>();
        for(int i=1;i<path.size();i++){
            var a=path.get(i-1);
            var b=path.get(i);
            if(!a.finite()||!b.finite())throw new IllegalArgumentException("道路曲线坐标无效");
            var start=new GridLine.Point(a.x(),0,a.z());
            var end=new GridLine.Point(b.x(),0,b.z());
            List<Dot> run=new ArrayList<>();
            V delta=flat(b.sub(a));
            double lengthSquared=delta.dot(delta);
            GridLine.trace(start,end,c->{
                double distance=(c.x()+.5-a.x())*delta.x()+(c.z()+.5-a.z())*delta.z();
                double t=lengthSquared==0?0:Math.clamp(distance/lengthSquared,0,1);
                run.add(new Dot(c.x(),c.z(),a.y()+(b.y()-a.y())*t));
            });
            if(run.getFirst().x!=grid(a.x())||run.getFirst().z!=grid(a.z()))Collections.reverse(run);
            for(Dot dot:run){
                if(!dots.isEmpty()&&same(dots.getLast(),dot))continue;
                if(dots.size()>1&&same(dots.get(dots.size()-2),dot))dots.removeLast();
                else dots.add(dot);
            }
        }
        if(dots.size()<2)return;
        dots.set(0,new Dot(dots.getFirst().x,dots.getFirst().z,path.getFirst().y()));
        dots.set(dots.size()-1,new Dot(dots.getLast().x,dots.getLast().z,path.getLast().y()));
        join(dots,code,true);
        join(dots,code,false);
        ends.put(endpoint(dots.getFirst(),code),dots);
        ends.put(endpoint(dots.getLast(),code),dots);
        paint.add(()->{
            if(dots.isEmpty())return;
            followPavement(dots);
            if(dots.size()<2)return;
            boolean closed=endpoint(dots.getFirst(),code).equals(endpoint(dots.getLast(),code));
            if(closed)dots.removeLast();
            for(int i=0;i<dots.size();i++){
                Dot p=dots.get(i);
                var in=i==0?null:direction(dots.get(i-1),p);
                var out=i+1==dots.size()?null:direction(p,dots.get(i+1));
                if(closed&&in==null)in=direction(dots.getLast(),p);
                if(closed&&out==null)out=direction(p,dots.getFirst());
                var corner=RoadPlan.corner(in,out);
                var straight=in==null?out:in;
                int facing=corner==null?straight.straight().ordinal():corner.first().ordinal();
                int tile=corner==null?code:switch(code){
                    case 125->106; case 126->109; case 112->116; case 113->117; default->code;
                };
                mark(p.x,p.z,p.y,tile,facing);
            }
        });
    }
    private static boolean same(Dot a,Dot b){return a.x==b.x&&a.z==b.z;}
    private static RoadPlan.Facing direction(Dot a,Dot b){
        if(a.x!=b.x)return b.x>a.x?RoadPlan.Facing.EAST:RoadPlan.Facing.WEST;
        return b.z>a.z?RoadPlan.Facing.SOUTH:RoadPlan.Facing.NORTH;
    }

    // KRoads tiles share paint at grid vertices. Rasterize the space between
    // both white lines there, with a connected spine even at a one-tile nose.
    void gore(List<V> rim,List<V> inside,RoadAxis axis,int mainSide,RoadAxis branch,int branchSide){
        var vertices=new LinkedHashSet<Long>();
        V shift=new V(.5,0,.5);
        for(int i=1;i<rim.size();i++){
            V a=rim.get(i-1),b=inside.get(i-1),c=inside.get(i),d=rim.get(i);
            polygon(List.of(a.add(shift),b.add(shift),c.add(shift),d.add(shift)),
                (x,z)->vertices.add(key(x,z)));
            V from=a.lerp(b,.5).add(shift),to=d.lerp(c,.5).add(shift);
            GridLine.trace(new GridLine.Point(from.x(),0,from.z()),new GridLine.Point(to.x(),0,to.z()),
                cell->vertices.add(key(cell.x(),cell.z())));
        }
        Map<Long,Integer> masks=new LinkedHashMap<>();
        for(long vertex:vertices)addVertex(masks,(int)(vertex>>32),(int)vertex);
        // Fill even the fringe cells touched only by paint. Preserve the
        // two carriageways and interpolate the missing pavement across them.
        Map<Long,Double> heights=new HashMap<>();
        for(long k:masks.keySet()){
            int x=(int)(k>>32),z=(int)k;
            V center=new V(x+.5,0,z+.5);
            var near=axis.nearest(center);
            double best=Double.POSITIVE_INFINITY,y=near.position().y();
            for(int i=0;i<rim.size();i++){
                V a=rim.get(i),b=inside.get(i);
                V span=flat(b.sub(a));
                double t=Math.clamp(span.dot(center.sub(a))/Math.max(1e-8,span.dot(span)),0,1);
                V sample=a.lerp(b,t);
                double distance=sample.sub(center).horizontal();
                if(distance<best){best=distance;y=sample.y();}
            }
            heights.put(k,y);
            if(!paved(new Dot(x,z,y))){
                var dir=axis.dir(near.s());
                double offset=side(dir).dot(center.sub(near.position()));
                put(new Block(x,z,height(y),axis.route.id(),near.s(),offset,0,rotation(dir),false,true,false),false);
            }
        }
        gorePaint.add(()->{
            connectLeads(masks,heights);
            closeGore(heights,rim.getFirst(),inside.getFirst(),axis,mainSide,branch,branchSide);
            for(var e:masks.entrySet()){
                int x=(int)(e.getKey()>>32),z=(int)(long)e.getKey();
                double y=heights.get(e.getKey());
                int mask=e.getValue();
                int tile=115,spin=0;
                switch(Integer.bitCount(mask)){
                    case 1 -> {
                        spin=Integer.numberOfTrailingZeros(mask);
                        tile=spin%2==0?132:107;
                        if(tile==107)spin=(spin+3)%4;
                    }
                    case 2 -> {
                        if(mask==3){tile=121;spin=1;}
                        else if(mask==6)tile=120;
                        else if(mask==12){tile=121;spin=3;}
                        else if(mask==9){tile=120;spin=2;}
                    }
                    case 3 -> {
                        int missing=Integer.numberOfTrailingZeros(15^mask);
                        tile=missing%2==0?131:111;
                        spin=tile==131?missing:(missing+3)%4;
                    }
                    default -> {}
                }
                if(Integer.bitCount(mask)==1){
                    // A free lead continues the outside line at the nose of the gore.
                    int i=Integer.numberOfTrailingZeros(mask);
                    int dx=i==0||i==3?1:-1;
                    int dz=i<2?1:-1;
                    if(!masks.containsKey(key(x+dx,z))&&lead(x+dx,z,y,dx>0?RoadPlan.Facing.WEST:RoadPlan.Facing.EAST)){
                        tile=i%2==0?123:122;
                        spin=i%2==0?(i+1)%4:(i+2)%4;
                    }else if(!masks.containsKey(key(x,z+dz))&&lead(x,z+dz,y,dz>0?RoadPlan.Facing.NORTH:RoadPlan.Facing.SOUTH)){
                        tile=i%2==0?122:123;
                        spin=i%2==0?(i+2)%4:(i+1)%4;
                    }
                }
                mark(x,z,y,tile,spin);
            }
        });
    }
    // Trace the exposed edge of the actual painted cells, including staircase
    // corners. Both approaches are already paved, so a cap never crosses a lane.
    private void closeGore(Map<Long,Double> heights,V a,V b,RoadAxis main,int mainSide,RoadAxis branch,int branchSide){
        if(main.route.profile().verge(mainSide)==0||branch.route.profile().verge(branchSide)==0)return;
        V span=flat(b.sub(a));
        double lengthSquared=span.dot(span);
        if(lengthSquared<1e-6)return;
        for(var entry:heights.entrySet()){
            int x=(int)(entry.getKey()>>32),z=(int)(long)entry.getKey();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                int px=x+dx,pz=z+dz;
                var column=columns.get(key(px,pz));
                if(column!=null&&column.stream().anyMatch(cell->
                    Math.abs(cell.top()*.5-entry.getValue())<design.clearance()+1))continue;
                V center=new V(px+.5,0,pz+.5);
                double t=Math.clamp(center.sub(a).dot(span)/lengthSquared,0,1);
                V edge=a.lerp(b,t);
                if(edge.sub(center).horizontal()>2.5)continue;
                RoadAxis owner=t<.5?main:branch;
                int side=t<.5?mainSide:branchSide;
                double station=owner.nearest(edge).s();
                put(new Block(px,pz,height(edge.y()),owner.route.id(),station,side*(owner.half()+.5),
                    0,rotation(owner.dir(station)),true,true,true),false);
            }
        }
    }
    private static void addVertex(Map<Long,Integer> masks,int x,int z){
        for(int i=0;i<4;i++){
            long k=key(x-(i==1||i==2?1:0),z-(i>=2?1:0));
            masks.merge(k,1<<i,(a,b)->a|b);
        }
    }
    // A line can meet a flat edge head-on at a diagonal approach. Extend
    // one corner onto the paved side so a 122/123 tile can accept the line.
    private void connectLeads(Map<Long,Integer> masks,Map<Long,Double> heights){
        for(long k:List.copyOf(masks.keySet())){
            var outward=switch(masks.get(k)){
                case 3 -> RoadPlan.Facing.SOUTH;
                case 6 -> RoadPlan.Facing.EAST;
                case 12 -> RoadPlan.Facing.NORTH;
                case 9 -> RoadPlan.Facing.WEST;
                default -> null;
            };
            if(outward==null)continue;
            int x=(int)(k>>32)+outward.dx,z=(int)k+outward.dz;
            double y=heights.get(k);
            if(masks.containsKey(key(x,z))||!lead(x,z,y,RoadConnections.opposite(outward)))continue;
            for(int sign:new int[]{-1,1}){
                int dx=outward.dz*sign,dz=outward.dx*sign;
                int ax=x+dx,az=z+dz;
                if(!masks.containsKey(key(ax-outward.dx,az-outward.dz))||masks.containsKey(key(ax,az)))continue;
                var column=columns.get(key(ax,az));
                if(column==null||column.stream().noneMatch(b->!b.walk()&&b.material()==0&&Math.abs(b.top()*.5-y)<1))continue;
                heights.put(key(x,z),y);
                heights.put(key(ax,az),y);
                addVertex(masks,x+Math.max(0,dx-outward.dx),z+Math.max(0,dz-outward.dz));
                break;
            }
        }
    }
    private boolean lead(int x,int z,double y,RoadPlan.Facing port){
        var list=columns.get(key(x,z));
        if(list==null)return false;
        for(Block b:list){
            if((b.material()!=125&&b.material()!=106)||Math.abs(b.top()*.5-y)>=1)continue;
            var tile=new RoadPlan.Tile(RoadPlan.Kind.WHITE,b.material()==106,
                RoadPlan.Facing.values()[b.rotation()],b.half());
            if(RoadConnections.exits(tile).contains(port))return true;
        }
        return false;
    }
    Plan finish(List<Node> nodes){
        paint.forEach(Runnable::run);
        // A late join can transfer the whole edge stripe to a later draw call.
        // Resolve combined white/hatched tiles only after all stripes are final.
        gorePaint.forEach(Runnable::run);
        List<Block> result=new ArrayList<>(size);
        for(var list:columns.values())for(Block b:list){
            result.add(b);
            if(b.walk()||!design.halves())continue;
            checkStep(b,b.x()+1,b.z());
            checkStep(b,b.x(),b.z()+1);
        }
        return new Plan(List.copyOf(result),List.copyOf(nodes),List.copyOf(issues));
    }
    private void checkStep(Block b,int x,int z){
        var next=columns.get(key(x,z));
        if(next==null)return;
        for(Block other:next){
            int difference=Math.abs(other.top()-b.top());
            if(!other.walk()&&difference>1&&difference<2*design.clearance()&&(b.road()==other.road()||b.modified()&&other.modified()))
                problem(new V(x+.5,b.top()*.5,z+.5),"路面台阶超过半格，请延长坡段或调整接点标高");
        }
    }
}
