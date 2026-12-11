package cn.axiomroads.loft.rail;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock;
import static cn.axiomroads.loft.core.RailPath.require;

/** Rebuild a transverse row in template space, retaining native states at the ends and sockets. */
final class RailPortalSpan {
    record Row(int y,int z,List<RailRequest.Seed> parts) {}
    record Lane(int id,double lateral,double height,double station) {}
    record Socket(int lane,int sourceX) {}
    record Module(RailTemplate template,double offset,Map<BlockPos,Socket> sockets,Row row) {}
    static List<Row> rows(RailTemplate t){
        var portal=RailPWPortal.crossbar(t);
        var groups=new TreeMap<BlockPos,List<RailRequest.Seed>>();
        for(var part:t.seeds()){
            var state=part.state();
            if(!(RailPWConfig.isBracket(state)||RailPlan.ordinary(state)))continue;
            groups.computeIfAbsent(new BlockPos(0,part.y(),part.z()),k->new ArrayList<>()).add(part);
        }
        var rows=new ArrayList<Row>();
        for(var parts:groups.values()){
            parts.sort(Comparator.comparingInt(RailRequest.Seed::x));var run=new ArrayList<RailRequest.Seed>();
            for(var part:parts){
                if(!run.isEmpty()&&(part.x()!=run.getLast().x()+1||part.state().getBlock()!=run.getLast().state().getBlock())){
                    if(run.size()>=2)rows.add(new Row(run.getFirst().y(),run.getFirst().z(),List.copyOf(run)));run.clear();
                }
                run.add(part);
            }
            if(run.size()>=2)rows.add(new Row(run.getFirst().y(),run.getFirst().z(),List.copyOf(run)));
        }
        rows.sort(Comparator.<Row>comparingInt(r->r.parts().size()).reversed());
        if(portal!=null){
            rows.removeIf(r->r.y()==portal.y()&&r.z()==portal.z()&&portal.parts().containsAll(r.parts()));
            rows.addFirst(portal);
        }
        return rows;
    }
    static boolean contact(RailRequest.Seed s){return RailPWConfig.isCantilever(s.state())||s.state().getBlock() instanceof CatenaryHolderBlock;}
    static Module fit(RailTemplate source,Row row,List<Lane> lanes,List<RailRequest.Seed> contacts,List<Double> contactX,int foot){
        return fit(source,row,lanes,contacts,contactX,foot,0);
    }
    static Module fit(RailTemplate source,Row row,List<Lane> lanes,List<RailRequest.Seed> contacts,List<Double> contactX,int foot,int extraWidth){

        require(!lanes.isEmpty()&&contacts.size()==contactX.size(),"网架挂点数据无效");
        require(source.struts().isEmpty(),"伸缩门架需使用连续横杆模板，拉杆锚点模板请分股放置");
        if(row.parts().stream().anyMatch(RailPWPortal::post))
            return RailPWPortal.fit(source,row,lanes,contacts,contactX,foot,extraWidth);
        var first=lanes.getFirst();var last=lanes.getLast();
        var beam=row.parts();int lo=beam.getFirst().x(),hi=beam.getLast().x();
        var left=contacts.getFirst();var right=contacts.getLast();
        // A one-socket arm can grow from either side, following its mast.
        double mast=source.seeds().stream().filter(s->RailStructures.isPole(s.state())||RailPWConfig.isPW(s.state())&&RailPW.isMast(s.state())).mapToInt(RailRequest.Seed::x).average().orElse(lo);
        boolean reversed=contacts.size()==1&&mast>contactX.getFirst();
        var origin=reversed?last:first;
        double offset=origin.lateral()-contactX.getFirst();
        int delta=(int)Math.round(last.lateral()-first.lateral()-(contactX.getLast()-contactX.getFirst()));
        int shiftLeft=reversed?-delta:0,shiftRight=reversed?0:delta;
        // Move the left (or mirrored right) upright and trim/extend only the repeatable center.
        if(reversed)shiftRight+=foot+extraWidth;else shiftLeft+=foot-extraWidth;
        require(hi+shiftRight>=lo+shiftLeft&&Math.abs(delta)<=128,"横跨宽度超出模板可调范围");
        int cut=contacts.size()>1?(left.x()+right.x())/2:reversed?left.x()-1:left.x();
        var parts=new LinkedHashMap<BlockPos,RailRequest.Seed>();var configs=new HashMap<BlockPos,CompoundTag>();
        var sockets=new HashMap<BlockPos,Socket>();
        int pad=Math.max(0,-shiftLeft);
        for(var part:source.seeds()){
            if(contact(part)||beam.contains(part))continue;
            int dx=part.x()<=cut?shiftLeft:shiftRight;
            var target=put(parts,part,part.x()+dx+pad,part.y());
            var saved=source.pawData().get(part.pos());if(saved!=null)configs.put(target,saved);
            if(RailStructures.isPWNode(part.state())||RailStructures.isElectrical(part.state()))
                sockets.put(new BlockPos(part.x()+dx+pad,part.y(),part.z()),new Socket(-1,part.x()));
        }
        for(int x=lo+shiftLeft;x<=hi+shiftRight;x++){
            int index=x<=cut+shiftLeft?x-shiftLeft:x>cut+shiftRight?x-shiftRight:Math.clamp(cut,lo+1,hi);
            var part=beam.get(Math.clamp(index-lo,0,beam.size()-1));put(parts,part,x+pad,part.y());
        }
        for(int i=0;i<lanes.size();i++){
            var lane=lanes.get(i);int k=contacts.size()==1?0:(int)Math.round(i*(contacts.size()-1.0)/Math.max(1,lanes.size()-1));
            var part=contacts.get(k);
            int x=part.x()+(int)Math.round(lane.lateral()-offset-contactX.get(k))+pad;
            require(Math.abs(lane.height()-origin.height())<.75,"相邻股道高差过大，请拆架");
            var at=put(parts,part,x,part.y());
            sockets.put(at,new Socket(lane.id(),part.x()));
            var config=source.pawData().get(part.pos());if(config!=null)configs.put(at,config);
        }
        int min=parts.keySet().stream().mapToInt(BlockPos::getX).min().orElseThrow();
        require(min>=0,"伸缩后挂点超出模板边界，请更换横杆行或拆架");
        int width=parts.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow()+1;
        var result=new RailTemplate(source.name(),List.copyOf(parts.values()),width,source.depth(),List.of(),configs,source.height(),(width-1)/2,source.referenceRailY());
        return new Module(result,offset-pad,Map.copyOf(sockets),row);
    }
    /** Resize the free tip of a mast-mounted crossbar without moving its mast or contact. */
    static RailTemplate resizeTip(RailTemplate t,Row row,int extra){
        if(extra==0)return t;
        var beam=row.parts();int lo=beam.getFirst().x(),hi=beam.getLast().x();
        double mast=t.seeds().stream().filter(s->RailStructures.isPole(s.state())||RailPWConfig.isPW(s.state())&&RailPW.isMast(s.state()))
            .mapToInt(RailRequest.Seed::x).average().orElse(lo);
        boolean right=Math.abs(hi-mast)>=Math.abs(lo-mast);
        int tip=right?hi:lo,delta=right?extra:-extra,pad=Math.max(0,-Math.min(0,tip+delta));
        require(beam.size()+extra>=2,"横杆至少保留两节");
        var parts=new LinkedHashMap<BlockPos,RailRequest.Seed>();var configs=new HashMap<BlockPos,CompoundTag>();
        for(var part:t.seeds()){
            if(beam.contains(part))continue;
            int x=part.x()+pad;
            if(part.y()>=row.y()&&part.z()==row.z()&&part.x()==tip)x+=delta;
            var at=put(parts,part,x,part.y());var config=t.pawData().get(part.pos());if(config!=null)configs.put(at,config);
        }
        for(int x=right?lo:lo+delta;x<=(right?hi+delta:hi);x++){
            int index=Math.clamp(x-lo,0,beam.size()-1);
            put(parts,beam.get(index),x+pad,row.y());
        }
        require(t.struts().isEmpty(),"拉杆锚点模板不可单独伸缩横杆");
        int width=parts.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow()+1;
        return new RailTemplate(t.name(),List.copyOf(parts.values()),width,t.depth(),List.of(),configs,t.height(),(width-1)/2,t.referenceRailY());
    }
    private static BlockPos put(Map<BlockPos,RailRequest.Seed> parts,RailRequest.Seed s,int x,int y){
        var part=new RailRequest.Seed(x,y,s.z(),s.state());var prior=parts.putIfAbsent(part.pos(),part);
        require(prior==null,"伸缩后挂点或端部重叠，请调整线距或拆架");return part.pos();
    }
}
