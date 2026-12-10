package cn.axiomroads.loft.core;

import java.util.*;
import cn.axiomroads.loft.core.RailPath.V;
import static cn.axiomroads.loft.core.RailPath.require;

/** Horizontal stationing, analytic tangents/curvature and independent vertical profile. */
public final class RailAlignment {
    public static final int FORMAT=1;
    public record Leg(boolean arc,double length,double radius,double angle,double transition) {
        public Leg {
            finite(length,radius,angle,transition);
            if(arc) { RailAlignment.radius(radius);require(Math.abs(angle)>=.1&&Math.abs(angle)<=170,"圆弧转角须为 ±0.1～170°"); }
            else require(length>=1&&length<=4000,"直线长度须为 1～4000 米");
            require(transition>=0&&transition<=500,"缓和曲线长度须为 0～500 米");
        }
    }
    /** A grade change centred at station, over verticalLength. First entry begins at 0. */
    public record Grade(double station,double perMille,double verticalLength) {
        public Grade {finite(station,perMille,verticalLength);require(station>=0&&station<=4000&&Math.abs(perMille)<=70&&verticalLength>=0&&verticalLength<=1000,"坡段里程／坡度／竖曲线长度无效");}
    }
    public record Spec(int mode,List<Double> radii,double radius,double transition,int headingStep,
                       boolean quantize,List<Leg> legs,List<Grade> grades,boolean autoCant,double cantRamp,int straightMask,Map<Integer,RailCurveSpan> spans,double shiftX,double shiftZ) {
        public Spec(int mode,List<Double> radii,double radius,double transition,int headingStep,boolean quantize,List<Leg> legs,List<Grade> grades,boolean autoCant,double cantRamp,int straightMask,Map<Integer,RailCurveSpan> spans){
            this(mode,radii,radius,transition,headingStep,quantize,legs,grades,autoCant,cantRamp,straightMask,spans,0,0);
        }
        public Spec shifted(double x,double z){
            return new Spec(mode,radii,radius,transition,headingStep,quantize,legs,grades,autoCant,cantRamp,straightMask,spans,x,z);
        }
        public Spec(int mode,List<Double> radii,double radius,double transition,int headingStep,boolean quantize,List<Leg> legs,List<Grade> grades,boolean autoCant,double cantRamp,int straightMask){
            this(mode,radii,radius,transition,headingStep,quantize,legs,grades,autoCant,cantRamp,straightMask,Map.of());
        }
        public Spec withSpans(Map<Integer,RailCurveSpan> shapes){
            return new Spec(mode,radii,radius,transition,headingStep,quantize,legs,grades,autoCant,cantRamp,straightMask,shapes,shiftX,shiftZ);
        }
        public Spec(int mode,List<Double> radii,double radius,double transition,int headingStep,boolean quantize,List<Leg> legs,List<Grade> grades,boolean autoCant,double cantRamp){
            this(mode,radii,radius,transition,headingStep,quantize,legs,grades,autoCant,cantRamp,0);
        }
        public static Spec nodes(int mask){return new Spec(3,List.of(),300,0,0,false,List.of(),List.of(),false,24,mask);}
        public boolean straight(int segment){return segment>=0&&(straightMask&(1<<segment))!=0;}
        public static final Spec LEGACY=new Spec(0,List.of(),300,0,0,true,List.of(),List.of(),false,24);
        public Spec {
            radii=List.copyOf(radii);legs=List.copyOf(legs);grades=List.copyOf(grades);spans=Map.copyOf(spans);require(Math.abs(shiftX)<=.5&&Math.abs(shiftZ)<=.5,"股道微移超出格内范围");
            require(spans.keySet().stream().allMatch(i->i>=0&&i<15)&&spans.values().stream().mapToDouble(RailCurveSpan::length).sum()<=4000.02,"区段数据超限");
            require(mode>=0&&mode<=3&&straightMask>=0&&straightMask<32768,"未知定线模式");RailAlignment.radius(radius);finite(transition,cantRamp);
            require(radii.size()<=14&&legs.size()<=64&&grades.size()<=32,"定线参数数量超限");
            for(double r:radii)RailAlignment.radius(r);
            require(headingStep>=0&&headingStep<256&&transition>=0&&transition<=500&&cantRamp>=1&&cantRamp<=500,"定线方向或过渡长度无效");
            for(int i=0;i<grades.size();i++)require(i==0?grades.get(i).station()==0:grades.get(i).station()>grades.get(i-1).station(),"坡段须从里程 0 开始，按变坡点里程递增");
        }
    }
    public record Mark(double station,String kind,double radius) {}
    public static void radius(double r){require(Double.isFinite(r)&&r>=100&&r<=3000,"定线半径须为 100～3000 米");}
    private static void finite(double... a){for(double v:a)require(Double.isFinite(v),"定线参数包含无效数字");}
    public static V direction(double h){return new V(Math.sin(h),0,Math.cos(h));}
    public static double bearing(V d){return Math.atan2(d.x(),d.z());}
    public static double wrap(double h){return Math.atan2(Math.sin(h),Math.cos(h));}
    public static double snapped(double h){return Math.rint(h/(Math.PI/128))*(Math.PI/128);}

