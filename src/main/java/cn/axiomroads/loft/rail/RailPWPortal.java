package cn.axiomroads.loft.rail;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import cn.axiomroads.loft.rail.RailRequest.Seed;
import cn.axiomroads.loft.rail.RailPortalSpan.*;
import cn.axiomroads.loft.rail.RailPortalSpan.Module;
import static cn.axiomroads.loft.core.RailPath.require;

/** A transverse P&W beam can pass through one or more suspended cantilever posts. */
final class RailPWPortal {
    static boolean post(Seed s){return RailPWConfig.isPW(s.state())&&RailPW.isMast(s.state());}

    static Set<BlockPos> hangingFeet(RailTemplate template){
        var row=crossbar(template);
        if(row==null)return Set.of();
        var bottoms=new TreeMap<Integer,Seed>();
        for(var seed:template.seeds())if(seed.z()==row.z()&&post(seed))
            bottoms.merge(seed.x(),seed,(a,b)->a.y()<b.y()?a:b);
        int left=row.parts().getFirst().x(),right=row.parts().getLast().x();
        int outerBottom=Math.max(bottoms.get(left).y(),bottoms.get(right).y());
        var hanging=new HashSet<BlockPos>();
        for(var bottom:bottoms.subMap(left,false,right,false).values())
            if(bottom.y()>outerBottom&&template.seeds().stream().noneMatch(s->s.pos().equals(bottom.pos().below())))hanging.add(bottom.pos());
        return hanging;
    }

    static Row crossbar(RailTemplate t){
        var arms=t.seeds().stream().filter(RailPortalSpan::contact).toList();
        if(arms.size()<2||!arms.stream().allMatch(a->RailPWConfig.isCantilever(a.state())))return null;
        var byPos=new HashMap<BlockPos,Seed>();
        for(var s:t.seeds())byPos.put(s.pos(),s);
        var columns=new TreeSet<Integer>();
        int z=arms.getFirst().z();
        for(var arm:arms){
            var mount=byPos.get(arm.pos().offset(RailPW.supportOffset(arm.state())));
            if(mount==null||!post(mount)||mount.z()!=z||!columns.add(mount.x()))return null;
        }
        for(var beam:t.seeds())if(RailPWConfig.isBracket(beam.state())&&beam.z()==z&&beam.x()==columns.first()+1){
            var parts=new ArrayList<Seed>();
            for(int x=columns.first();x<=columns.last();x++){
                var s=byPos.get(new BlockPos(x,beam.y(),z));
                if(s==null||!(columns.contains(x)?post(s):RailPWConfig.isBracket(s.state())))break;
                parts.add(s);
            }
            if(parts.size()==columns.last()-columns.first()+1)return new Row(beam.y(),z,List.copyOf(parts));
        }
        return null;
    }

