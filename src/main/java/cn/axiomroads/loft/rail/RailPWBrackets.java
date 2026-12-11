package cn.axiomroads.loft.rail;

import de.mrjulsen.paw.block.PowerLineBracketBlock;
import de.mrjulsen.paw.block.abstractions.*;
import net.minecraft.core.*;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import java.util.function.Function;

/** A connected portal has one native beam axis, even if its source halves face each other. */
final class RailPWBrackets {
    static void trimUnmappedSupports(RailPlan plan,RailTemplate template,Function<RailRequest.Seed,BlockPos> position,Map<BlockPos,BlockPos> mapped,java.util.function.Predicate<RailRequest.Seed> included) {
        if(plan.earthworkBlocks.isEmpty()&&plan.baseSourceY.isEmpty())return;
        var columns=new LinkedHashMap<String,List<RailRequest.Seed>>();
        for(var s:template.seeds())if(included.test(s)&&!mapped.containsKey(s.pos())&&RailPWConfig.isPW(s.state())&&!RailPW.bracket(s.state())&&!RailStructures.isPWNode(s.state()))
            columns.computeIfAbsent(s.x()+":"+s.z(),k->new ArrayList<>()).add(s);
        for(var column:columns.values()) {
            var first=column.getFirst();int keepFrom=Integer.MAX_VALUE,cut=-1;
            for(var s:template.seeds())if(RailStructures.isPWNode(s.state())||RailPW.bracket(s.state())) {
                var parent=s.pos().offset(RailPW.bracket(s.state())?RailPW.bracketSupport(s.state()):RailPW.supportOffset(s.state()));
                if(parent.getX()==first.x()&&parent.getZ()==first.z())keepFrom=Math.min(keepFrom,parent.getY());
            }
            cut=buriedThrough(plan,column,position);
            if(cut<keepFrom)for(var s:column)if(s.y()<=cut)mapped.put(s.pos(),null);
        }
    }
    static boolean foundation(RailPlan plan,BlockPos pos){
        var state=plan.blocks.get(pos);
        return (plan.earthworkBlocks.contains(pos)||plan.baseSourceY.containsKey(pos))&&structural(state)&&!state.hasBlockEntity()
            &&state.isFaceSturdy(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,pos,Direction.UP);
    }
    static int buriedThrough(RailPlan plan,List<RailRequest.Seed> column,Function<RailRequest.Seed,BlockPos> position){
        int top=-1,lowest=column.stream().mapToInt(RailRequest.Seed::y).min().orElse(0);
        for(var seed:column.stream().sorted(Comparator.comparingInt(RailRequest.Seed::y)).toList()){
            var at=position.apply(seed);
            if(plan.earthworkBlocks.contains(at))top=seed.y();
            else if((top<0?seed.y()==lowest:seed.y()==top+1)&&foundation(plan,at))top=seed.y();
        }
        return top;
    }
    private record Segment(BlockPos pos,BlockState state) {}
    private static Segment next(Segment prior) {
        var state=prior.state();
        int segments=Math.abs(AbstractRotatableBlock.signedRotationIndex(state))==1?2:1;
        int part=state.getValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT)%segments+1;
        state=state.setValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT,part)
            .setValue(PowerLineBracketBlock.CONNECTION_TYPE,state.getValue(PowerLineBracketBlock.CONNECTION_TYPE)==PowerLineBracketBlock.EConnectionType.ON_POST
                ?PowerLineBracketBlock.EConnectionType.ON_POST_EXTENSION:PowerLineBracketBlock.EConnectionType.NONE);
        return new Segment(prior.pos().subtract(RailPW.bracketSupport(state)),state);
    }
    static void orientUnsupportedHalf(Map<BlockPos,RailRequest.Seed> members){
        var children=new HashMap<BlockPos,List<BlockPos>>();
        var rooted=new HashSet<BlockPos>();var queue=new ArrayDeque<BlockPos>();
        for(var seed:members.values())if(RailPW.bracket(seed.state())){
            if(support(members,seed)!=null){rooted.add(seed.pos());queue.add(seed.pos());}
            var parent=seed.pos().offset(RailPW.bracketSupport(seed.state()));
            children.computeIfAbsent(parent,k->new ArrayList<>()).add(seed.pos());
        }
        while(!queue.isEmpty())for(var child:children.getOrDefault(queue.remove(),List.of()))
            if(rooted.add(child))queue.add(child);
        queue.addAll(rooted);
        while(!queue.isEmpty()){
            var p=queue.remove();var beam=members.get(p);var extension=next(new Segment(p,beam.state()));
            var seed=members.get(extension.pos());
            if(seed==null||!RailPW.bracket(seed.state())||!joins(beam,seed)||!rooted.add(seed.pos()))continue;
            var state=seed.state().getBlock().withPropertiesOf(extension.state());
            members.put(seed.pos(),new RailRequest.Seed(seed.x(),seed.y(),seed.z(),state));
            queue.add(seed.pos());
        }
    }
    static boolean joins(RailRequest.Seed a,RailRequest.Seed b) {
        if(a.y()!=b.y()
            ||a.state().getValue(PowerLineBracketBlock.HALF)!=b.state().getValue(PowerLineBracketBlock.HALF))return false;
        var block=(AbstractRotatableBlock)a.state().getBlock();
        if(Math.abs(Math.IEEEremainder(block.getYRotation(a.state())-block.getYRotation(b.state()),180))>.001)return false;
        boolean adjacent=a.pos().offset(RailPW.bracketSupport(a.state())).equals(b.pos())
            ||b.pos().offset(RailPW.bracketSupport(b.state())).equals(a.pos())
            ||next(new Segment(a.pos(),a.state())).pos().equals(b.pos())
            ||next(new Segment(b.pos(),b.state())).pos().equals(a.pos());
        if(adjacent)return true;
        // Two arms may stop short of the middle in the clipboard. Opposing collinear
        // halves still belong to one portal; parallel arms at different stations do not.
        double angle=Math.toRadians(block.getYRotation(a.state()));
        double dx=b.x()-a.x(),dz=b.z()-a.z();
        return Math.abs(Math.IEEEremainder(block.getYRotation(a.state())-block.getYRotation(b.state()),360))>179.99
            &&-Math.sin(angle)*dx-Math.cos(angle)*dz>0
            &&Math.abs(Math.cos(angle)*dx-Math.sin(angle)*dz)<.01;
    }
    static boolean joins(RailRequest.Seed a,RailRequest.Seed b,Map<BlockPos,RailRequest.Seed> source) {
        if(!joins(a,b))return false;
        if(a.pos().distManhattan(b.pos())<=1)return true;
        return clearRun(a,b.pos(),source)||clearRun(b,a.pos(),source);
    }
    private static boolean clearRun(RailRequest.Seed start,BlockPos end,Map<BlockPos,RailRequest.Seed> source){
        var segment=new Segment(start.pos(),start.state());
        double remaining=start.pos().distSqr(end);
        while(true){
            segment=next(segment);
            if(segment.pos().equals(end))return true;
            double distance=segment.pos().distSqr(end);
            var part=source.get(segment.pos());
            if(distance>=remaining||part!=null&&!RailPW.bracket(part.state()))return false;
            remaining=distance;
        }
    }
    /** Complete missing spans between opposed native arms in template coordinates before posing them. */
    static List<RailRequest.Seed> fillGap(RailRequest.Seed left,RailRequest.Seed right,Map<BlockPos,RailRequest.Seed> source){
        var block=(AbstractRotatableBlock)left.state().getBlock();
        if(Math.abs(Math.IEEEremainder(block.getYRotation(left.state())-block.getYRotation(right.state()),360))<179.99)return List.of();
        var current=new Segment(left.pos(),left.state());var gap=new ArrayList<RailRequest.Seed>();
        double remaining=current.pos().distSqr(right.pos());
        while(remaining>0){
            current=next(current);double distance=current.pos().distSqr(right.pos());
            if(distance>=remaining)return List.of();
            if(source.containsKey(current.pos()))return gap;
            var p=current.pos();gap.add(new RailRequest.Seed(p.getX(),p.getY(),p.getZ(),current.state()));
            cn.axiomroads.loft.core.RailPath.require(gap.size()<=RailPlan.BLOCK_LIMIT,"补齐模板横梁超过施工上限");
            remaining=distance;
        }
        return gap;
    }
    static Map<BlockPos,BlockPos> build(RailPlan plan,RailTemplate template,java.util.function.ToDoubleFunction<RailRequest.Seed> yawAt,Function<RailRequest.Seed,BlockPos> rawPosition,java.util.function.Predicate<RailRequest.Seed> included,boolean bridgeSection) {
        Map<BlockPos,RailRequest.Seed> source=new LinkedHashMap<>();for(var seed:template.seeds())source.put(seed.pos(),seed);
        Map<BlockPos,BlockPos> result=new HashMap<>();Set<BlockPos> remaining=new LinkedHashSet<>();
        for(var seed:template.seeds())if(RailPW.bracket(seed.state()))remaining.add(seed.pos());
        var components=new ArrayList<Set<BlockPos>>();
        while(!remaining.isEmpty()) {
            Set<BlockPos> component=new LinkedHashSet<>();component.add(remaining.iterator().next());
            boolean changed;do {changed=false;for(var p:remaining)if(!component.contains(p)&&component.stream().anyMatch(q->joins(source.get(p),source.get(q),source))){component.add(p);changed=true;}}while(changed);
            components.add(component);remaining.removeAll(component);
        }
        // The spanning beam establishes the two canonical uprights. Short branches at
        // other heights must use those same columns, never regenerate their old positions.
        components.sort(Comparator.<Set<BlockPos>>comparingInt(c->(int)c.stream().map(source::get).map(s->support(source,s)).filter(Objects::nonNull).map(s->s.x()+":"+s.z()).distinct().count()).reversed()
            .thenComparing(Comparator.comparingInt((Set<BlockPos> c)->c.size()).reversed()));
        var module=new LinkedHashMap<BlockPos,BlockState>();
        var fixedFeet=new LinkedHashMap<RailRequest.Seed,Double>();
        var lockedFeet=new HashSet<RailRequest.Seed>();
        var tuning=plan.placement().bridge();
        boolean tune=tuning.enabled()&&bridgeSection;
        Function<RailRequest.Seed,BlockPos> position=s->result.containsKey(s.pos())?result.get(s.pos()):rawPosition.apply(s);
        for(var component:components) {
            var root=component.stream().map(source::get).filter(s->support(source,s)!=null)
                .min(Comparator.comparingInt(RailRequest.Seed::x).thenComparingInt(RailRequest.Seed::z)).orElse(source.get(component.iterator().next()));
            var chain=component.stream().map(source::get).sorted(Comparator.comparingDouble(s->s.pos().distSqr(root.pos()))).toList();
            var rootSupport=support(source,root);
            var farRoot=chain.stream().filter(s->{var parent=support(source,s);return parent!=null&&rootSupport!=null&&!parent.pos().equals(rootSupport.pos());})
                .max(Comparator.comparingDouble(s->s.pos().distSqr(root.pos()))).orElse(null);
            var farSupport=farRoot==null?null:support(source,farRoot);
            if(chain.stream().anyMatch(s->!included.test(s))||rootSupport!=null&&!included.test(rootSupport)||farSupport!=null&&!included.test(farSupport)) {
                for(var seed:chain)result.put(seed.pos(),null);
                for(var seed:template.seeds())if(RailStructures.isPWNode(seed.state())&&component.contains(seed.pos().offset(RailPW.supportOffset(seed.state()))))result.put(seed.pos(),null);
                continue;
            }
            double yaw=yawAt.applyAsDouble(root);
            // Establish the root upright before any beam is traced. Rasterizing the
            // curved trackbed can occupy its foot even when the template was clear.
            // Move a clashing upright one cell outward, including every attached level.
            boolean fixedRoot=rootSupport!=null&&fixedFoot(source,rootSupport),fixedFar=farSupport!=null&&fixedFoot(source,farSupport);
            double angle=tune&&(fixedRoot||fixedFar)?Math.toRadians(tuning.yaw()):0;
            java.util.function.ToDoubleFunction<RailRequest.Seed> componentYaw=s->yawAt.applyAsDouble(s)+angle;
            if(tune&&fixedRoot&&tuning.lockLeft())lockedFeet.add(rootSupport);
            if(fixedRoot)fixedFeet.put(rootSupport,yaw);
            if(fixedFar)fixedFeet.put(farSupport,yaw);
            if(rootSupport!=null&&!result.containsKey(rootSupport.pos())) {
                var rootPos=rawPosition.apply(rootSupport);
                if(fixedRoot)rootPos=fitRoot(plan,source,root,rootSupport,farRoot,farSupport,chain,rawPosition,yaw,angle,tune);
                else if(footClashes(plan,source,rootSupport,rawPosition,yaw))rootPos=rootPos.relative(outward(source,rootSupport,yaw));
                moveSupportColumn(plan,source,rootSupport,rootPos,rawPosition,result,componentYaw,module);
            }
            boolean farOnTop=farRoot!=null&&farRoot.state().getValue(PowerLineBracketBlock.CONNECTION_TYPE)==PowerLineBracketBlock.EConnectionType.ON_POST;
            var state=RailPW.rotate(root.state(),yaw+angle);
            if(state.getValue(PowerLineBracketBlock.CONNECTION_TYPE)==PowerLineBracketBlock.EConnectionType.AT_POST)
                state=state.setValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT,Math.abs(AbstractRotatableBlock.signedRotationIndex(state))==1?2:1);
            var pos=rootSupport==null?position.apply(root):position.apply(rootSupport).subtract(RailPW.bracketSupport(state));
            if(rootSupport!=null)state=withPostType(state,rootSupport,position.apply(rootSupport),pos);
            var end=position.apply(farSupport==null?chain.getLast():farSupport);
            if(farSupport!=null&&!fixedFar&&!result.containsKey(farSupport.pos())&&footClashes(plan,source,farSupport,rawPosition,yaw))end=end.relative(outward(source,farSupport,yaw));
            var axis=end.subtract(pos);double axisLength=Math.hypot(axis.getX(),axis.getZ());
            double sourceLength=Math.sqrt(root.pos().distSqr(chain.getLast().pos()));
            List<Segment> generated=new ArrayList<>();var current=new Segment(pos,state);double closest=Double.POSITIVE_INFINITY;int last=0;
            Segment cap=null;boolean foundDeck=false;
            for(int i=0;i<=Math.ceil(sourceLength*2)+9;i++) {
                generated.add(current);
                var joint=farSupport==null?null:reverseJoint(current,farOnTop);
                var supportPos=farSupport==null?current.pos():joint==null?null:joint.pos().offset(RailPW.bracketSupport(joint.state()));
                if(supportPos!=null&&(farSupport==null||i>0)) {
                    double distance=tune&&fixedFar?moveCost(supportPos,rawPosition.apply(farSupport),yaw,tuning):supportPos.distSqr(end);
                    // A supported reverse cap is not necessarily on the beam's model
                    // axis. Match the native model offset as well as the support cell.
                    boolean outwardEnough=fixedFar||farSupport==null||axisLength<1e-8
                        ||(supportPos.getX()-end.getX())*axis.getX()+(supportPos.getZ()-end.getZ())*axis.getZ()>=0;
                    boolean sameColumn=farSupport==null||!result.containsKey(farSupport.pos())||supportPos.equals(end);
                    boolean onDeck=!fixedFar||fitsFoot(plan,source,farSupport,supportPos,rawPosition,yaw,angle,tune);
                    boolean legal=!fixedFar||inBounds(supportPos.subtract(rawPosition.apply(farSupport)),yaw);
                    if(sameColumn&&outwardEnough&&legal&&((onDeck&&!foundDeck)||(onDeck==foundDeck&&distance<closest))){
                        closest=distance;last=i;cap=joint;foundDeck=onDeck;
                    }
                }
                current=next(current);
            }
            if(farSupport!=null&&cap==null&&rootSupport!=null){
                var tip=rawPosition.apply(chain.getLast());
                last=0;
                for(int i=1;i<generated.size();i++)
                    if(generated.get(i).pos().distSqr(tip)<generated.get(last).pos().distSqr(tip))last=i;
                if(tune&&!inBounds(generated.get(last).pos().subtract(tip),yaw))
                    plan.issue(generated.get(last).pos(),"单侧承重横杆的自由端超出模板横纵位移范围，请调整偏航");
                if(!result.containsKey(farSupport.pos()))moveSupportColumn(plan,source,farSupport,end,rawPosition,result,componentYaw,module);
            }
            int beamLast=last;
            if(rootSupport!=null&&!result.containsKey(rootSupport.pos()))moveSupportColumn(plan,source,rootSupport,position.apply(rootSupport),rawPosition,result,componentYaw,module);
            if(farSupport!=null) {
                if(cap!=null) {
                    var farPos=cap.pos().offset(RailPW.bracketSupport(cap.state()));
                    if(!result.containsKey(farSupport.pos()))moveSupportColumn(plan,source,farSupport,farPos,rawPosition,result,componentYaw,module);
                    generated.set(beamLast,new Segment(cap.pos(),withPostType(cap.state(),farSupport,farPos,cap.pos())));
                }
            }
            for(int i=0;i<=beamLast;i++){
                var segment=generated.get(i);
                double distance=beamLast==0?0:sourceLength*i/beamLast;
                var material=chain.stream().min(Comparator.comparingDouble(s->Math.abs(Math.sqrt(root.pos().distSqr(s.pos()))-distance))).orElseThrow();
                module.put(segment.pos(),material.state().getBlock().withPropertiesOf(segment.state()));
            }
            for(var seed:chain) {
                double fraction=sourceLength<1e-8?0:Math.sqrt(root.pos().distSqr(seed.pos()))/sourceLength;
                result.put(seed.pos(),generated.get(Math.clamp((int)Math.round(fraction*beamLast),0,beamLast)).pos());
            }
        }

        var shift=plan.rigidModuleShift(module,delta->fixedFeet.isEmpty()||delta.getY()==0&&fixedFeet.entrySet().stream().allMatch(e->{
            var target=result.get(e.getKey().pos());
            return target!=null&&(!lockedFeet.contains(e.getKey())||target.offset(delta).equals(rawPosition.apply(e.getKey())))&&fitsFoot(plan,source,e.getKey(),target.offset(delta),rawPosition,e.getValue(),tune?Math.toRadians(tuning.yaw()):0,tune);
        }));
        if(tune&&!fixedFeet.isEmpty()){
            double clearance=4;boolean supported=true;
            for(var e:fixedFeet.entrySet()){
                var support=e.getKey();var target=result.get(support.pos());if(target==null)continue;
                var base=foot(source,support);var delta=target.offset(shift).subtract(rawPosition.apply(support));
                var finalFoot=rawPosition.apply(base).offset(delta);var state=RailPW.rotate(base.state(),e.getValue()+Math.toRadians(tuning.yaw()));
                if(!inBounds(delta,e.getValue()))plan.issue(finalFoot,"桥缘脚座位移超出模板限界");
                supported&=deckClearance(plan,finalFoot,state,0);
                double lo=0,hi=4;
                for(int i=0;i<8;i++){double mid=(lo+hi)/2;if(deckClearance(plan,finalFoot,state,mid))lo=mid;else hi=mid;}
                clearance=Math.min(clearance,lo);
            }
            plan.tunedFrames++;
            if(!supported)plan.unsupportedFrames++;
            else if(clearance+1.0/64<tuning.setback())plan.shortSetbackFrames++;
            if(plan.notices.size()<16)plan.notices.add(String.format(Locale.ROOT,"桥缘脚座 %s，实测退距至少 %.2f 格，横梁实际朝向 %.2f°",result.get(fixedFeet.keySet().iterator().next().pos()).offset(shift).toShortString(),Math.floor(clearance*100)/100,module.values().stream().filter(RailPW::bracket).findFirst().map(s->(double)((AbstractRotatableBlock)s.getBlock()).getYRotation(s)).orElse(0.0)));
        }
        for(var e:module.entrySet())plan.putRigidBlock(e.getKey().offset(shift),e.getValue());
        result.replaceAll((sourcePos,target)->target==null?null:target.offset(shift));
        return result;
    }
    private static Segment reverseJoint(Segment prior,boolean onTop) {
        var state=prior.state();int part=!onTop&&Math.abs(AbstractRotatableBlock.signedRotationIndex(state))==1?2:1;
        if(state.getValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT)!=part)return null;
        var reverse=state.setValue(AbstractRotatableBlock.FACING,state.getValue(AbstractRotatableBlock.FACING).getOpposite())
            .setValue(PowerLineBracketBlock.CONNECTION_TYPE,onTop?PowerLineBracketBlock.EConnectionType.ON_POST:PowerLineBracketBlock.EConnectionType.AT_POST);
        var block=(AbstractRotatableBlock)state.getBlock();var before=block.getOffset(state);var after=block.getOffset(reverse);
        // Phase 2 reverses its half-cell model offset. Move the cap's block cell by
        // the resulting whole-cell delta so its rod stays on the original beam axis.
        int dx=Math.round(before.x-after.x),dz=Math.round(before.y-after.y);
        return new Segment(prior.pos().offset(dx,0,dz),reverse);
    }
    private static BlockState withPostType(BlockState beam,RailRequest.Seed post,BlockPos postPos,BlockPos beamPos) {
        return beam.setValue(PowerLineBracketBlock.POST_TYPE,((IHorizontalExtensionConnectable)post.state().getBlock()).postConnectionType(null,post.state(),postPos,beam,beamPos));
    }
    private static RailRequest.Seed support(Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed beam) {
        var seed=source.get(beam.pos().offset(RailPW.bracketSupport(beam.state())));
        return seed!=null&&seed.state().getBlock() instanceof IHorizontalExtensionConnectable?seed:null;
    }
    private static RailRequest.Seed foot(Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed support) {
        var foot=support;
        while(true){var below=source.get(foot.pos().below());if(below==null||!RailPWConfig.isPW(below.state())||RailPW.bracket(below.state())||RailStructures.isPWNode(below.state()))return foot;foot=below;}
    }
    private static boolean structural(BlockState state) {
        return state!=null&&!state.isAir()&&!RailPWConfig.isPW(state)&&!RailStructures.isElectrical(state)
            &&!(state.getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock)&&!state.is(net.minecraft.world.level.block.Blocks.STRUCTURE_VOID);
    }
    /** A mast on a continuous template deck must stay on that deck. Isolated
     * pedestal blocks remain part of the movable module. */
    private static boolean fixedFoot(Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed support) {
        var below=source.get(foot(source,support).pos().below());
        if(below==null||!structural(below.state()))return false;
        int connected=0;
        for(var d:List.of(Direction.EAST,Direction.WEST,Direction.NORTH,Direction.SOUTH)) {
            var neighbor=source.get(below.pos().relative(d));if(neighbor!=null&&structural(neighbor.state()))connected++;
        }
        return connected>=2;
    }
    private static boolean inBounds(BlockPos delta,double yaw){
        return delta.getY()==0&&Math.abs(delta.getX()*Math.cos(yaw)-delta.getZ()*Math.sin(yaw))<=1.01
            &&Math.abs(delta.getX()*Math.sin(yaw)+delta.getZ()*Math.cos(yaw))<=4.01;
    }
    private static boolean fitsFoot(RailPlan plan,Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed support,BlockPos target,Function<RailRequest.Seed,BlockPos> raw,double yaw,double angle,boolean tune) {
        var delta=target.subtract(raw.apply(support));
        // At most one lateral voxel of rounding; allow the small longitudinal
        // stagger required by P&W's quantized native transverse beam direction.
        if(!inBounds(delta,yaw))return false;
        var foot=foot(source,support);var base=raw.apply(foot).offset(delta);
        boolean embedded=true;
        for(int y=foot.y();y<=support.y();y++) {
            var seed=source.get(new BlockPos(support.x(),y,support.z()));if(seed==null)continue;
            var pos=raw.apply(seed).offset(delta);var existing=plan.blocks.get(pos);
            if(embedded&&y<support.y()&&foundation(plan,pos)){base=pos.above();continue;}
            embedded=false;
            if(existing!=null&&!existing.isAir()&&!RailPlan.ordinary(existing))return false;
        }
        if(!structural(plan.blocks.get(base.below())))return false;
        if(tune&&!deckClearance(plan,base,RailPW.rotate(foot.state(),yaw+angle),plan.placement().bridge().setback()))return false;
        return true;
    }
    private static boolean deckClearance(RailPlan plan, BlockPos base, BlockState post, double margin) {
        var view=net.minecraft.world.level.EmptyBlockGetter.INSTANCE;
        var shape=post.getShape(view,base);
        if(shape.isEmpty())return false;
        boolean touches=false;
        for(var box:shape.toAabbs()){
            if(box.minY>1e-5)continue;touches=true;
            int x0=(int)Math.floor(box.minX-margin+1e-8), x1=(int)Math.floor(box.maxX+margin-1e-8);
            int z0=(int)Math.floor(box.minZ-margin+1e-8), z1=(int)Math.floor(box.maxZ+margin-1e-8);
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
                var below=base.offset(x,-1,z);var deck=plan.blocks.get(below);
                if(!structural(deck)||!deck.isFaceSturdy(view,below,Direction.UP))return false;
            }
        }
        return touches;
    }
    private static double moveCost(BlockPos target,BlockPos origin,double yaw,RailPlacement.Bridge tuning){
        double dx=target.getX()-origin.getX(),dz=target.getZ()-origin.getZ();
        return Math.pow(dx*Math.sin(yaw)+dz*Math.cos(yaw)-tuning.along(),2)+Math.pow(dx*Math.cos(yaw)-dz*Math.sin(yaw)-tuning.lateral(),2);
    }
    private static BlockPos fitRoot(RailPlan plan,Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed root,RailRequest.Seed support,
                                   RailRequest.Seed farRoot,RailRequest.Seed farSupport,List<RailRequest.Seed> chain,Function<RailRequest.Seed,BlockPos> raw,double yaw,double angle,boolean tune) {
        var origin=raw.apply(support);var end=farSupport==null?null:raw.apply(farSupport);
        double length=Math.sqrt(root.pos().distSqr(chain.getLast().pos())),best=Double.POSITIVE_INFINITY;BlockPos chosen=null;
        var state=RailPW.rotate(root.state(),yaw+angle);
        if(state.getValue(PowerLineBracketBlock.CONNECTION_TYPE)==PowerLineBracketBlock.EConnectionType.AT_POST)
            state=state.setValue(AbstractRotatedConnectableBlock.MULTIPART_SEGMENT,Math.abs(AbstractRotatableBlock.signedRotationIndex(state))==1?2:1);
        boolean farFixed=farSupport!=null&&fixedFoot(source,farSupport);
        boolean top=farRoot!=null&&farRoot.state().getValue(PowerLineBracketBlock.CONNECTION_TYPE)==PowerLineBracketBlock.EConnectionType.ON_POST;
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++) {
            var candidate=origin.offset(x,0,z);if(tune&&plan.placement().bridge().lockLeft()&&!candidate.equals(origin))continue;
            if(!fitsFoot(plan,source,support,candidate,raw,yaw,angle,tune))continue;
            double cost=tune?moveCost(candidate,origin,yaw,plan.placement().bridge()):candidate.distSqr(origin);
            if(farFixed) {
                double farCost=Double.POSITIVE_INFINITY;var current=new Segment(candidate.subtract(RailPW.bracketSupport(state)),state);
                for(int i=0;i<=Math.ceil(length*2)+9;i++) {
                    var cap=reverseJoint(current,top);
                    if(i>0&&cap!=null) {
                        var target=cap.pos().offset(RailPW.bracketSupport(cap.state()));
                        if(fitsFoot(plan,source,farSupport,target,raw,yaw,angle,tune))farCost=Math.min(farCost,tune?moveCost(target,end,yaw,plan.placement().bridge()):target.distSqr(end));
                    }
                    current=next(current);
                }
                cost+=farCost;
            }
            if(cost<best){best=cost;chosen=candidate;}
        }
        return chosen==null?origin:chosen;
    }
    private static boolean footClashes(RailPlan plan,Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed support,Function<RailRequest.Seed,BlockPos> position,double yaw) {
        var foot=support;
        while(true){var below=source.get(foot.pos().below());if(below==null||!RailPWConfig.isPW(below.state()))break;foot=below;}
        var target=position.apply(foot);var inward=target.relative(outward(source,support,yaw).getOpposite());
        // Include the inner neighbour and its step below: a rotated lattice mast can
        // overhang its voxel and otherwise sit on the ballast edge in diagonal spans.
        for(var pos:List.of(target,inward,inward.below(),inward.above())) {
            if(plan.earthworkBlocks.contains(pos))continue;
            var state=plan.blocks.get(pos);
            if(state!=null&&!state.isAir()&&!RailPWConfig.isPW(state)&&!RailStructures.isElectrical(state))return true;
        }
        return false;
    }
    private static Direction outward(Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed support,double yaw) {
        double center=source.values().stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).mapToDouble(RailRequest.Seed::x).average()
            .orElseGet(()->source.values().stream().filter(s->s.state().getBlock() instanceof IHorizontalExtensionConnectable).mapToDouble(RailRequest.Seed::x).average().orElse(support.x()));
        double sign=support.x()<center?-1:1,x=sign*Math.cos(yaw),z=-sign*Math.sin(yaw);
        return Math.abs(x)>=Math.abs(z)?(x>=0?Direction.EAST:Direction.WEST):(z>=0?Direction.SOUTH:Direction.NORTH);
    }
    private static void moveSupportColumn(RailPlan plan,Map<BlockPos,RailRequest.Seed> source,RailRequest.Seed support,BlockPos target,
                                          Function<RailRequest.Seed,BlockPos> position,Map<BlockPos,BlockPos> moved,java.util.function.ToDoubleFunction<RailRequest.Seed> yawAt,Map<BlockPos,BlockState> module) {
        var delta=target.subtract(position.apply(support));
        var column=new ArrayList<RailRequest.Seed>();
        for(int direction:new int[]{-1,1})for(int y=support.y()+(direction==1?1:0);;y+=direction) {
            var seed=source.get(new BlockPos(support.x(),y,support.z()));
            if(seed==null||!RailPWConfig.isPW(seed.state())||RailPW.bracket(seed.state())||RailStructures.isPWNode(seed.state()))break;
            column.add(seed);
        }
        int keepFrom=support.y();
        for(var seed:source.values())if(RailPW.bracket(seed.state())||RailStructures.isPWNode(seed.state())) {
            var parent=seed.pos().offset(RailPW.bracket(seed.state())?RailPW.bracketSupport(seed.state()):RailPW.supportOffset(seed.state()));
            if(parent.getX()==support.x()&&parent.getZ()==support.z())keepFrom=Math.min(keepFrom,parent.getY());
        }
        int cut=buriedThrough(plan,column,seed->position.apply(seed).offset(delta));
        if(cut>=keepFrom)cut=-1;
        // Move the connected upright as a whole; do not bend individual beam segments or
        // move the continuous trackbed at the foot of the mast.
        int fixedBottom=fixedFoot(source,support)?foot(source,support).y():Integer.MIN_VALUE;
        for(int direction:new int[]{-1,1})for(int y=support.y()+(direction==1?1:0);;y+=direction) {
            if(y<fixedBottom)break;
            var seed=source.get(new BlockPos(support.x(),y,support.z()));if(seed==null)break;
            if(seed.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock)break;
            if(!RailPWConfig.isPW(seed.state())&&Arrays.stream(new Direction[]{Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST})
                .filter(d->source.containsKey(seed.pos().relative(d))).count()>=2)break;
            var old=position.apply(seed);var destination=old.offset(delta);moved.put(seed.pos(),destination);
            if(seed.y()<=cut&&column.contains(seed)) {
                moved.put(seed.pos(),null);
                // Preserve the slope and omit buried mast sections. Do not move
                // the upper mast, beam or electrical equipment vertically.
                continue;
            }
            if(!RailPW.bracket(seed.state())&&!RailStructures.isPWNode(seed.state())) {
                var rotated=RailPW.rotate(seed.state(),yawAt.applyAsDouble(seed));
                if(rotated.equals(plan.blocks.get(old)))plan.blocks.remove(old);
                module.put(destination,rotated);
            }
        }
    }
}
