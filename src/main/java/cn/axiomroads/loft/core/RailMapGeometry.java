package cn.axiomroads.loft.core;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;

/** Game-independent map coordinates and shared-edge marching squares. North is -Z. */
public final class RailMapGeometry {
    private RailMapGeometry() {}
    public static final int CELLS=32, SIDE=33, SAMPLES=SIDE*SIDE, WORLD_LIMIT=30_000_000;
    public static final short UNKNOWN=Short.MIN_VALUE;
    public record Key(int x,int z,int step) {
        public Key {if(step!=1&&step!=4&&step!=16&&step!=64&&step!=256)throw new IllegalArgumentException("地图精度无效");
            int span=CELLS*step;
            if(x<Math.floorDiv(-WORLD_LIMIT,span)||x>WORLD_LIMIT/span||z<Math.floorDiv(-WORLD_LIMIT,span)||z>WORLD_LIMIT/span)throw new IllegalArgumentException("地图坐标越界");}
        public int span(){return CELLS*step;}
        public int originX(){return x*span();} public int originZ(){return z*span();}
    }
    public record Point(double x,double z) {}
    public record Line(double x1,double z1,double x2,double z2,int height) {}

    /** A straight run bends only where a transverse drag separates a moved and a fixed point. */
    public static int dragStraightMask(List<V> controls,int mask,Set<Integer> moved,V delta){
        for(int start=0;start+2<controls.size();start++){
            if((mask>>start & 3)!=3)continue;
            int end=start+2;
            while(end+1<controls.size()&&(mask & (1<<end))!=0)end++;
            // Rounded interior controls may be off the axis. Use the same ends as RailPath.
            var axis=controls.get(end).sub(controls.get(start));
            double cross=axis.x()*delta.z()-axis.z()*delta.x();
            if(Math.abs(cross)>1e-7*axis.horizontal()){
                for(int i=start;i<end;i++){
                    if(moved.contains(i)!=moved.contains(i+1))mask&=~(1<<i);
                }
            }
            start=end-1;
        }
        return mask;
    }

    public record View(double x,double z,double scale) {
        public View {if(!Double.isFinite(x)||!Double.isFinite(z)||!Double.isFinite(scale)||scale<.02||scale>16)throw new IllegalArgumentException("地图视图参数无效");x=Math.clamp(x,-WORLD_LIMIT,WORLD_LIMIT);z=Math.clamp(z,-WORLD_LIMIT,WORLD_LIMIT);}
        public Point world(double px,double py,double width,double height){return new Point(x+(px-width/2)/scale,z+(py-height/2)/scale);}
        public Point screen(double wx,double wz,double width,double height){return new Point(width/2+(wx-x)*scale,height/2+(wz-z)*scale);}
        public View pan(double dx,double dy){return new View(x-dx/scale,z-dy/scale,scale);}
        public View zoom(double wheel,double px,double py,double width,double height) {
            var at=world(px,py,width,height);double next=Math.clamp(scale*Math.pow(1.25,wheel),.02,16);
            return new View(at.x-(px-width/2)/next,at.z-(py-height/2)/next,next);
        }
        public int step(){for(int s:new int[]{1,4,16,64})if(s*scale>=4)return s;return 256;}
        public List<Key> visible(double width,double height) {
            int step=step();while(step<256&&(Math.ceil(width/(step*CELLS*scale))+2)*(Math.ceil(height/(step*CELLS*scale))+2)>64)step*=4;return tiles(width,height,step,64);
        }
        public List<Key> colors(double width,double height,double pixelsPerUnit){
            int step=4; // 128 colour samples per tile, starting at one block per sample.
            while(step<256&&(step*scale*pixelsPerUnit<=1||(Math.ceil(width/(step*CELLS*scale))+2)*(Math.ceil(height/(step*CELLS*scale))+2)>192))step*=4;
            return tiles(width,height,step,192);
        }
        private List<Key> tiles(double width,double height,int step,int limit){
            int span=step*CELLS;var a=world(0,0,width,height);var b=world(width,height,width,height);
            int x1=(int)Math.floor(a.x/span),x2=(int)Math.floor(b.x/span),z1=(int)Math.floor(a.z/span),z2=(int)Math.floor(b.z/span);
            int low=Math.floorDiv(-WORLD_LIMIT,span),high=WORLD_LIMIT/span;
            x1=Math.max(low,x1);x2=Math.min(high,x2);z1=Math.max(low,z1);z2=Math.min(high,z2);
            var result=new ArrayList<Key>();
            for(int tz=z1;tz<=z2;tz++)for(int tx=x1;tx<=x2;tx++)result.add(new Key(tx,tz,step));
            result.sort(Comparator.comparingDouble(k->Math.hypot(k.originX()+span/2.0-x,k.originZ()+span/2.0-z)));
            return List.copyOf(result.subList(0,Math.min(limit,result.size())));
        }
    }
    /** Coordinates are relative to the tile. Equality at the lower end is excluded. */
    public static List<Line> contours(short[] height,int step,int interval) {
        if(height.length!=SAMPLES||interval<1)throw new IllegalArgumentException("等高线数据无效");
        var result=new ArrayList<Line>();
        for(int z=0;z<CELLS;z++)for(int x=0;x<CELLS;x++) {
            double[] h={height[z*SIDE+x],height[z*SIDE+x+1],height[(z+1)*SIDE+x+1],height[(z+1)*SIDE+x]};
            if(Arrays.stream(h).anyMatch(v->v==UNKNOWN))continue;
            int min=(int)Arrays.stream(h).min().orElseThrow(),max=(int)Arrays.stream(h).max().orElseThrow();
            for(int level=(Math.floorDiv(min,interval)+1)*interval;level<=max;level+=interval) {
                Point[] p=new Point[4];int n=0;
                double[] xs={x,x+1,x+1,x},zs={z,z,z+1,z+1};
                for(int e=0;e<4;e++){int j=(e+1)%4;if((h[e]<level)!=(h[j]<level)){double t=(level-h[e])/(h[j]-h[e]);p[e]=new Point((xs[e]+t*(xs[j]-xs[e]))*step,(zs[e]+t*(zs[j]-zs[e]))*step);n++;}}
                if(n==2){Point a=null;for(Point b:p)if(b!=null){if(a==null)a=b;else result.add(new Line(a.x,a.z,b.x,b.z,level));}}
                else if(n==4) {
                    // Resolve a saddle consistently from its centre; both possible pairings are local.
                    boolean pair01=((h[0]+h[1]+h[2]+h[3])/4>=level)==(h[0]>=level);
                    int[] pairs=pair01?new int[]{0,1,2,3}:new int[]{0,3,1,2};
                    for(int i=0;i<4;i+=2){var a=p[pairs[i]];var b=p[pairs[i+1]];result.add(new Line(a.x,a.z,b.x,b.z,level));}
                }
                if(result.size()>=32768)return List.copyOf(result);
            }
        }
        return List.copyOf(result);
    }
}
