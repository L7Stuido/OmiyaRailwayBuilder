package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;

/** Two tangent circular arcs between prescribed track headings. All fitting is local in XZ. */
record RailBiarc(V start,V end,V entry,V exit,Arc first,Arc reverse) {
    record Arc(V forward,V side,double curvature,double length) {
        static Arc to(V tangent,V chord){
            V side=new V(tangent.z(),0,-tangent.x());
            double x=chord.dot(tangent),y=chord.dot(side);
            if(x<=0)return null;
            double k=2*y/(x*x+y*y);
            return new Arc(tangent,side,k,Math.abs(k)<1e-12?x:2*Math.atan2(y,x)/k);
        }
        V at(double distance){
            if(Math.abs(curvature)<1e-12)return forward.mul(distance);
            double angle=distance*curvature;
            return forward.mul(Math.sin(angle)/curvature).add(side.mul(2*Math.pow(Math.sin(angle/2),2)/curvature));
        }
    }
    static RailBiarc fit(V start,V end,V entry,V exit){
        V a=new V(entry.x(),0,entry.z()).unit(),b=new V(exit.x(),0,exit.z()).unit();
        V v=new V(end.x()-start.x(),0,end.z()-start.z());
        double q=v.dot(a.add(b)),square=v.dot(v);
        if(q<=0)return null;
        double d=square/(q+Math.sqrt(q*q+2*Math.max(0,1-a.dot(b))*square));
        V joint=v.add(a.sub(b).mul(d)).mul(.5);
        Arc first=Arc.to(a,joint),reverse=Arc.to(b.mul(-1),joint.sub(v));
        if(first==null||reverse==null||Math.max(Math.abs(first.curvature),Math.abs(reverse.curvature))>1.0/32)return null;
        return new RailBiarc(start,end,entry,exit,first,reverse);
    }
    V at(double u){
        double length=first.length+reverse.length,s=u*length;
        V p=s<=first.length?start.add(first.at(s)):end.add(reverse.at(length-s));
        double h=u*u*(3-2*u);
        double y=start.y()+(end.y()-start.y())*h+length*(entry.y()/entry.horizontal()*u*(1-u)*(1-u)-exit.y()/exit.horizontal()*u*u*(1-u));
        return new V(p.x(),y,p.z());
    }
}
