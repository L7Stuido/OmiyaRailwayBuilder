package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import java.util.*;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import static cn.axiomroads.loft.road.RoadProject.*;

/** Measure across a user-picked corridor. A wide crossing is skipped during axis fitting. */
public final class RoadSurvey {
    record Sample(V point,int code,boolean concrete){}
    record Row(V center,int width,List<Sample> cells){}
    static Sample read(Function<BlockPos,BlockState> world,V p,int radius){
        BlockPos base=BlockPos.containing(p.x(),p.y()-.5,p.z());
        for(int i=0;i<=2*radius;i++){
            int dy=i%2==0?-i/2:(i+1)/2;
            BlockPos pos=base.above(dy);
            BlockState state=world.apply(pos);
            int code=RoadTemplate.code(state,false);
            if(code<0)continue;
            String id=RoadTemplate.id(state);
            return new Sample(atY(p,pos.getY()+(id.charAt(9)=='h'?.5:1)),code,id.charAt(8)=='c');
        }
        return null;
    }
    static Row row(Function<BlockPos,BlockState> world,V p,V normal){
        Sample mid=read(world,p,2);
        if(mid==null)return null;
        List<Sample> samples=new ArrayList<>();
        samples.add(mid);
        for(int sign:new int[]{-1,1}){
            for(int n=1;n<=64;n++){
                Sample s=read(world,mid.point.add(normal.mul(n*sign)),1);
                if(s==null||Math.abs(s.point.y()-mid.point.y())>.5)break;
                if(sign<0)samples.addFirst(s);else samples.add(s);
            }
        }
        return new Row(samples.getFirst().point.lerp(samples.getLast().point,.5),samples.size(),samples);
    }
    public static Route scan(Level world,Route route){
        if(route.points().size()<2)throw new IllegalArgumentException("先沿已有路点选区间两端");
        var axis=new RoadAxis(route);
        Function<BlockPos,BlockState> loaded=pos->{
            if(world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null)
                throw new IllegalStateException("既有路区块尚未加载 "+pos.toShortString());
            return world.getBlockState(pos);
        };
        List<Row> rows=new ArrayList<>();
        int count=Math.max(2,(int)Math.ceil(axis.length/4));
        V previous=null;
        for(int i=0;i<=count;i++){
            double s=axis.length*i/count;
            V p=axis.at(s);
            Row row=row(loaded,previous==null?p:atY(p,previous.y()),side(axis.dir(s)));
            if(row==null)throw new IllegalArgumentException("选点附近缺少 KRoads 路面，请沿路面加点或调整 Y");
            rows.add(row);
            previous=row.center;
        }
        var ordered=rows.stream().sorted(Comparator.comparingInt(Row::width)).toList();
        Row typical=ordered.get(rows.size()/2);
        int width=typical.width;
        if(width<2||width>=128)throw new IllegalArgumentException("未识别道路两侧边缘，请检查道路方向");
        var points=new ArrayList<V>();
        for(Row row:rows){
            if(Math.abs(row.width-width)>2)continue;
            if(points.isEmpty()||row.center.sub(points.getLast()).horizontal()>.5)points.add(row.center);
        }
        if(points.size()<2)throw new IllegalArgumentException("可辨认的既有道路过短");
        var profile=profile(rows,width,0,0);
        return new Route(route.id(),points,profile,route.flow(),false,route.highway(),true,0);
    }
    static Profile profile(List<Row> rows,int width,int left,int right){
        var samples=rows.stream().filter(r->r.width==width).toList();
        List<Stripe> stripes=new ArrayList<>();
        for(int i=0;i<width;i++){
            var counts=new TreeMap<Integer,Integer>();
            for(var row:samples){
                int code=RoadTemplate.stripeCode(row.cells.get(i).code);
                if(code!=0)counts.merge(code,1,Integer::sum);
            }
            var most=counts.entrySet().stream().max(Map.Entry.comparingByValue());
            if(most.isPresent()&&most.get().getValue()*5>=samples.size())
                stripes.add(new Stripe(i-(width-1)*.5,List.of(most.get().getKey())));
        }
        // Half-height concrete corner markings may use asphalt tiles in KRoads.
        boolean concrete=samples.stream().flatMap(r->r.cells.stream()).filter(Sample::concrete).count()*2>=(long)samples.size()*width;
        return new Profile(width,left,right,concrete,stripes);
    }
}
