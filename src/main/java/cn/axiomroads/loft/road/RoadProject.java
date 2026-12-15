package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;

/** World coordinates are road top elevations, never block origins. */
public final class RoadProject {
    public enum Flow { BOTH, FORWARD, REVERSE }
    public enum Join { AUTO, CROSS, MERGE, EXIT, OVERPASS, OPEN, CONTINUE }
    public enum Turn { SHARED, RESERVED, WIDEN, ISLAND }
    public record Stripe(double offset, List<Integer> pattern) {
        public Stripe { pattern = List.copyOf(pattern); }
        int at(double s) { return pattern.get(Math.floorMod(Math.round(s),pattern.size())); }
    }
    public record Profile(int width, int left, int right, boolean concrete, List<Stripe> stripes) {
        public Profile {
            if (width < 2 || left < 0 || right < 0) throw new IllegalArgumentException("请检查道路断面宽度");
            stripes = List.copyOf(stripes);
        }
        public static Profile standard(int width,int walk,boolean concrete) {
            double side=(width-1)*.5;
            var markings=new ArrayList<Stripe>();
            for(double offset:new double[]{-side,side}) markings.add(new Stripe(offset,List.of(125)));
            if(width>=5) markings.add(new Stripe(0,List.of(113)));
            return new Profile(width,walk,walk,concrete,markings);
        }
        public double half(){return width*.5;}
        public int verge(int side){return side<0?left:right;}
        Profile mirror(){
            var markings=stripes.reversed().stream()
                .map(line->new Stripe(-line.offset(),line.pattern())).toList();
            return new Profile(width,right,left,concrete,markings);
        }
    }
    public record Route(int id, List<V> points, Profile profile, Flow flow, boolean curve, boolean highway,
                        boolean existing, int template, boolean mirrored) {
        public Route { points=List.copyOf(points); }
        public Route(int id,List<V> points,Profile profile,Flow flow,boolean curve,boolean highway,
                     boolean existing,int template){
            this(id,points,profile,flow,curve,highway,existing,template,false);
        }
        public Route points(List<V> values){return new Route(id,values,profile,flow,curve,highway,existing,template,mirrored);}
        public Route profile(Profile value,int slot){
            return new Route(id,points,value,flow,curve,highway,existing,slot,slot==template&&mirrored);
        }
        public Route flipTemplate(){
            if(existing)return this;
            return new Route(id,points,profile.mirror(),flow,curve,highway,false,template,!mirrored);
        }
        public Route options(Flow direction,boolean smooth,boolean express){
            return new Route(id,points,profile,direction,smooth,express,existing,template,mirrored);
        }
        int travel(){return flow==Flow.REVERSE?-1:1;}
    }
    public record Key(int first,int second,int index) {}
    public record ArmKey(int road,int direction) {}
    public record Settings(Join kind,double radius,int parallel,int taper,int lane,boolean crossing,
                           Map<ArmKey,Turn> turns) {
        public Settings { turns=Map.copyOf(turns); }
        public static Settings defaults(){return new Settings(Join.AUTO,4,24,20,4,true,Map.of());}
        public Turn turn(ArmKey key){return turns.getOrDefault(key,Turn.SHARED);}
    }
    public record Design(List<Route> roads,Map<Key,Settings> options,boolean leftHand,boolean halves,double clearance) {
        public Design { roads=List.copyOf(roads); options=Map.copyOf(options); }
        public static Design empty(){return new Design(List.of(),Map.of(),false,true,5);}
        public Design extend(int index,V position,boolean first){
            Route route=roads.get(index);
            if(route.existing)throw new IllegalArgumentException("请先转为新建道路");
            var points=new ArrayList<>(route.points);
            if(first)points.addFirst(position);
            else points.add(position);
            var changed=new ArrayList<>(roads);
            changed.set(index,route.points(points));
            var next=new Design(changed,options,leftHand,halves,clearance);
            if(options.keySet().stream().noneMatch(k->k.first==route.id||k.second==route.id))return next;
            return RoadJunctions.retainSettings(this,next,route.id);
        }
        public Design deleteRoad(int index){
            var remaining=new ArrayList<>(roads);
            Route removed=remaining.remove(index);
            if(remaining.isEmpty()){
                Route first=new Route(1,List.of(),removed.profile,Flow.BOTH,true,false,false,removed.template,removed.mirrored);
                return new Design(List.of(first),Map.of(),leftHand,halves,clearance);
            }
            return new Design(remaining,options,leftHand,halves,clearance).renumber();
        }

