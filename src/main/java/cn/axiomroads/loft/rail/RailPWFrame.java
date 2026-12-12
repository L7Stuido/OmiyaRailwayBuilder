package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import de.mrjulsen.paw.block.abstractions.*;
import net.minecraft.core.*;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import java.util.function.*;

/** Keep each native support chain on an integer quarter-turn lattice. Its model and ports
 * receive the remaining angle about the selected foot. World-space rotation never changes adjacency. */
final class RailPWFrame {
    record Part(BlockPos host,BlockState state,RailPose pose) {}
    private record Alignment(Rotation rotation,double residual,RailFootFit.Shift shift) {}
    private final Map<BlockPos,RailRequest.Seed> members=new LinkedHashMap<>();
    private final Set<BlockPos> generated=new HashSet<>();
    private final List<List<RailRequest.Seed>> groups=new ArrayList<>();
    private final Set<BlockPos> sourceDeck=new HashSet<>();
    private final Set<BlockPos> hangingFeet;
    RailPWFrame(RailTemplate template){
        hangingFeet=RailPWPortal.hangingFeet(template);
        for(var seed:template.seeds())if(!RailPWConfig.isPW(seed.state())&&seed.state().isFaceSturdy(EmptyBlockGetter.INSTANCE,seed.pos(),Direction.UP))sourceDeck.add(seed.pos());
        for(var s:template.seeds())if(RailPWConfig.isPW(s.state()))members.put(s.pos(),s);
        Map<BlockPos,List<BlockPos>> links=new HashMap<>();
        var brackets=members.values().stream().filter(s->RailPW.bracket(s.state())).toList();
        var source=new HashMap<BlockPos,RailRequest.Seed>();for(var s:template.seeds())source.put(s.pos(),s);
        for(int i=0;i<brackets.size();i++)for(int j=i+1;j<brackets.size();j++){
            var a=brackets.get(i);var b=brackets.get(j);
            if(!RailPWBrackets.joins(a,b,source))continue;
            link(links,a.pos(),b.pos());
            for(var s:RailPWBrackets.fillGap(a,b,source)){
                if(source.putIfAbsent(s.pos(),s)==null){members.put(s.pos(),s);generated.add(s.pos());}
            }
        }
        RailPWBrackets.orientUnsupportedHalf(members);
        for(var s:members.values()){
            var state=s.state();var p=s.pos();
            if(RailPW.bracket(state))link(links,p,p.offset(RailPW.bracketSupport(state)));
            else if(RailPW.connector(state))link(links,p,p.offset(RailPW.supportOffset(state)));
            else link(links,p,p.below());

        }
        var seen=new HashSet<BlockPos>();
        for(var seed:members.values()){
            if(!seen.add(seed.pos()))continue;
            var group=new ArrayList<RailRequest.Seed>();var queue=new ArrayDeque<BlockPos>();queue.add(seed.pos());
            while(!queue.isEmpty()){
                var pos=queue.remove();group.add(members.get(pos));
                for(var next:links.getOrDefault(pos,List.of()))if(seen.add(next))queue.add(next);
            }
            groups.add(List.copyOf(group));
        }
    }
    // Parts of a skewed portal can occupy several template rows. Move the whole
    // connected assembly whenever an intermediate contact station is needed.
    Map<Integer,Set<BlockPos>> stationGroups(){
        var rows=new TreeMap<Integer,Set<BlockPos>>();
        for(var group:groups){
            int row=group.stream().filter(s->RailPW.cantilever(s.state())).mapToInt(RailRequest.Seed::z).min()
                .orElseGet(()->group.stream().mapToInt(RailRequest.Seed::z).min().orElseThrow());
            var positions=rows.computeIfAbsent(row,k->new HashSet<>());
            for(var seed:group)positions.add(seed.pos());
        }
        return rows;
    }
    boolean canPoseEntireFrame(){
        return !groups.isEmpty()&&canPose(members.keySet());
    }
    private boolean foot(RailRequest.Seed seed){
        return seed.state().getBlock() instanceof IHorizontalExtensionConnectable
            &&!members.containsKey(seed.pos().below())&&!hangingFeet.contains(seed.pos());
    }
    boolean canPose(Set<BlockPos> rows){
        return groups.stream().filter(g->rows.contains(g.getFirst().pos())).allMatch(g->
            g.stream().allMatch(s->s.state().getBlock() instanceof AbstractRotatableBlock)
            &&g.stream().anyMatch(this::foot));
    }
    private void link(Map<BlockPos,List<BlockPos>> links,BlockPos a,BlockPos b){
        if(!members.containsKey(b))return;
        links.computeIfAbsent(a,k->new ArrayList<>()).add(b);links.computeIfAbsent(b,k->new ArrayList<>()).add(a);
    }
    Map<BlockPos,Part> layout(RailPlan plan,boolean record,RailPlacement.Bridge options,Function<RailRequest.Seed,V> center,
            ToDoubleFunction<RailRequest.Seed> heading,Predicate<RailRequest.Seed> included){
        Map<BlockPos,Part> parts=new HashMap<>();
        for(var group:groups){
            if(!group.stream().allMatch(included))continue;
            var feet=group.stream().filter(this::foot).sorted(Comparator.comparingInt(RailRequest.Seed::x).thenComparingInt(RailRequest.Seed::z)).toList();
            if(feet.isEmpty()){
                if(record)plan.issue(BlockPos.containing(RailPlan.vec(center.apply(group.getFirst()))),"整架精调需要一同复制 P&W 柱脚及相连的杆件");
                continue;
            }
            var pivot=options.lockLeft()?feet.getFirst():feet.getLast();var origin=center.apply(pivot);
            double line=heading.applyAsDouble(pivot),step=Math.PI*2/256;
            double angle=(Math.round(line/step)+Math.round(options.yaw()*256/360))*step;
            double c=Math.cos(line),s=Math.sin(line);
            double x=Math.round(origin.x()*16)/16.0+options.lateral()*c+options.along()*s;
            double z=Math.round(origin.z()*16)/16.0-options.lateral()*s+options.along()*c;
            var anchor=BlockPos.containing(x,origin.y(),z);
            var requested=fit(plan,feet,pivot,center,angle,c,s,x,z,anchor,options.setback(),false);
            var alignment=requested;
            if(feet.size()>1&&options.yaw()==0&&alignment.shift.withinLimits()&&!alignment.shift.supported()){
                for(int i=1;i<=4&&!alignment.shift.setback();i++){
                    for(int sign:new int[]{-1,1}){
                        var trial=fit(plan,feet,pivot,center,angle+sign*i*step,c,s,x,z,anchor,options.setback(),true);
                        if(!trial.shift.supported())continue;
                        if(!alignment.shift.supported()||trial.shift.setback()&&!alignment.shift.setback())alignment=trial;
                    }
                }
            }
            var rotation=alignment.rotation();double residual=alignment.residual();var correction=alignment.shift();
            if(record){
                plan.tunedFrames++;
                if(!correction.withinLimits())plan.issue(anchor,"精调柱脚超出横向 ±1 格或纵向 ±4 格的模板限界");
                else {
                    if(correction.x()!=0||correction.z()!=0||alignment!=requested)plan.adjustedFrames++;
                    if(alignment!=requested)plan.rotatedFrames++;
                    if(!correction.supported())plan.unsupportedFrames++;
                    else if(!correction.setback())plan.shortSetbackFrames++;
                }
            }
            x+=correction.x();z+=correction.z();
            anchor=BlockPos.containing(x,origin.y(),z);
            var nativeCells=new ArrayList<BlockPos>();
            for(var seed:group)nativeCells.add(anchor.offset(seed.pos().subtract(pivot.pos()).rotate(rotation)));
            var storageShift=BlockPos.ZERO;
            if(nativeCells.stream().anyMatch(plan.poses::containsKey)){
                storageShift=RailPlan.REPAIR_OFFSETS.stream().filter(d->d.getY()==0&&nativeCells.stream().noneMatch(p->
                    plan.poses.containsKey(p.offset(d))||plan.nodes.containsKey(p.offset(d)))).findFirst().orElse(BlockPos.ZERO);
            }
            for(var seed:group){
                var host=anchor.offset(seed.pos().subtract(pivot.pos()).rotate(rotation));
                var pose=RailPose.at(host,anchor,residual,x-anchor.getX()-.5,z-anchor.getZ()-.5);
                host=host.offset(storageShift);
                pose=new RailPose(pose.dx()-storageShift.getX(),pose.dz()-storageShift.getZ(),residual);
                var state=rotate(seed.state(),rotation);
                if(RailPW.connector(state)&&!RailPW.cantilever(state)){
                    var support=members.get(seed.pos().offset(RailPW.supportOffset(seed.state())));
                    if(support!=null&&RailPW.bracket(support.state()))state=RailPW.onSupport(state,rotate(support.state(),rotation));
                }
                if(RailPW.bracket(state)){
                    var support=members.get(seed.pos().offset(RailPW.bracketSupport(seed.state())));
                    if(support!=null&&support.state().getBlock() instanceof IHorizontalExtensionConnectable post){
                        var parent=host.offset(RailPW.bracketSupport(state));
                        state=state.setValue(de.mrjulsen.paw.block.PowerLineBracketBlock.POST_TYPE,
                            post.postConnectionType(null,rotate(support.state(),rotation),parent,state,host));
                    }
                }
                parts.put(seed.pos(),new Part(host,state,pose));
                if(record){
                    if(!(state.getBlock() instanceof AbstractRotatableBlock))plan.issue(host,"此 P&W 构件缺少原生可旋转形状");
                    if(plan.poses.putIfAbsent(host,pose)!=null)plan.issue(host,"两个精调构件共用承载格");
                    if(generated.contains(seed.pos()))plan.putRigidBlock(host,state);
                    var shape=pose.shape(state.getShape(EmptyBlockGetter.INSTANCE,host));
                    for(var cell:RailPoseSpace.cells(host,shape))plan.posedCells.computeIfAbsent(cell,k->new HashSet<>()).add(host);
                }
            }
        }
        return parts;
    }
    private Alignment fit(RailPlan plan,List<RailRequest.Seed> feet,RailRequest.Seed pivot,Function<RailRequest.Seed,V> center,
            double angle,double c,double s,double x,double z,BlockPos anchor,double setback,boolean fullSupportOnly){
        int quarter=(int)Math.round(angle/(Math.PI/2));var rotation=Rotation.values()[Math.floorMod(-quarter,4)];
        double residual=angle-quarter*Math.PI/2;
        var fit=new RailFootFit(plan,c,s,setback);
        for(var foot:feet){
            var host=anchor.offset(foot.pos().subtract(pivot.pos()).rotate(rotation));
            var pose=RailPose.at(host,anchor,residual,x-anchor.getX()-.5,z-anchor.getZ()-.5);
            fit.add(new Part(host,rotate(foot.state(),rotation),pose),center.apply(foot),sourceDeck.contains(foot.pos().below()));
        }
        return new Alignment(rotation,residual,fit.choose(fullSupportOnly));
    }
    private static BlockState rotate(BlockState state,Rotation rotation){
        if(state.getBlock() instanceof AbstractRotatableBlock)return state.setValue(AbstractRotatableBlock.FACING,rotation.rotate(state.getValue(AbstractRotatableBlock.FACING)));
        return state.rotate(rotation);
    }
}
