package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;

/** Orbit around the actual contact-wire endpoints, including their signed offsets and elevation. */
public record RailSpanCamera(V target,double radius,float yaw,float pitch) {
    public static RailSpanCamera frame(V from,V to,float previousYaw){
        var span=to.sub(from);
        // Pick the nearer broadside so reversing a track does not flip the inspection view.
        double broadside=Math.toDegrees(Math.atan2(-span.x(),span.z()))+90;
        double delta=broadside-previousYaw;
        float yaw=span.horizontal()<1e-6?previousYaw:(float)(broadside-180*Math.floor((delta+90)/180));
        return new RailSpanCamera(from.lerp(to,.5),Math.max(4,span.length()/2+2),yaw,32);
    }
    public RailSpanCamera orbit(double dx,double dy){
        return new RailSpanCamera(target,radius,(float)(yaw+dx*.3),(float)Math.clamp(pitch+dy*.3,-85,85));
    }
    public V eye(double verticalFov,double aspect){
        double halfHeight=Math.tan(Math.toRadians(verticalFov)/2);
        double halfAngle=Math.atan(.78*halfHeight*Math.min(1,aspect));
        double distance=radius/Math.sin(halfAngle);
        double y=Math.toRadians(yaw),p=Math.toRadians(pitch);
        var look=new V(-Math.sin(y)*Math.cos(p),-Math.sin(p),Math.cos(y)*Math.cos(p));
        return target.sub(look.mul(distance));
    }
}