        /** Route numbers are also used by junctions and their individual turn lanes. */
        Design renumber(){
            Map<Integer,Integer> ids=new HashMap<>();
            List<Route> ordered=new ArrayList<>(roads.size());
            for(Route route:roads){
                int number=ordered.size()+1;
                if(ids.put(route.id,number)!=null)throw new IllegalArgumentException("工程路线编号重复");
                ordered.add(new Route(number,route.points,route.profile,route.flow,route.curve,
                    route.highway,route.existing,route.template,route.mirrored));
            }
            Map<Key,Settings> junctions=new HashMap<>();
            options.forEach((key,settings)->{
                Integer first=ids.get(key.first),second=ids.get(key.second);
                if(first==null||second==null)return;
                Map<ArmKey,Turn> turns=new HashMap<>();
                settings.turns.forEach((arm,turn)->{
                    Integer road=ids.get(arm.road);
                    if(road!=null)turns.put(new ArmKey(road,arm.direction),turn);
                });
                junctions.put(new Key(first,second,key.index),new Settings(settings.kind,settings.radius,
                    settings.parallel,settings.taper,settings.lane,settings.crossing,turns));
            });
            return new Design(ordered,junctions,leftHand,halves,clearance);
        }
        /** A branch on a segment follows that segment at its original fraction during a drag. */
        public Design move(int index,int control,V position){
            Route parent=roads.get(index);
            if(parent.existing())return this;
            V previous=parent.points.get(control);
            List<Route> changed=new ArrayList<>(roads);
            var updated=new ArrayList<>(parent.points);
            updated.set(control,position);
            Route moved=parent.points(updated);
            changed.set(index,moved);
            RoadAxis oldAxis=parent.points.size()<2?null:new RoadAxis(parent);
            RoadAxis newAxis=oldAxis==null?null:new RoadAxis(moved);
            for(int i=0;i<roads.size();i++){
                Route other=roads.get(i);
                if(i==index||other.existing||other.points.isEmpty())continue;
                List<V> points=new ArrayList<>(other.points);
                for(int end:new int[]{0,points.size()-1}){
                    V p=other.points.get(end);
                    if(p.distance(previous)<.001)points.set(end,position);
                    else if(oldAxis!=null){
                        var hit=oldAxis.nearest(p);
                        if(hit.distance()>.02||Math.abs(hit.position().y()-p.y())>.1)continue;
                        int segment=hit.control();
                        if(control!=segment&&control!=segment+1)continue;
                        double fraction=oldAxis.fraction(segment,hit.s());
                        points.set(end,newAxis.onSpan(segment,fraction));
                    }
                }
                changed.set(i,other.points(points));
            }
            return new Design(changed,options,leftHand,halves,clearance);
        }
    }
    public record Node(Key key,V center,Join kind,List<ArmKey> arms,Settings settings) {}
    public record Issue(V at,String reason) {}
    public record Block(int x,int z,int top,int road,double along,double lateral,int material,int rotation,
                        boolean walk, boolean modified, boolean throughVerge) {
        public int y(){return Math.floorDiv(top-1,2);}
        public boolean half(){return (top&1)!=0;}
        public Block mark(int code,int facing){
            return new Block(x,z,top,road,along,lateral,code,facing,walk,modified,throughVerge);
        }
    }
    public record Plan(List<Block> blocks,List<Node> nodes,List<Issue> issues) {}
    static double cross(V a,V b){return a.x()*b.z()-a.z()*b.x();}
    static V flat(V v){return new V(v.x(),0,v.z());}
    static V side(V v){return new V(v.z(),0,-v.x());}
    static V atY(V v,double y){return new V(v.x(),y,v.z());}
    static double ease(double t){
        t=Math.clamp(t,0,1);
        return t*t*(3-2*t);
    }
    static int grid(double a){return (int)Math.floor(a);}
    static long key(int x,int z){return ((long)x<<32) | (z&0xffffffffL);}
    static V bezier(V a,V b,V c,V d,double t){
        V middle=b.lerp(c,t);
        return a.lerp(b,t).lerp(middle,t).lerp(middle.lerp(c.lerp(d,t),t),t);
    }
    private RoadProject(){}
}
