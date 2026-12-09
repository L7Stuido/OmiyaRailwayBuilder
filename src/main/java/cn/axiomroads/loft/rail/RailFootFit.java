package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Search one horizontal translation shared by every foot of a rigid frame. */
final class RailFootFit {
    record Shift(double x,double z,boolean supported,boolean setback,boolean withinLimits) {}
    private record Step(int lateral,int along) {}
    private static final List<Step> STEPS;
    static {
        // A requested position may start at either end of its allowed interval.
        var steps=new ArrayList<Step>();
        for(int i=-32;i<=32;i++)for(int j=-128;j<=128;j++)steps.add(new Step(i,j));
        steps.sort(Comparator.comparingInt(p->p.lateral*p.lateral+p.along*p.along));
        STEPS=List.copyOf(steps);
    }
    private record Rect(double x,double z,double rx,double rz,double c,double s,int y) {
        // Separating axes of the foot and the deck cell. Mere edge contact needs no support.
        boolean overlaps(double dx,double dz,double margin){
            double a=Math.abs(c),b=Math.abs(s);
            return Math.abs(dx)<a*rx+b*rz+.5+margin-1e-8
                && Math.abs(dz)<b*rx+a*rz+.5+margin-1e-8
                && Math.abs(c*dx-s*dz)<rx+(.5+margin)*(a+b)-1e-8
                && Math.abs(s*dx+c*dz)<rz+(.5+margin)*(a+b)-1e-8;
        }
        double gaps(RailFootFit fit,double tx,double tz,double margin,boolean measure){
            double cx=x+tx,cz=z+tz;
            double ex=Math.abs(c)*rx+Math.abs(s)*rz+margin,ez=Math.abs(s)*rx+Math.abs(c)*rz+margin;
            double missing=0;
            for(int i=(int)Math.floor(cx-ex+1e-8);i<Math.ceil(cx+ex-1e-8);i++)
                for(int j=(int)Math.floor(cz-ez+1e-8);j<Math.ceil(cz+ez-1e-8);j++)
                    if(overlaps(i+.5-cx,j+.5-cz,margin)&&!fit.sturdy(i,y,j)){
                        if(!measure)return 1;
                        missing+=margin==0?fit.area(this,i-cx,j-cz):1;
                    }
            return missing;
        }
    }
    private final RailPlan plan;
    private final List<List<Rect>> pads=new ArrayList<>();
    private final Map<BlockPos,Boolean> surface=new HashMap<>();
    private final BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos();
    private final double[] polygon=new double[20],clipped=new double[20];
    private final double c,s,margin;
    private double minLat=-Double.MAX_VALUE,maxLat=Double.MAX_VALUE,minAlong=-Double.MAX_VALUE,maxAlong=Double.MAX_VALUE;
    RailFootFit(RailPlan plan,double c,double s,double margin){this.plan=plan;this.c=c;this.s=s;this.margin=margin;}
    // Clip in coordinates relative to the pad centre so the score keeps its precision far from spawn.
    private double area(Rect r,double x,double z){
        double ux=r.rx*r.c,uz=-r.rx*r.s,vx=r.rz*r.s,vz=r.rz*r.c;
        polygon[0]=-ux-vx;polygon[1]=-uz-vz;polygon[2]=ux-vx;polygon[3]=uz-vz;
        polygon[4]=ux+vx;polygon[5]=uz+vz;polygon[6]=-ux+vx;polygon[7]=-uz+vz;
        int n=4;
        for(int edge=0;edge<4&&n>0;edge++){
            int axis=edge/2,sign=edge%2==0?1:-1;
            double bound=(axis==0?x:z)+(sign<0?1:0);
            int out=0;
            for(int i=0,j=(n-1)*2;i<n*2;j=i,i+=2){
                double a=sign*(polygon[j+axis]-bound),b=sign*(polygon[i+axis]-bound);
                if((a<0)!=(b<0)){
                    double f=a/(a-b);
                    clipped[out++]=polygon[j]+f*(polygon[i]-polygon[j]);
                    clipped[out++]=polygon[j+1]+f*(polygon[i+1]-polygon[j+1]);
                }
                if(b>=0){clipped[out++]=polygon[i];clipped[out++]=polygon[i+1];}
            }
            System.arraycopy(clipped,0,polygon,0,out);n=out/2;
        }
        double twice=0;
        for(int i=0,j=(n-1)*2;i<n*2;j=i,i+=2)twice+=polygon[j]*polygon[i+1]-polygon[i]*polygon[j+1];
        return Math.abs(twice)*.5;
    }
    private boolean sturdy(int x,int y,int z){
        cursor.set(x,y,z);var known=surface.get(cursor);if(known!=null)return known;
        boolean supported=plan.sturdyDeck(cursor);surface.put(cursor.immutable(),supported);return supported;
    }
    void add(RailPWFrame.Part part,V reference,boolean templateDeck){
        var host=part.host();var pose=part.pose();
        double dx=host.getX()+.5+pose.dx()-reference.x(),dz=host.getZ()+.5+pose.dz()-reference.z();
        double lat=dx*c-dz*s,along=dx*s+dz*c;
        minLat=Math.max(minLat,-1-lat);maxLat=Math.min(maxLat,1-lat);
        minAlong=Math.max(minAlong,-4-along);maxAlong=Math.min(maxAlong,4-along);
        var below=BlockPos.containing(reference.x(),reference.y(),reference.z()).below();
        if(!templateDeck&&margin==0&&!plan.sturdyDeck(below)&&!plan.surveyDeck())return;
        var rects=new ArrayList<Rect>();
        var boxes=part.state().getShape(EmptyBlockGetter.INSTANCE,host).toAabbs();
        double bottom=boxes.stream().mapToDouble(b->b.minY).min().orElse(0);
        for(AABB box:boxes){
            if(box.minY>bottom+1e-5)continue;
            var mid=pose.point(box.getCenter());
            rects.add(new Rect(host.getX()+mid.x,host.getZ()+mid.z,box.getXsize()/2,box.getZsize()/2,
                Math.cos(pose.radians()),Math.sin(pose.radians()),host.getY()-1));
        }
        if(!rects.isEmpty())pads.add(rects);
    }
    /** Largest supported edge clearance, measured in sixteenths up to four blocks. */
    double clearance(){
        if(pads.isEmpty())return Double.NaN;
        int low=-1,high=65;
        while(high-low>1){
            int mid=(high+low)/2;
            boolean fits=true;
            for(var pad:pads)for(var rect:pad)if(rect.gaps(this,0,0,mid/16.0,false)>0)fits=false;
            if(fits)low=mid;else high=mid;
        }
        return low/16.0;
    }
    Shift choose(boolean fullSupportOnly){
        Shift best=new Shift(0,0,false,false,false);
        double bestWorst=Double.POSITIVE_INFINITY,bestGaps=Double.POSITIVE_INFINITY,bestMargin=Double.POSITIVE_INFINITY;
        final double epsilon=1e-8;
        for(var step:STEPS){
            double lateral=step.lateral/16.,along=step.along/16.;
            if(lateral<minLat-1e-7||lateral>maxLat+1e-7||along<minAlong-1e-7||along>maxAlong+1e-7)continue;
            double x=lateral*c+along*s,z=along*c-lateral*s;
            double worst=0,gaps=0,edges=0;
            for(var pad:pads){
                double missing=0,area=0;
                for(var rect:pad){missing+=rect.gaps(this,x,z,0,!fullSupportOnly);area+=4*rect.rx*rect.rz;}
                double fraction=missing/area;worst=Math.max(worst,fraction);gaps+=fraction;
                if(fullSupportOnly&&missing>0)break;
            }
            if(fullSupportOnly&&worst>0)continue;
            if(worst>bestWorst+epsilon||worst>=bestWorst-epsilon&&gaps>bestGaps+epsilon)continue;
            if(margin!=0)for(var pad:pads)for(var rect:pad)edges+=rect.gaps(this,x,z,margin,true);
            if(worst<=epsilon&&edges==0)return new Shift(x,z,true,true,true);
            if(worst<bestWorst-epsilon||gaps<bestGaps-epsilon||edges<bestMargin){
                best=new Shift(x,z,worst<=epsilon,edges==0,true);
                bestWorst=worst;bestGaps=gaps;bestMargin=edges;
            }
        }
        return best;
    }
}