    private static final class Piece {
        final V start;final double heading,k,rate,length,station;final V[] table;
        Piece(V p,double h,double k,double rate,double l,double s) {
            start=p;heading=h;this.k=k;this.rate=rate;length=l;station=s;
            if(rate==0)table=null;
            else {table=new V[(int)Math.ceil(l/.25)+1];table[0]=p;for(int i=1;i<table.length;i++){double a=(i-1)*.25,b=Math.min(l,i*.25);table[i]=table[i-1].add(integral(a,b));}}
        }
        double heading(double u){return heading+k*u+rate*u*u/2;}
        V integral(double a,double b) {double d=b-a;return direction(heading(a)).add(direction(heading((a+b)/2)).mul(4)).add(direction(heading(b))).mul(d/6);}
        V at(double u) {
            u=Math.clamp(u,0,length);
            if(table!=null){int i=Math.min((int)(u/.25),table.length-1);return table[i].add(integral(i*.25,u));}
            if(Math.abs(k)<1e-14)return start.add(direction(heading).mul(u));
            return start.add(new V((Math.cos(heading)-Math.cos(heading+k*u))/k,0,(Math.sin(heading+k*u)-Math.sin(heading))/k));
        }
    }
    private final List<Piece> pieces=new ArrayList<>();
    private final List<Mark> marks=new ArrayList<>();
    private final Spec spec;private final double initialY;private double length;
    public RailAlignment(List<V> controls,Spec spec,double fallbackGrade) {
        this(controls,spec,fallbackGrade,null);
    }
    public RailAlignment(List<V> controls,Spec spec,double fallbackGrade,Double initialHeading) {
        this.spec=spec;require(spec.mode()!=0,"未启用铁路定线");
        require(controls.size()>=2&&controls.size()<=16,"铁路定线需要 2～16 个控制点");
        for(var p:controls)require(p.finite(),"控制点不是有效坐标");
        initialY=controls.getFirst().y();
        if(spec.mode()==1)intersections(controls);else extend(controls.getFirst(),initialHeading);
        require(length>=4&&length<=4000.000001,"单次定线水平长度须为 4～4000 米");
        grades=spec.grades().isEmpty()?List.of(new Grade(0,fallbackGrade,0)):spec.grades();
        require(grades.getFirst().verticalLength()==0,"首坡段不应设置竖曲线长度");
        double lastEnd=0;
        for(int i=1;i<grades.size();i++) {
            var g=grades.get(i);double a=g.station()-g.verticalLength()/2,b=g.station()+g.verticalLength()/2;
            require(g.verticalLength()>=2,"变坡点须设置至少 2 米竖曲线，不能生成折角");
            require(a>=lastEnd&&b<=length,"竖曲线重叠、越过线路起终点或坡段超出全长");lastEnd=b;
            marks.add(new Mark(a,"竖曲线起点",0));marks.add(new Mark(b,"竖曲线终点",0));
        }
        marks.add(new Mark(0,"起点",0));marks.add(new Mark(length,"终点",0));
        marks.sort(Comparator.comparingDouble(Mark::station));
    }
    private final List<Grade> grades;
    private void add(V p,double h,double k,double rate,double l,String name,double r) {
        if(l<1e-8)return;require(l<=4000&&length+l<=4000.000001,"单次定线水平长度须为 4～4000 米");
        marks.add(new Mark(length,name,r));pieces.add(new Piece(p,h,k,rate,l,length));length+=l;
    }
    private List<Piece> turn(V p,double h,double delta,double r,double ls) {
        require(ls<=r*Math.abs(delta)+1e-8,"缓和曲线过长：当前半径和转角没有足够圆曲线空间");
        double sign=Math.signum(delta),k=sign/r,arc=r*Math.abs(delta)-ls;
        var result=new ArrayList<Piece>();
        if(ls>1e-8){var a=new Piece(p,h,0,k/ls,ls,0);result.add(a);p=a.at(ls);h=a.heading(ls);}
        if(arc>1e-8){var a=new Piece(p,h,k,0,arc,0);result.add(a);p=a.at(arc);h=a.heading(arc);}
        if(ls>1e-8)result.add(new Piece(p,h,k,-k/ls,ls,0));
        return result;
    }
    private void appendTurn(V p,double h,double delta,double r,double ls) {
        for(var a:turn(p,h,delta,r,ls))add(a.start,a.heading,a.k,a.rate,a.length,a.rate==0?"圆曲线":"缓和曲线",r);
    }
    private void intersections(List<V> input) {
        var c=new ArrayList<V>();c.add(new V(input.getFirst().x(),0,input.getFirst().z()));
        for(int i=1;i<input.size();i++) {
            V d=input.get(i).sub(input.get(i-1));require(d.horizontal()>=1,"切线交点距离不足 1 米");
            double h=bearing(d);if(spec.quantize())h=snapped(h);
            c.add(c.getLast().add(direction(h).mul(d.horizontal())));
        }
        double[] trim=new double[c.size()],delta=new double[c.size()];
        for(int i=1;i<c.size()-1;i++) {
            double h=bearing(c.get(i).sub(c.get(i-1)));
            delta[i]=wrap(bearing(c.get(i+1).sub(c.get(i)))-h);
            require(Math.abs(delta[i])<Math.toRadians(170),"切线交点回折过大（须小于 170°）");
            if(Math.abs(delta[i])<1e-7)continue;
            double r=i-1<spec.radii().size()?spec.radii().get(i-1):spec.radius();
            var curve=turn(new V(0,0,0),0,delta[i],r,spec.transition());var end=curve.getLast().at(curve.getLast().length);
            trim[i]=end.z()/(1+Math.cos(delta[i]));
        }
        V p=c.getFirst();
        for(int i=0;i<c.size()-1;i++) {
            double segment=c.get(i+1).distance(c.get(i)),free=segment-trim[i]-trim[i+1];
            require(free>=-1e-6,String.format(Locale.ROOT,"交点 %d～%d 切线不足，还需 %.2f 米；请移开交点或调整半径／缓和长度",i+1,i+2,-free));
            double h=bearing(c.get(i+1).sub(c.get(i)));add(p,h,0,0,Math.max(0,free),"直线",0);p=p.add(direction(h).mul(Math.max(0,free)));
            if(i+1<c.size()-1&&Math.abs(delta[i+1])>=1e-7) {
                double r=i<spec.radii().size()?spec.radii().get(i):spec.radius();
                appendTurn(p,h,delta[i+1],r,spec.transition());p=pieces.getLast().at(pieces.getLast().length);
            }
        }
        require(p.distance(c.getLast())<.00001,"定线接头计算不连续");
    }
    private void extend(V origin,Double initialHeading) {
        require(!spec.legs().isEmpty(),"请添加直线或圆弧段");
        V p=new V(origin.x(),0,origin.z());double h=initialHeading==null?spec.headingStep()*Math.PI/128:initialHeading;
        for(var leg:spec.legs()) {
            if(leg.arc()) {
                double delta=Math.toRadians(leg.angle());
                if(spec.quantize())delta=wrap(snapped(h+delta)-h);
                require(Math.abs(delta)>=1e-7,"转角对齐 RailX 档位后为零，请增加转角或关闭终向对齐");
                appendTurn(p,h,delta,leg.radius(),leg.transition());
            }
            else add(p,h,0,0,leg.length(),"直线",0);
            var last=pieces.getLast();p=last.at(last.length);h=last.heading(last.length);
        }
    }
    private Piece piece(double s){s=Math.clamp(s,0,length);int lo=0,hi=pieces.size()-1;while(lo<hi){int m=(lo+hi+1)/2;if(pieces.get(m).station<=s)lo=m;else hi=m-1;}return pieces.get(lo);}
    public double length(){return length;}
    public List<Mark> marks(){return List.copyOf(marks);}
    public double heading(double s){var p=piece(s);return p.heading(Math.clamp(s-p.station,0,p.length));}
    public double curvature(double s){var p=piece(s);return p.k+p.rate*Math.clamp(s-p.station,0,p.length);}
    public V at(double s){s=Math.clamp(s,0,length);var p=piece(s);var xy=p.at(s-p.station);return new V(xy.x(),height(s),xy.z());}
    public double height(double s) {
        double y=initialY,last=0,g=grades.getFirst().perMille();
        for(int i=1;i<grades.size();i++) {
            var next=grades.get(i);double a=next.station()-next.verticalLength()/2,b=next.station()+next.verticalLength()/2;
            if(s<=a)return y+(s-last)*g/1000;
            y+=(a-last)*g/1000;double x=Math.min(s,b)-a;
            y+=(g*x+(next.perMille()-g)*x*x/(2*next.verticalLength()))/1000;
            if(s<=b)return y;last=b;g=next.perMille();
        }
        return y+(s-last)*g/1000;
    }
    public double grade(double s) {
        double g=grades.getFirst().perMille();
        for(int i=1;i<grades.size();i++){var n=grades.get(i);double a=n.station()-n.verticalLength()/2,b=n.station()+n.verticalLength()/2;if(s<=a)return g;if(s<b)return g+(n.perMille()-g)*(s-a)/n.verticalLength();g=n.perMille();}return g;
    }
    /** Positive local cant raises +lateral; a positive turn bends toward +lateral. */
    public double cant(double s,double magnitude) {
        if(!spec.autoCant())return magnitude;
        var p=piece(s);double k=curvature(s);if(Math.abs(k)<1e-12)return 0;
        double r=1/Math.max(Math.abs(p.k),Math.abs(p.k+p.rate*p.length));
        double scale=Math.min(1,Math.abs(k)*r);
        if(p.rate==0){
            int i=pieces.indexOf(p);double u=s-p.station;
            boolean before=i>0&&pieces.get(i-1).rate!=0,after=i+1<pieces.size()&&pieces.get(i+1).rate!=0;
            if(!before)scale*=smooth(Math.min(1,u/spec.cantRamp()));
            if(!after)scale*=smooth(Math.min(1,(p.length-u)/spec.cantRamp()));
        }
        return -Math.signum(k)*Math.abs(magnitude)*scale;
    }
    private static double smooth(double t){return t*t*(3-2*t);}
    public double offsetLength(double lateral){double value=0;for(var p:pieces){double min=Math.min(1-lateral*p.k,1-lateral*(p.k+p.rate*p.length));require(min>0,"偏置轨道越过曲线圆心");value+=p.length*(1-lateral*(p.k+p.rate*p.length/2));}return value;}
}
