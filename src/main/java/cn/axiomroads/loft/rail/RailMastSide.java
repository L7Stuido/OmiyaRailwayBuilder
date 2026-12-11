package cn.axiomroads.loft.rail;

import com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock;
import com.simibubi.create.content.trains.track.ITrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Rotation;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

final class RailMastSide {
    record Layout(RailTemplate template,int padding,List<RailRequest.Seed> covered){
        Layout(RailTemplate template,int padding){this(template,padding,List.of());}
    }
    static Layout orient(RailTemplate source,RailPlacement.Side side,boolean separate){
        return orient(source,side,separate,false);
    }
    static RailTemplate reversed(RailTemplate source){
        return orient(source,RailPlacement.Side.TEMPLATE,true,true).template();
    }
    private static Layout orient(RailTemplate source,RailPlacement.Side side,boolean separate,boolean reverse){
        if(!reverse&&side==RailPlacement.Side.TEMPLATE)return new Layout(source,0);
        var parts=new HashSet<BlockPos>();
        var cells=new HashMap<BlockPos,RailRequest.Seed>();
        var supports=new HashSet<BlockPos>();
        var contacts=new ArrayList<Double>();
        for(var seed:source.seeds()){
            var state=seed.state();cells.put(seed.pos(),seed);
            if(RailPWConfig.isPW(state)||RailStructures.isPole(state)||RailStructures.isElectrical(state)||RailTemplate.isStrut(state.getBlock()))parts.add(seed.pos());
            if(RailStructures.isPole(state)||RailPWConfig.isPW(state)&&RailPW.isMast(state))supports.add(seed.pos());
            if(RailPWConfig.isCantilever(state)){
                supports.add(seed.pos().offset(RailPW.supportOffset(state)));
                for(var port:RailPW.ports(state,RailPW.config(source,seed)))contacts.add(seed.x()+port.contact().x-.5);
            }
            if(state.getBlock() instanceof CatenaryHolderBlock)contacts.add((double)seed.x());
        }
        if(parts.isEmpty())return new Layout(source,0);
        require(separate||source.singleTrack(),"选择网架侧别需要单线模板");
        double axis=separate?contacts.stream().mapToDouble(Double::doubleValue).average().orElseThrow(()->new IllegalArgumentException("网架缺少接触线挂点"))
            :RailTerrain.center(source)+source.pivot();
        // Carry a freestanding solid mast supporting a native arm, stopping at the deck.
        for(var at:supports){
            var root=cells.get(at);
            if(root==null||parts.contains(at))continue;
            for(var pos=at;cells.containsKey(pos)&&cells.get(pos).state().is(root.state().getBlock());pos=pos.below()){
                boolean deck=false;
                for(var d:Direction.Plane.HORIZONTAL){var neighbor=cells.get(pos.relative(d));if(neighbor!=null&&neighbor.state().is(root.state().getBlock())){deck=true;break;}}
                if(deck)break;
                parts.add(pos);
            }
        }
        if(supports.isEmpty()&&separate){
            int low=source.seeds().stream().mapToInt(RailRequest.Seed::y).min().orElseThrow();
            for(var s:source.seeds())if(s.y()==low)supports.add(s.pos());
        }
        boolean left=supports.stream().anyMatch(p->p.getX()>axis+.01);
        boolean right=supports.stream().anyMatch(p->p.getX()<axis-.01);
        require(reverse||!(left&&right),"双侧门架请使用「按模板」");
        require(reverse||left||right,"未识别到单侧柱位，请使用「按模板」");
        // In Minecraft, facing +Z places +X on the player’s left.
        if(!reverse&&left==(side==RailPlacement.Side.LEFT))return new Layout(source,0);
        if(separate)parts.addAll(cells.keySet());
        int xSum=separate?source.width()-1:(int)Math.round(2*axis);
        var zRange=parts.stream().mapToInt(BlockPos::getZ).summaryStatistics();
        int zSum=zRange.getMin()+zRange.getMax();
        int pad=0;
        for(var pos:parts){int x=xSum-pos.getX();pad=Math.max(pad,Math.max(-x,x-source.width()+1));}
        final int padding=pad;
        java.util.function.Function<BlockPos,BlockPos> moved=pos->new BlockPos(xSum-pos.getX()+padding,pos.getY(),zSum-pos.getZ());
        var buried=new HashSet<BlockPos>();
        for(var pos:parts){
            var seed=cells.get(pos);if(!RailPWConfig.isPW(seed.state())||!RailPW.isMast(seed.state())||parts.contains(pos.below()))continue;
            for(var at=pos;parts.contains(at);at=at.above()){
                var member=cells.get(at);if(!RailPWConfig.isPW(member.state())||!RailPW.isMast(member.state()))break;
                var dest=moved.apply(at).offset(-padding,0,0);var civil=cells.get(dest);
                if(civil==null||parts.contains(dest)||civil.state().hasBlockEntity()||civil.state().getBlock() instanceof ITrackBlock
                    ||!civil.state().isFaceSturdy(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,dest,Direction.UP))break;
                buried.add(at);
            }
        }
        for(var pos:parts){
            var s=cells.get(pos).state();
            if(!RailPWConfig.isPW(s)||!RailPW.bracket(s)&&!RailPW.connector(s))continue;
            var parent=pos.offset(RailPW.bracket(s)?RailPW.bracketSupport(s):RailPW.supportOffset(s));
            if(buried.contains(parent))buried.removeIf(p->p.getX()==parent.getX()&&p.getZ()==parent.getZ());
        }
        var pwTargets=new HashSet<BlockPos>();
        for(var pos:parts)if(!buried.contains(pos)&&RailPWConfig.isPW(cells.get(pos).state()))pwTargets.add(moved.apply(pos));
        var seeds=new ArrayList<RailRequest.Seed>();var covered=new ArrayList<RailRequest.Seed>();
        for(var seed:source.seeds()){
            if(buried.contains(seed.pos()))continue;
            boolean turn=parts.contains(seed.pos());var state=seed.state();
            var target=turn?moved.apply(seed.pos()):seed.pos().offset(padding,0,0);
            if(turn)state=RailPWConfig.isPW(state)?RailPW.halfTurn(state):state.rotate(Rotation.CLOCKWISE_180);
            var transformed=new RailRequest.Seed(target.getX(),target.getY(),target.getZ(),state,seed.offsetX(),seed.offsetY());
            if(!turn&&RailPlan.ordinary(state)&&pwTargets.contains(target))covered.add(transformed);
            else seeds.add(transformed);
        }
        var edges=source.struts().stream().map(s->new RailTemplate.Strut(moved.apply(s.from()),moved.apply(s.to()))).toList();
        var configs=new HashMap<BlockPos,CompoundTag>();source.pawData().forEach((k,v)->configs.put(moved.apply(k),v));
        return new Layout(new RailTemplate(source.name(),seeds,source.width()+2*padding,source.depth(),edges,configs,source.height(),source.pivot()+padding,source.referenceRailY()),padding,List.copyOf(covered));
    }
}
