package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;
import static cn.axiomroads.loft.road.RoadSurface.Section;
import cn.axiomroads.loft.road.RoadJunctions.Link;

/** Shared 2D, Axiom preview and placement geometry. */
public final class RoadPlanner {
    private record Cut(double start,double end) {}
    private final Map<RoadAxis,List<Cut>> cuts=new HashMap<>();
    private final Map<RoadAxis,List<Ramp>> ramps=new LinkedHashMap<>();
    private final List<Runnable> rebuild=new ArrayList<>();
    private final Design design;
    private final RoadSurface surface;

    public static Plan plan(Design design){
        List<RoadAxis> axes=design.roads().stream().filter(r->r.points().size()>1).map(RoadAxis::new).toList();
        var junctions=new RoadJunctions(design,axes);
        var planner=new RoadPlanner(design,junctions.issues);
        for(Link link:junctions.links){
            switch(link.node().kind()){
                case CROSS -> planner.crossing(link);
                case MERGE,EXIT -> planner.ramp(link);
                case CONTINUE -> planner.extension(link);
                default -> {}
            }
        }
        planner.ramps.forEach(planner::planRamps);
        for(RoadAxis axis:axes)planner.normal(axis);
        planner.rebuild.forEach(Runnable::run);
        return planner.surface.finish(junctions.links.stream().map(Link::node).toList());
    }
    private RoadPlanner(Design design,List<Issue> issues){
        this.design=design;
        surface=new RoadSurface(design,issues);
    }
    private void cut(RoadAxis axis,double a,double b){
        var ranges=cuts.computeIfAbsent(axis,ignored->new ArrayList<>());
        Cut next=new Cut(Math.min(a,b),Math.max(a,b));
        for(var other:ranges){
            double overlap=Math.min(other.end,next.end)-Math.max(other.start,next.start);
            if(overlap>1.0)surface.problem(axis.at(Math.max(other.start,next.start)),
                "相邻路口占地重叠 "+(int)Math.ceil(overlap)+" 格，请缩小圆角或移动接点");
        }
        ranges.add(next);
    }
    private void normal(RoadAxis axis){
        if(axis.route.existing())return;
        var ranges=cuts.getOrDefault(axis,List.of());
        double from=0;
        for(Cut cut:ranges.stream().sorted(Comparator.comparingDouble(Cut::start)).toList()){
            normalSegment(axis,from,cut.start);
            from=Math.max(from,cut.end);
        }
        normalSegment(axis,from,axis.length);
    }
    private void normalSegment(RoadAxis axis,double from,double to){
        if(to-from<1e-6)return;
        var section=new ArrayList<Section>();
        int count=(int)Math.ceil((to-from)*3);
        for(int i=0;i<=count;i++){
            if((i&255)==0&&Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
            double s=from+(to-from)*i/count;
            V dir=sectionDirection(axis,s);
            double extend=(i==0&&from==0)?-.5:(i==count&&to==axis.length)?.5:0;
            section.add(new Section(axis.at(s).add(dir.mul(extend)),dir,s,-axis.half(),axis.half(),false));
            if(section.size()>=4096){
                Section keep=section.getLast();
                flush(axis,section);
                section.add(keep);
            }
        }
        flush(axis,section);
    }
    private static V sectionDirection(RoadAxis axis,double s){
        return flat(axis.at(Math.min(axis.length,s+.5)).sub(axis.at(Math.max(0,s-.5)))).unit();
    }
    private void flush(RoadAxis axis,List<Section> list){
        if(list.size()>1){
            pavement(axis,list,true);
            stripes(axis,list);
        }
        list.clear();
    }
    private void pavement(RoadAxis axis,List<Section> list,boolean sidewalks){
        for(int i=1;i<list.size();i++){
            var a=list.get(i-1);
            var b=list.get(i);
            surface.strip(axis,a,b,false,0);
            if(sidewalks){
                surface.strip(axis,a,b,true,1);
                surface.strip(axis,a,b,true,-1);
            }
        }
    }
    private void stripes(RoadAxis axis,List<Section> list){
        for(var stripe:axis.route.profile().stripes()){
            stripe(axis,list,stripe);
        }
    }
    private void stripe(RoadAxis axis,List<Section> list,Stripe stripe){
        if(axis.route.flow()!=Flow.BOTH&&stripe.pattern().contains(113))return;
        List<V> line=new ArrayList<>();
        int last=0;
        for(Section section:list){
            int next=stripe.at(section.station());
            if(next!=last){
                surface.line(line,last);
                line.clear();
                last=next;
            }
            if(next!=0)line.add(section.point(stripe.offset()));
        }
        surface.line(line,last);
    }
    private static final class Arm {
        final RoadAxis axis;
        final int sign;
        final double station;
        final V dir;
        final boolean inbound;
        final Turn turn;
        final double extra;
        final int inside;
        double from,to,stop,reach;
        Arm(RoadAxis axis,double station,int sign,Settings settings,boolean left){
            this.axis=axis;
            this.station=station;
            this.sign=sign;
            dir=axis.dir(station+.01*sign).mul(sign);
            inbound=axis.route.flow()==Flow.BOTH||axis.route.travel()==-sign;
            turn=inbound?settings.turn(new ArmKey(axis.route.id(),sign)):Turn.SHARED;
            extra=turn==Turn.WIDEN||turn==Turn.ISLAND?settings.lane():0;
            inside=left?-1:1;
        }
        double width(int side){return axis.half()+(side==inside?extra:0);}
        int walk(int side){return axis.route.profile().verge(side*sign);}
        boolean hasCrosswalk(Settings settings){
            return settings.crossing()&&!axis.route.highway()&&stop>Math.max(from,to)+3;
        }
        V point(V center,double s,double offset){return center.add(dir.mul(s)).add(side(dir).mul(offset));}
        double angle(){return Math.atan2(dir.z(),dir.x());}
    }
    private record Corner(Arm a,Arm b,double sweep,V center,double radius){
        List<V> arc(double padding){
            double r=Math.max(0,radius-padding);
            int count=Math.max(2,(int)Math.ceil(sweep*r*3));
            List<V> points=new ArrayList<>();
            for(int i=0;i<=count;i++){
                double angle=a.angle()-Math.PI/2-sweep*i/count;
                points.add(center.add(new V(Math.cos(angle)*r,0,Math.sin(angle)*r)));
            }
            return points;
        }
    }
    private void crossing(Link link){
        Settings settings=link.node().settings();
        V center=link.node().center();
        List<Arm> arms=new ArrayList<>();
        for(int sign:new int[]{-1,1}){
            if((sign<0?link.s():link.main().length-link.s())>.1)
                arms.add(new Arm(link.main(),link.s(),sign,settings,design.leftHand()));
            if((sign<0?link.t():link.branch().length-link.t())>.1)
                arms.add(new Arm(link.branch(),link.t(),sign,settings,design.leftHand()));
        }
        if(arms.size()==2){extension(link);return;}
        arms.sort(Comparator.comparingDouble(Arm::angle));
        var corners=new ArrayList<Corner>();
        for(int i=0;i<arms.size();i++){
            Arm a=arms.get(i),b=arms.get((i+1)%arms.size());
            double gap=b.angle()-a.angle();
            if(gap<0)gap+=Math.PI*2;
            if(gap<.08){
                surface.problem(center,"交角过小，请调整支路或指定汇入");
                return;
            }
            double radius=settings.radius();
            if(gap>=Math.PI-.01){
                a.to=b.from=0;
                corners.add(new Corner(a,b,0,center,0));
                continue;
            }
            double wa=a.width(-1)+radius,wb=b.width(1)+radius;
            a.to=(wb+wa*Math.cos(gap))/Math.sin(gap);
            b.from=(wa+wb*Math.cos(gap))/Math.sin(gap);
            corners.add(new Corner(a,b,Math.PI-gap,a.point(center,a.to,-wa),radius));
        }
        for(Arm arm:arms){
            double tangent=Math.max(arm.from,arm.to);
            arm.stop=tangent+(settings.crossing()&&!arm.axis.route.highway()?4.5:1.5);
            double available=arm.sign<0?arm.station:arm.axis.length-arm.station;
            double required=arm.stop+(arm.extra>0?16:3);
            arm.reach=Math.min(available,Math.ceil(required));
            arm.stop=Math.min(arm.stop,arm.reach-.5);
            if(available<tangent+1||arm.extra>0&&available<required)
                surface.problem(arm.axis.at(arm.station+arm.sign*available),"路口需再延长 "+(int)Math.ceil(required-available)+" 格");
            if(arm.turn==Turn.RESERVED&&arm.axis.half()<settings.lane()*1.5&&arm.axis.route.flow()==Flow.BOTH)
                surface.problem(center,"右转专用需要第二条进口车道，或改为外扩");
            cut(arm.axis,arm.station,arm.station+arm.sign*arm.reach);
        }
        rebuild.add(()->{
            List<V> outline=new ArrayList<>();
            for(Corner corner:corners){
                Arm a=corner.a;
                List<V> low=edge(link,a,1,0),high=edge(link,a,-1,0);
                outline.addAll(low);
                outline.addAll(high.reversed());
                if(corner.radius>0)outline.addAll(corner.arc(0));
                sidewalk(link,a,1,low);
                sidewalk(link,a,-1,high);
                roundCorner(link,corner);
                markings(link,a);
            }
            surface.fill(outline,link.main(),link.s(),link.main(),link.s(),0,false);
            for(Arm arm:arms)approach(link,arm);
            for(Corner corner:corners){
                Arm incoming=design.leftHand()?corner.a:corner.b;
                if(corner.radius>0&&incoming.turn==Turn.ISLAND)island(link,corner);
            }
        });
    }

    private List<V> edge(Link link,Arm arm,int side,double padding){
        double start=side>0?arm.from:arm.to;
        double end=Math.max(arm.reach,start);
        // The curb continues around the corner. The painted edge ends before the crossing.
        double first=start;
        if(padding<0){
            double limit=arm.hasCrosswalk(link.node().settings())?arm.stop-1:arm.stop;
            first=Math.clamp(limit,start,end);
        }
        V p=link.node().center();
        var result=new ArrayList<V>();
        int count=Math.max(1,(int)Math.ceil((end-first)*2));
        for(int i=0;i<=count;i++){
            double s=first+(end-first)*i/count;
            double w=arm.width(side);
            if(side==arm.inside)w-=arm.extra*ease((s-arm.stop-5)/9);
            V local=arm.point(p,s,side*(w+padding));
            V target=arm.axis.offset(arm.station+arm.sign*s,arm.sign*side*(w+padding));
            V pos=local.lerp(target,ease((s-start)/Math.max(.1,end-start)));
            result.add(pos);
        }
        return result;
    }
    private void sidewalk(Link link,Arm arm,int side,List<V> edge){
        int width=arm.walk(side);
        if(width>0){
            var band=new ArrayList<>(edge);
            band.addAll(edge(link,arm,side,width).reversed());
            surface.fill(band,arm.axis,arm.station,link.main(),link.s(),side*arm.sign,false);
        }
        surface.line(edge(link,arm,side,-.5),125);
    }
    private void roundCorner(Link link,Corner corner){
        Arm a=corner.a,b=corner.b;
        double width=Math.max(a.walk(-1),b.walk(1));
        if(corner.radius==0||width==0)return;
        var band=new ArrayList<>(corner.arc(0));
        band.addAll(corner.arc(width).reversed());
        surface.fill(band,a.axis,a.station,link.main(),link.s(),-a.sign,false);
    }

    private void island(Link link,Corner corner){
        Arm a=corner.a,b=corner.b;
        double width=link.node().settings().lane();
        double offset=width+Math.max(3,corner.radius*.8);
        V p=link.node().center();
        V start=a.point(p,a.to+offset,-a.width(-1)+width*.5);
        V end=b.point(p,b.from+offset,b.width(1)-width*.5);
        List<Section> path=new ArrayList<>();
        double handle=4.0/3*Math.tan(corner.sweep/4)*(corner.radius+width*.5+offset);
        V u=start.sub(a.dir.mul(handle)),v=end.sub(b.dir.mul(handle));
        for(int i=0;i<=48;i++){
            double t=i/48.;
            V pos=bezier(start,u,v,end,t);
            V dir=flat(bezier(start,u,v,end,t+.001).sub(bezier(start,u,v,end,t-.001))).unit();
            path.add(new Section(pos,dir,link.s(),-width*.5,width*.5,true));
        }
        pavement(a.axis,path,false);
        var inner=path.stream().map(s->s.point(.65-width*.5)).toList();
        var outer=path.stream().map(s->s.point(width*.5-.65)).toList();
        surface.line(inner,125);
        surface.line(outer,125);
        var refuge=new ArrayList<>(corner.arc(-width));
        for(int i=path.size()-3;i>=2;i--)refuge.add(path.get(i).point(-width*.5-.2));
        surface.fill(refuge,a.axis,a.station,link.main(),link.s(),-a.sign,true);
        if(link.node().settings().crossing()){
            int i=path.size()/2;
            var first=path.get(i-4);
            var last=path.get(i+4);
            int angle=Math.floorMod((int)Math.round(Math.atan2(first.tangent().x(),-first.tangent().z())/(Math.PI/2)),4);
            surface.area(List.of(first.point(1-width*.5),first.point(width*.5-1),
                last.point(width*.5-1),last.point(1-width*.5)),105,angle);
        }
    }

    private void approach(Link link,Arm arm){
        double begin=Math.max(arm.from,arm.to);
        if(begin>=arm.reach)return;
        List<Section> path=new ArrayList<>();
        int count=(int)Math.ceil((arm.reach-begin)*3);
        for(int i=0;i<=count;i++){
            double t=(double)i/count,d=begin+t*(arm.reach-begin);
            double s=arm.station+arm.sign*d;
            V pos=arm.point(link.node().center(),d,0).lerp(arm.axis.at(s),ease(t));
            double main=link.main().at(link.s()+flat(pos.sub(link.node().center())).dot(link.main().dir(link.s()))).y();
            pos=atY(pos,main+(arm.axis.at(s).y()-main)*ease(t));
            V dir=arm.dir.lerp(arm.axis.dir(s).mul(arm.sign),ease(t)).unit();
            double extra=arm.extra*(1-ease((d-arm.stop-5)/9));
            path.add(new Section(pos,dir,s,-arm.axis.half()-(arm.inside<0?extra:0),arm.axis.half()+(arm.inside>0?extra:0),true));
        }
        for(int i=1;i<path.size();i++)surface.strip(arm.axis,path.get(i-1),path.get(i),false,0);
    }
    private void markings(Link link,Arm arm){
        V center=link.node().center();
        Settings settings=link.node().settings();
        double sign=arm.inside;
        double left=arm.width(1),right=arm.width(-1);
        double stop=arm.stop;
        int facing=Math.floorMod((int)Math.round(Math.atan2(arm.dir.x(),-arm.dir.z())/(Math.PI/2)),4);
        if(arm.hasCrosswalk(settings)){
            bar(arm,center,stop-3.5,stop-1.5,-right+1,left-1,105,facing);
        }
        for(var stripe:arm.axis.route.profile().stripes()){
            if(Math.abs(stripe.offset())>=arm.axis.half()-.55)continue;
            int code=stripe.pattern().stream().filter(value->value!=0).findFirst().orElse(0);
            if(arm.axis.route.flow()!=Flow.BOTH&&code==113)continue;
            V start=arm.point(center,stop,stripe.offset()*arm.sign);
            surface.line(List.of(start,arm.axis.offset(arm.station+arm.sign*arm.reach,stripe.offset())),code);
        }
        if(arm.turn!=Turn.SHARED){
            double separator=sign*(arm.axis.half()+(arm.extra>0?0:-settings.lane()));
            surface.line(List.of(arm.point(center,stop,separator),arm.point(center,Math.min(stop+6,arm.reach),separator)),125);
        }
        if(arm.inbound){
            double inside=arm.axis.route.flow()==Flow.BOTH?0:1.5-arm.axis.half();
            double outside=arm.axis.half()+(arm.turn==Turn.ISLAND?0:arm.extra);
            surface.stopLine(arm.point(center,stop,sign*inside),
                arm.point(center,stop,sign*Math.max(0,outside-1.5)),(facing+2)%4);
        }
    }
    private void bar(Arm arm,V center,double a,double b,double low,double high,int code,int rotation){
        surface.area(List.of(arm.point(center,a,low),arm.point(center,b,low),arm.point(center,b,high),arm.point(center,a,high)),code,rotation);
    }

    private void extension(Link link){
        RoadAxis a=link.main(),b=link.branch();
        if(Math.min(link.s(),a.length-link.s())>.1||Math.min(link.t(),b.length-link.t())>.1)return;
        double start=link.s()<.1?Math.min(8,a.length):Math.max(0,a.length-8);
        double end=link.t()<.1?Math.min(8,b.length):Math.max(0,b.length-8);
        cut(a,start,link.s());
        cut(b,end,link.t());
        rebuild.add(()->{
            V from=a.at(start),to=b.at(end);
            V u=a.at(link.s()),v=b.at(link.t());
            List<Section> path=new ArrayList<>();
            for(int i=0;i<=64;i++){
                double t=i/64.;
                V pos=bezier(from,u,v,to,t);
                V dir=flat(bezier(from,u,v,to,t+.001).sub(bezier(from,u,v,to,t-.001))).unit();
                double w=a.half()+(b.half()-a.half())*ease(t);
                path.add(new Section(pos,dir,start+t*from.distance(to),-w,w,true));
            }
            pavement(a,path,true);
            for(var stripe:a.route.profile().stripes()){
                var line=path.stream().map(p->p.point(stripe.offset()*p.high()/a.half())).toList();
                surface.line(line,stripe.at(start));
            }
        });
    }

    private record Ramp(Link link,int side,int along,int away,double start,double before,double end){
        double low(){return Math.min(before,end);}
        double high(){return Math.max(before,end);}
        double width(){return link.node().settings().lane();}
        Ramp to(double station){return new Ramp(link,side,along,away,start,before,station);}
    }

    private void ramp(Link link){
        RoadAxis main=link.main(),branch=link.branch();
        Settings settings=link.node().settings();
        double s=link.s(),t=link.t();
        int away=t<branch.length/2?1:-1;
        int along=branch.dir(t).dot(main.dir(s))*away>0?-1:1;
        int side=branch.at(t+away*Math.min(12,branch.length)).sub(main.at(s)).dot(side(main.dir(s)))>0?1:-1;
        int traffic=link.node().kind()==Join.MERGE?along:-along;
        if(main.route.flow()==Flow.BOTH&&traffic*side!=(design.leftHand()?1:-1)){
            surface.problem(main.at(s),"匝道接入对向车道，请换侧或反转方向");
            return;
        }
        double span=settings.parallel()+settings.taper();
        double connect=Math.min(branch.length,Math.max(16,settings.lane()*6));
        double start=t+away*connect;
        double end=s+span*along;
        double before=main.nearest(branch.at(start)).s();
        if(connect<6||(s-before)*along<3){
            surface.problem(main.at(s),"匝道空间不足，需平行及渐变段 "+(int)span+" 格");
            return;
        }
        ramps.computeIfAbsent(main,ignored->new ArrayList<>()).add(new Ramp(link,side,along,away,start,before,end));
    }

    // Mainline cuts describe longitudinal extent only. Opposite verges are
    // independent, and facing tapers on one verge can share an auxiliary lane.
    private void planRamps(RoadAxis main,List<Ramp> ramps){
        ramps.sort(Comparator.comparingDouble(r->r.link.s()));
        var groups=new ArrayList<Ramp>();
        for(int side:new int[]{-1,1}){
            var same=ramps.stream().filter(r->r.side==side).toList();
            for(int i=0;i<same.size();i++){
                Ramp a=same.get(i);
                if(i+1<same.size()){
                    Ramp b=same.get(i+1);
                    double distance=b.link.s()-a.link.s();
                    if(a.along==1&&b.along==-1&&a.end>=b.end&&distance>=2
                        &&a.link.node().kind()!=b.link.node().kind()){
                        double mid=a.link.s()+distance*.5;
                        double width=(a.width()+b.width())*.5;
                        addRamp(groups,a.to(mid),width);
                        addRamp(groups,b.to(mid),width);
                        i++;
                        continue;
                    }
                }
                addRamp(groups,a,0);
            }
        }
        groups.sort(Comparator.comparingDouble(Ramp::low));
        for(int i=0;i<groups.size();){
            double from=groups.get(i).low(),to=groups.get(i).high();
            int first=i++;
            while(i<groups.size()&&groups.get(i).low()<=to)to=Math.max(to,groups.get(i++).high());
            cut(main,from,to);
            var group=groups.subList(first,i);
            double end=to;
            rebuild.add(()->mainline(main,from,end,group));
        }
    }

    private void addRamp(List<Ramp> group,Ramp ramp,double sharedWidth){
        RoadAxis main=ramp.link.main();
        if(ramp.end<0||ramp.end>main.length){
            int span=(int)Math.ceil(Math.abs(ramp.end-ramp.link.s()));
            surface.problem(main.at(ramp.link.s()),"匝道空间不足，需平行及渐变段 "+span+" 格");
            return;
        }
        for(Ramp other:group){
            if(other.side!=ramp.side)continue;
            double start=Math.max(other.low(),ramp.low());
            if(Math.min(other.high(),ramp.high())-start>1)
                surface.problem(main.at(start),"同侧匝道接入区重叠，请移动接点或缩短平行及渐变段");
        }
        group.add(ramp);
        cut(ramp.link.branch(),ramp.start,ramp.link.t());
        rebuild.add(()->buildRamp(ramp,sharedWidth));
    }

    private List<Section> mainSections(RoadAxis main,double from,double to){
        var road=new ArrayList<Section>();
        int count=Math.max(1,(int)Math.ceil((to-from)*3));
        for(int i=0;i<=count;i++){
            double u=from+(to-from)*i/count;
            road.add(new Section(main.at(u),sectionDirection(main,u),u,-main.half(),main.half(),true));
        }
        return road;
    }
    private void mainline(RoadAxis main,double from,double to,List<Ramp> group){
        var road=mainSections(main,from,to);
        pavement(main,road,false);
        for(Stripe stripe:main.route.profile().stripes()){
            if(Math.abs(stripe.offset())<main.half()-.6)stripe(main,road,stripe);
        }
        // The ramp owns the edge stripe and curb only on its own side.
        for(int side:new int[]{-1,1}){
            double cursor=from;
            for(Ramp ramp:group)if(ramp.side==side){
                freeEdge(main,side,cursor,ramp.low());
                cursor=Math.max(cursor,ramp.high());
            }
            freeEdge(main,side,cursor,to);
        }
    }
    private void freeEdge(RoadAxis main,int side,double from,double to){
        if(to-from<1e-6)return;
        var road=mainSections(main,from,to);
        for(int i=1;i<road.size();i++)surface.strip(main,road.get(i-1),road.get(i),true,side);
        for(Stripe stripe:main.route.profile().stripes()){
            if(stripe.offset()*side>=main.half()-.6)stripe(main,road,stripe);
        }
    }
    private void buildRamp(Ramp ramp,double sharedWidth){
        Link link=ramp.link;
        RoadAxis main=link.main(),branch=link.branch();
        Settings settings=link.node().settings();
        int side=ramp.side,along=ramp.along,away=ramp.away;
        double s=link.s(),t=link.t(),before=ramp.before,start=ramp.start;
        double span=Math.abs(ramp.end-s);
        double edge=main.half(),width=settings.lane();
        List<Section> road=new ArrayList<>(),connector=new ArrayList<>();
        List<V> divider=new ArrayList<>(),outer=new ArrayList<>();
        // The connector ends at s. Keep that exact section on both sides of
        // the change in width, even when the approach length is fractional.
        int approachCount=(int)Math.ceil(Math.abs(s-before)*3);
        for(int i=0;i<approachCount;i++){
            double u=before+(s-before)*i/approachCount;
            var part=new Section(main.at(u),sectionDirection(main,u),u,-edge,edge,true);
            road.add(part);
            divider.add(part.point(side*(edge-.5)));
        }
        road.add(new Section(main.at(s),sectionDirection(main,s),s,-edge,edge,true));
        int n=(int)Math.ceil(span*3);
        for(int i=0;i<=n;i++){
            double d=span*i/n,u=s+d*along;
            double extra=sharedWidth>0?width+(sharedWidth-width)*ease(d/span)
                :width*(1-ease((d-settings.parallel())/settings.taper()));
            var part=new Section(main.at(u),sectionDirection(main,u),u,-edge+Math.min(0,side*extra),edge+Math.max(0,side*extra),true);
            road.add(part);
            outer.add(part.point(side*(edge+extra-.5)));
            double phase=sharedWidth>0&&along<0?2*span-d:d;
            if(d<3||(sharedWidth>0||d<settings.parallel()+settings.taper()*.65)&&phase%5<3)
                divider.add(part.point(side*(edge-.5)));
            else {
                surface.line(divider,125);
                divider=new ArrayList<>();
            }
        }
        surface.line(divider,125);
        V p=branch.at(start),q=main.at(s).add(side(sectionDirection(main,s)).mul(side*(edge+width*.5)));
        double handle=p.sub(q).horizontal()/3;
        V u=p.add(branch.at(start-away).sub(p).mul(handle));
        V v=q.add(main.at(s-along).sub(main.at(s)).mul(handle));
        int localSide=side*along;
        List<V> inside=new ArrayList<>(),outside=new ArrayList<>(),rim=new ArrayList<>();
        int first=0;
        double goreStart=before;
        for(int i=0;i<=96;i++){
            double f=i/96.;
            V pos=bezier(p,u,v,q,f);
            V dir;
            if(i==0)dir=sectionDirection(branch,start).mul(-away);
            else if(i==96)dir=sectionDirection(main,s).mul(along);
            else dir=flat(bezier(p,u,v,q,f+.001).sub(bezier(p,u,v,q,f-.001))).unit();
            double reach=branch.half()+(width*.5-branch.half())*ease(f);
            V inner=pos.add(side(dir).mul(-localSide*(reach-.5)));
            double station=Math.clamp(main.nearest(inner).s(),Math.min(before,s),Math.max(before,s));
            V border=main.at(station).add(side(sectionDirection(main,station)).mul(side*(edge-.5)));
            rim.add(border);
            // Follow the main grade as the two edges converge. Keep one
            // continuous interval back from the nose, including on slopes.
            double gap=inner.sub(border).horizontal();
            double blend=ease(f*2)*ease((4-gap)/3);
            pos=atY(pos,pos.y()+(border.y()-pos.y())*blend);
            if(gap>width*2.5+.5){
                first=i;
                goreStart=station;
            }
            var section=new Section(pos,dir,start+(t-start)*f,-reach,reach,true);
            connector.add(section);
            inside.add(section.point(-localSide*(reach-.5)));
            outside.add(section.point(localSide*(reach-.5)));
        }
        pavement(branch,connector,false);
        for(int i=1;i<road.size();i++){
            var a=road.get(i-1);var b=road.get(i);
            if((a.station()-s)*along>=0)surface.strip(main,a,b,false,0);
            if((a.station()-s)*along>=0||(a.station()-goreStart)*along<0)
                surface.strip(main,a,b,true,side);
        }
        for(int i=1;i<connector.size();i++){
            var a=connector.get(i-1);var b=connector.get(i);
            // Sections run towards the main road, even for a branch drawn
            // outwards. Keep the template's left and right in route space.
            if(away>0){a=a.reversed();b=b.reversed();}
            surface.strip(branch,a,b,true,-localSide*away);
            if(i<=first)surface.strip(branch,a,b,true,localSide*away);
        }
        surface.line(inside,125);
        outside.addAll(outer);
        surface.line(outside,125);
        surface.gore(rim.subList(first,rim.size()),inside.subList(first,inside.size()),main,side,branch,localSide*away);
    }
}