    private record Mount(int source,int x,int lane,boolean newHanger){}
    static Module fit(RailTemplate t,Row row,List<Lane> lanes,List<Seed> arms,List<Double> contacts,int foot,int extra){
        var posts=arms.stream().map(a->a.pos().offset(RailPW.supportOffset(a.state())).getX()).toList();
        int last=posts.size()-1;
        for(int i=1;i<=last;i++)require(posts.get(i)>posts.get(i-1),"跨架腕臂交叉，请按横向股道顺序布置模板挂点");
        double offset=lanes.getFirst().lateral()-contacts.getFirst();
        var mounts=new ArrayList<Mount>();
        int left=posts.getFirst()+foot-extra;
        mounts.add(new Mount(0,left,lanes.getFirst().id(),false));
        int right=posts.getLast()+(int)Math.round(lanes.getLast().lateral()-offset-contacts.getLast());
        for(int i=1;i<lanes.size()-1;i++){
            int k=last==1?0:Math.clamp((int)Math.round(i*last/(lanes.size()-1.0)),1,last-1);
            int x=posts.get(k)+(int)Math.round(lanes.get(i).lateral()-offset-contacts.get(k));
            // Leave a beam cell between neighbouring supports and separate their native arm hosts.
            int max=right-3*(lanes.size()-1-i);
            int min=mounts.getLast().x()+3;
            require(max>=min,"此断面放不下各股腕臂吊柱，请缩小共架股道组");
            mounts.add(new Mount(k,Math.clamp(x,min,max),lanes.get(i).id(),last==1));
        }
        require(right>=mounts.getLast().x()+2,"门架两侧柱位过近，请调整架宽");
        mounts.add(new Mount(last,right,lanes.size()==1?-1:lanes.getLast().id(),false));
        require(Math.abs((right-left)-(posts.getLast()-posts.getFirst()))<=128,"横跨宽度超出模板可调范围");
        for(var lane:lanes)require(Math.abs(lane.height()-lanes.getFirst().height())<.75,"相邻股道高差过大，请拆架");

        var parts=new LinkedHashMap<BlockPos,Seed>();var configs=new HashMap<BlockPos,CompoundTag>();
        var sockets=new HashMap<BlockPos,Socket>();
        var beam=new HashSet<>(row.parts());
        for(var s:t.seeds()){
            if(beam.contains(s)&&!post(s))continue;
            int owner=arms.indexOf(s);
            if(owner<0){
                owner=0;
                for(int k=1;k<posts.size();k++)if(Math.abs(s.x()-posts.get(k))<Math.abs(s.x()-posts.get(owner)))owner=k;
            }
            for(var m:mounts){
                if(owner!=m.source()||s.equals(arms.get(owner))&&m.lane()<0)continue;
                if(m.newHanger()&&!s.equals(arms.get(owner))){
                    int y=arms.get(owner).pos().offset(RailPW.supportOffset(arms.get(owner).state())).getY();
                    if(!post(s)||s.x()!=posts.get(owner)||s.z()!=row.z()||s.y()<Math.min(y,row.y())||s.y()>Math.max(y,row.y()))continue;
                }
                var placed=put(parts,s,s.x()+m.x()-posts.get(owner));
                var config=t.pawData().get(s.pos());if(config!=null)configs.put(placed,config);
                if(arms.get(owner).equals(s))sockets.put(placed,new Socket(m.lane(),s.x()));
                else if(RailStructures.isPWNode(s.state())||RailStructures.isElectrical(s.state()))sockets.put(placed,new Socket(-1,s.x()));
            }
        }
        // Build each bay from the brackets attached to its two posts. A hanger is a
        // physical break in the beam, including when a fourth lane duplicates that hanger.
        for(int i=1;i<mounts.size();i++){
            var a=mounts.get(i-1);var b=mounts.get(i);
            int first=posts.get(a.source())-posts.getFirst()+1;
            int end=posts.get(b.newHanger()?last:b.source())-posts.getFirst()-1;
            var leftJoint=row.parts().get(first);var rightJoint=row.parts().get(end);
            for(int x=a.x()+1;x<b.x();x++){
                int dl=x-a.x(),dr=b.x()-x;
                var seed=dl<=dr?leftJoint:rightJoint;
                var state=seed.state();
                if(Math.min(dl,dr)>1)state=state.setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.CONNECTION_TYPE,
                    de.mrjulsen.paw.block.PowerLineBracketBlock.EConnectionType.NONE);
                put(parts,new Seed(seed.x(),row.y(),row.z(),state),x);
            }
        }
        int min=parts.keySet().stream().mapToInt(BlockPos::getX).min().orElseThrow();
        int max=parts.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
        var normalized=new ArrayList<Seed>();var saved=new HashMap<BlockPos,CompoundTag>();var mapped=new HashMap<BlockPos,Socket>();
        for(var s:parts.values()){
            var n=new Seed(s.x()-min,s.y(),s.z(),s.state());normalized.add(n);
            if(configs.containsKey(s.pos()))saved.put(n.pos(),configs.get(s.pos()));
            if(sockets.containsKey(s.pos()))mapped.put(n.pos(),sockets.get(s.pos()));
        }
        var result=new RailTemplate(t.name(),normalized,max-min+1,t.depth(),List.of(),saved,t.height(),(max-min)/2,t.referenceRailY());
        return new Module(result,offset+min,Map.copyOf(mapped),row);
    }
    private static BlockPos put(Map<BlockPos,Seed> parts,Seed seed,int x){
        var part=new Seed(x,seed.y(),seed.z(),seed.state());
        require(parts.putIfAbsent(part.pos(),part)==null,"门架杆件挤在同一位置 "+part.pos().toShortString()+"，请调整柱位或缩小共架组");
        return part.pos();
    }
}
