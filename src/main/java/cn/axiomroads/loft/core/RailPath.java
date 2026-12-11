package cn.axiomroads.loft.core;

import java.util.*;

/** Bounded, arc-length sampled Axiom Bernstein path. No game classes: shared by preview and server. */
public final class RailPath {
    public record V(double x, double y, double z) {
        public V add(V b) { return new V(x+b.x,y+b.y,z+b.z); }
        public V sub(V b) { return new V(x-b.x,y-b.y,z-b.z); }
        public V mul(double a) { return new V(x*a,y*a,z*a); }
        public double dot(V b) { return x*b.x+y*b.y+z*b.z; }
        public V cross(V b) { return new V(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x); }
        public double length() { return Math.sqrt(dot(this)); }
        public double horizontal() { return Math.hypot(x,z); }
        public V unit() { double l=length(); require(l>1e-8,"路径包含重合点或回折尖点"); return mul(1/l); }
        public double distance(V b) { return sub(b).length(); }
        public V lerp(V b,double t) {
            if(t==1)return b;
            return new V(Math.fma(b.x-x,t,x),Math.fma(b.y-y,t,y),Math.fma(b.z-z,t,z));
        }
        public boolean finite() { return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z); }
    }
    public record Frame(V center,V tangent,V normal) {}
    private final List<V> points;
    private final double[] stations;
    private final List<V> nativeNormals;
    public static RailPath sampled(List<V> points,List<V> normals){return new RailPath(points,normals);}
    private RailPath(List<V> points,List<V> normals){
        require(points.size()>=2&&points.size()==normals.size(),"原生线路样点无效");
        this.points=List.copyOf(points);nativeNormals=List.copyOf(normals);alignment=null;autoCant=false;cantRamp=1;cantBreaks=new double[0];
        stations=new double[points.size()];
        for(int i=1;i<stations.length;i++)stations[i]=stations[i-1]+points.get(i).distance(points.get(i-1));
        require(length()>=4&&length()<=4000.01,"补网区间长度须为 4～4000 米");
    }
    private final List<Double> knotStations=new ArrayList<>();
    private V firstDirection,lastDirection;
    private final RailAlignment alignment;
    private final boolean autoCant;
    private final double cantRamp;
    private final double[] cantBreaks;
    public RailPath(List<V> controls, boolean overrideGrade, double grade) {
        this(controls,overrideGrade,grade,RailAlignment.Spec.LEGACY);
    }
    public RailPath(List<V> controls, boolean overrideGrade, double grade,RailAlignment.Spec spec) {
        this(controls,overrideGrade,grade,spec,null);
    }
    public RailPath(List<V> controls, boolean overrideGrade, double grade,RailAlignment.Spec spec,Double initialHeading) {
        this(controls,overrideGrade,grade,spec,initialHeading,null,null);
    }
    public RailPath(List<V> controls, boolean overrideGrade,double grade,RailAlignment.Spec spec,Double initialHeading,V entry,V exit){
        if(spec.shiftX()!=0||spec.shiftZ()!=0){
            var shifted=new ArrayList<>(controls);
            var translation=new V(spec.shiftX(),0,spec.shiftZ());
            for(int i=entry!=null||initialHeading!=null?1:0;i<controls.size()-(exit==null?0:1);i++)shifted.set(i,controls.get(i).add(translation));
            controls=shifted;
        }
        nativeNormals=null;autoCant=spec.autoCant();cantRamp=spec.cantRamp();
        if(spec.mode()==1||spec.mode()==2) {
            alignment=new RailAlignment(controls,spec,grade,initialHeading);points=null;stations=null;cantBreaks=new double[0];return;
        }
        alignment=null;
        require(controls.size()>=2 && controls.size()<=16,"铁路模式需要 2～16 个控制点");
        require(Double.isFinite(grade)&&Math.abs(grade)<=70,"坡度必须在 ±70‰ 内");
        double polygon=0;
        for(int i=0;i<controls.size();i++) {
            require(controls.get(i).finite(),"控制点不是有效坐标");
            if(i>0) polygon+=controls.get(i).distance(controls.get(i-1));
        }
        require(polygon<=16000,"控制多边形过长，请分段建设");
        int count=Math.max(32,(int)Math.ceil(polygon*8));
        points=new ArrayList<>(count+1);
        double horizontal=0;
        V previous=null;
        var samples=new ArrayList<V>();
        var knots=new ArrayList<Integer>();
        if(spec.mode()==3){
            controls=alignLockedRuns(controls,spec);
            var precise=new ArrayList<>(controls);
            for(int i=0;i+1<controls.size();i++){
                var shape=spec.spans().get(i);
                if(shape==null)continue;
                if(i!=0||entry==null)precise.set(i,controls.get(i).add(shape.startOffset()));
                if(i+2!=controls.size()||exit==null)precise.set(i+1,controls.get(i+1).add(shape.endOffset()));
            }
            controls=precise;
            var dirs=new ArrayList<V>();
            for(int i=0;i<controls.size();i++){
                var a=controls.get(Math.max(0,i-1));var b=controls.get(i);var c=controls.get(Math.min(i+1,controls.size()-1));
                V prev=i>0?b.sub(a).unit():c.sub(b).unit(),next=i+1<controls.size()?c.sub(b).unit():prev;
                boolean before=spec.straight(i-1),after=spec.straight(i);
                require(!before||!after||prev.dot(next)>.999999,"两个锁角直段间需要曲线过渡");
                var dir=before?prev:after?next:prev.add(next).unit();
                if(spec.spans().containsKey(i))dir=spec.spans().get(i).knots().getFirst().tangent();
                else if(spec.spans().containsKey(i-1))dir=spec.spans().get(i-1).knots().getLast().tangent();
                dirs.add(i==0&&entry!=null?entry:i+1==controls.size()&&exit!=null?exit:dir);
            }
            samples.add(controls.getFirst());
            for(int i=1;i<controls.size();i++){
                var a=controls.get(i-1);var b=controls.get(i);double length=a.distance(b);
                require(length>=2,"相邻节点至少相距 2 格");
                var cubic=List.of(a,a.add(dirs.get(i-1).mul(length/3)),b.sub(dirs.get(i).mul(length/3)),b);
                var shape=spec.spans().get(i-1);
                RailBiarc arcs=null;
                if(shape==null&&controls.size()==2&&entry!=null&&exit!=null&&tightCubic(cubic))
                    arcs=RailBiarc.fit(a,b,entry,exit);
                double spanLength=shape!=null?Math.max(length,shape.length()):arcs!=null?arcs.first().length()+arcs.reverse().length():length;
                int steps=Math.max(16,(int)Math.ceil(spanLength*8));
                for(int j=1;j<=steps;j++){
                    double u=(double)j/steps;
                    samples.add(shape!=null?shape.at(a,b,u):arcs!=null?arcs.at(u):bezier(cubic,u));
                }
                if(i+1<controls.size())knots.add(samples.size()-1);
            }
            firstDirection=entry!=null?entry:spec.spans().containsKey(0)?dirs.getFirst():null;
            lastDirection=exit!=null?exit:spec.spans().containsKey(controls.size()-2)?dirs.getLast():null;
        }
        int sampleCount=spec.mode()==3?samples.size():count+1;
        for(int i=0;i<sampleCount;i++) {
            V p=spec.mode()==3?samples.get(i):bezier(controls,(double)i/count);
            if(previous!=null) horizontal+=p.sub(previous).horizontal();
            previous=p;
            if(overrideGrade) p=new V(p.x,controls.getFirst().y+horizontal*grade/1000,p.z);
            if(points.isEmpty()||points.getLast().distance(p)>1e-7) points.add(p);
        }
        require(points.size()>1,"路径长度为零");
        stations=new double[points.size()];
        for(int i=1;i<points.size();i++) {
            V d=points.get(i).sub(points.get(i-1));
            require(d.horizontal()>1e-8 && Math.abs(d.y)/d.horizontal()<=.07001,"线路坡度超过 ±70‰，或存在竖直段");
            stations[i]=stations[i-1]+d.length();
        }
        require(length()>=4 && length()<=4000.000001,"单次线路长度必须在 4～4000 米之间");
        for(int i:knots)knotStations.add(stations[i]);
        // Check geometric curvature before creating any native curves.
        for(double s=.5;s<length()-.5;s+=.5) {
            V a=at(s).sub(at(s-.5)), b=at(s+.5).sub(at(s));
            double angle=Math.acos(Math.clamp((a.x*b.x+a.z*b.z)/(a.horizontal()*b.horizontal()),-1,1));
            if(angle>=.00001){
                double radius=(a.horizontal()+b.horizontal())*.5/angle;
                if(radius<31.9)throw new IllegalArgumentException(String.format(Locale.ROOT,"里程 %.1f m 处曲率半径 %.1f m，小于 32 m",s,radius));
            }
        }
        cantBreaks=autoCant?findCantBreaks():new double[0];
    }
    private static boolean tightCubic(List<V> p){
        V a=p.get(1).sub(p.get(0)),b=p.get(2).sub(p.get(1)),c=p.get(3).sub(p.get(2));
        for(int i=0;i<=32;i++){
            double u=i/32d;
            V first=a.lerp(b,u).lerp(b.lerp(c,u),u).mul(3);
            V second=b.sub(a).lerp(c.sub(b),u).mul(6);
            if(Math.abs(first.x*second.z-first.z*second.x)*32>Math.pow(first.horizontal(),3))return true;
        }
        return false;
    }
    // The Axiom gizmos store voxel centres. Recover a common straight through rounded interior points.
    private static List<V> alignLockedRuns(List<V> controls,RailAlignment.Spec spec){
        var aligned=new ArrayList<>(controls);
        for(int start=0;start+2<controls.size();start++){
            if(!spec.straight(start)||!spec.straight(start+1))continue;
            int end=start+2;
            while(end+1<controls.size()&&spec.straight(end))end++;
            V origin=controls.get(start),axis=controls.get(end).sub(origin).unit();
            for(int i=start+1;i<end;i++){
                V delta=controls.get(i).sub(origin);
                V projected=origin.add(axis.mul(delta.dot(axis)));
                require(projected.distance(controls.get(i))<=1.0,"两个锁角直段间需要曲线过渡");
                aligned.set(i,projected);
            }
            start=end-1;
        }
        return aligned;
    }
    public RailAlignment alignment(){return alignment;}
    /** Stations of interpolation controls, including the two route ends. */
    public List<Double> controlStations(){
        var result=new ArrayList<Double>();
        result.add(0.0);
        result.addAll(knotStations);
        result.add(length());
        return List.copyOf(result);
    }
    public double length() { return alignment!=null?alignment.length():stations[stations.length-1]; }
    public V at(double s) {
        if(alignment!=null)return alignment.at(s);
        s=Math.clamp(s,0,length());
        int i=Arrays.binarySearch(stations,s);
        if(i>=0) return points.get(i);
        i=-i-1;
        return points.get(i-1).lerp(points.get(i),(s-stations[i-1])/(stations[i]-stations[i-1]));
    }
    public V offset(double s,double lateral,double height) {
        V t=tangent(s);
        double h=t.horizontal();
        return at(s).add(new V(t.z/h*lateral,height,-t.x/h*lateral));
    }
    public Frame frame(double s,double lateral,double height,boolean snap,double cantDegrees) {
        s=Math.clamp(s,0,length());
        V t;
        if(alignment!=null) {
            double factor=1-lateral*alignment.curvature(s);require(factor>0,"偏置轨道越过曲线圆心");
            var d=RailAlignment.direction(alignment.heading(s));t=new V(d.x()*factor,alignment.grade(s)/1000,d.z()*factor).unit();
        } else t=offset(Math.min(length(),s+.2),lateral,height).sub(offset(Math.max(0,s-.2),lateral,height)).unit();
        require(t.horizontal()>1e-8&&(nativeNormals!=null||Math.abs(t.y)/t.horizontal()<=.0701),"偏置轨道的坡度超过 ±70‰");
        if(s==0&&firstDirection!=null)t=firstDirection;
        if(s==length()&&lastDirection!=null)t=lastDirection;
        if(snap&&alignment==null) {
            double a=Math.rint(Math.atan2(-t.z,t.x)/(Math.PI/128))*(Math.PI/128);
            t=new V(Math.cos(a)*t.horizontal(),t.y,-Math.sin(a)*t.horizontal());
        }
        V n=new V(0,1,0).sub(t.mul(t.y)).unit();
        if(nativeNormals!=null){
            int i=Arrays.binarySearch(stations,Math.clamp(s,0,length()));
            if(i>=0)n=nativeNormals.get(i);
            else {int j=-i-1;n=nativeNormals.get(j-1).lerp(nativeNormals.get(j),(s-stations[j-1])/(stations[j]-stations[j-1]));}
            return new Frame(offset(s,lateral,height),t,n.sub(t.mul(t.dot(n))).unit());
        }
        double c=Math.toRadians(cant(s,cantDegrees));
        n=n.mul(Math.cos(c)).add(t.cross(n).mul(Math.sin(c))).unit();
        return new Frame(offset(s,lateral,height),t,n);
    }
    private V tangent(double s) {
        s=Math.clamp(s,0,length());
        if(s==0&&firstDirection!=null)return firstDirection;
        if(s==length()&&lastDirection!=null)return lastDirection;
        if(alignment!=null){var d=RailAlignment.direction(alignment.heading(s));return new V(d.x(),alignment.grade(s)/1000,d.z()).unit();}
        return at(Math.min(length(),s+.15)).sub(at(Math.max(0,s-.15))).unit();
    }
    public double cant(double s,double degrees) {
        if(alignment!=null)return alignment.cant(s,degrees);
        if(!autoCant)return degrees;
        s=Math.clamp(s,0,length());
        int sign=cantSign(s);if(sign==0)return 0;
        // The control specifies degrees, not a radius-dependent speed/cant formula.
        // Only approaching a straight or reverse curve reduces the requested angle.
        double distance=Double.POSITIVE_INFINITY;
        int i=Arrays.binarySearch(cantBreaks,s);
        if(i>=0)return 0;
        i=-i-1;
        if(i<cantBreaks.length)distance=cantBreaks[i]-s;
        if(i>0)distance=Math.min(distance,s-cantBreaks[i-1]);
        double u=Math.min(1,distance/cantRamp);
        return -sign*Math.abs(degrees)*u*u*(3-2*u);
    }
    private double curvature(double s) {
        double a=Math.max(0,s-1),b=Math.min(length(),s+1);
        return RailAlignment.wrap(RailAlignment.bearing(tangent(b))-RailAlignment.bearing(tangent(a)))/(b-a);
    }
    private int cantSign(double s){double k=curvature(s);return Math.abs(k)<1e-6?0:k>0?1:-1;}
    private double[] findCantBreaks() {
        var breaks=new ArrayList<Double>();int count=(int)Math.ceil(length()/.5),previous=cantSign(0);
        for(int i=1;i<=count;i++) {
            double end=length()*i/count;int next=cantSign(end);
            if(next!=previous) {
                double a=length()*(i-1)/count,b=end;
                // Resolve sign changes once per path; per-frame reads remain O(log n).
                for(int j=0;j<18;j++){double mid=(a+b)/2;boolean same=previous!=0&&next!=0?curvature(mid)*previous>0:cantSign(mid)==previous;if(same)a=mid;else b=mid;}
                breaks.add((a+b)/2);
            }
            previous=next;
        }
        return breaks.stream().mapToDouble(Double::doubleValue).toArray();
    }
    public List<Double> trackStations() {
        var forced=new TreeSet<Double>();forced.add(0.0);forced.add(length());
        forced.addAll(knotStations);
        if(alignment!=null)for(var m:alignment.marks())forced.add(m.station());
        var result=new ArrayList<Double>();result.add(0.0);double last=0;
        for(double end:forced) {
            if(end<=last+1e-7)continue;
            require(end-last>=2,"定线关键点间距不足 2 米，请调整段长、半径或过渡长度");
            int count=(int)Math.ceil((end-last)/32);
            for(int i=1;i<=count;i++)result.add(last+(end-last)*i/count);last=end;
        }
        return result;
    }
    public static V bezier(List<V> controls,double t) {
        V[] p=controls.toArray(V[]::new);
        for(int n=p.length-1;n>0;n--) for(int i=0;i<n;i++) p[i]=p[i].lerp(p[i+1],t);
        return p[0];
    }
    public static double distanceToSegment(V p,V a,V b) {
        V d=b.sub(a); double l=d.dot(d);
        return p.distance(a.lerp(b,l<1e-12?0:Math.clamp(p.sub(a).dot(d)/l,0,1)));
    }
    public static void require(boolean value,String message) { if(!value) throw new IllegalArgumentException(message); }
}
