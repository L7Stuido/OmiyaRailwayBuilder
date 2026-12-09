package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;

/** Horizontal contact-wire deviation, allowing native mounts to shift along the track. */
public final class RailWireGeometry {
    private RailWireGeometry() {}
    public record Error(double distance,V wirePoint){}

    public static double deviation(RailPath path,double lateral,double start,double end,V from,V to) {
        return measure(path,lateral,start,end,from,to).distance();
    }
    public static Error measure(RailPath path,double lateral,double start,double end,V from,V to) {
        double a=station(path,lateral,from,start),b=station(path,lateral,to,end);
        if(b<=a+1e-6)return new Error(Double.POSITIVE_INFINITY,to);
        double worst=0;V location=from;
        for(int i=0;i<=16;i++) {
            double t=i/16.0;var wire=from.lerp(to,t);
            double s=station(path,lateral,wire,a+(b-a)*t);
            double d=wire.sub(point(path,lateral,s)).horizontal();
            if(d>worst){worst=d;location=wire;}
        }
        return new Error(worst,location);
    }

    public static double lateralOffset(RailPath path,double lateral,V mount,double hint){
        double s=station(path,lateral,mount,hint);
        var delta=mount.sub(point(path,lateral,s));
        var tangent=path.frame(Math.clamp(s,0,path.length()),lateral,0,false,0).tangent();
        return (delta.x()*tangent.z()-delta.z()*tangent.x())/tangent.horizontal();
    }

    private static double station(RailPath path,double lateral,V point,double hint) {
        double s=hint;
        for(int i=0;i<6;i++) {
            var p=point(path,lateral,s);var d=point(path,lateral,s+.05).sub(point(path,lateral,s-.05)).mul(10);
            double norm=d.x()*d.x()+d.z()*d.z();
            if(norm<1e-12)break;
            var delta=point.sub(p);double step=Math.clamp((delta.x()*d.x()+delta.z()*d.z())/norm,-16,16);
            s+=step;if(Math.abs(step)<1e-5)break;
        }
        return s;
    }

    private static V point(RailPath path,double lateral,double s) {
        // End mounts may lie just past the design endpoints. Compare to the end
        // tangent there instead of misclassifying longitudinal rounding as drift.
        double at=Math.clamp(s,0,path.length());var p=path.offset(at,lateral,0);
        if(s==at)return p;
        double a=Math.max(0,at-.05),b=Math.min(path.length(),at+.05);
        return p.add(path.offset(b,lateral,0).sub(path.offset(a,lateral,0)).mul((s-at)/(b-a)));
    }
}
