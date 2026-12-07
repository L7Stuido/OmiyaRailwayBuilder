package cn.axiomroads.loft.rail;

import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** One native block per cell. Keep the physical frame in place when its native hosts
 * must move to preserve a building, and move each endpoint of the native graph with its host. */
final class RailPWHosts {
    private static boolean occupied(ServerPlayer player,BlockPos pos){
        if(player==null)return false;
        var level=player.serverLevel();
        var state=level.getBlockState(pos);
        return !state.isAir()&&(!state.canBeReplaced()||state.hasBlockEntity());
    }
    static void resolve(RailPlan p,ServerPlayer player){
        resolve(p,player,Set.of());
    }
    static void resolve(RailPlan p,ServerPlayer player,Set<BlockPos> reserved){
        var hosts=new LinkedHashSet<BlockPos>();
        p.blocks.forEach((pos,state)->{if(RailPWConfig.isPW(state))hosts.add(pos);});
        var collisions=new LinkedHashSet<BlockPos>(p.coveredBlocks.keySet());
        for(var pos:hosts)if(reserved.contains(pos))collisions.add(pos);
        if(player!=null)for(var pos:hosts){
            RailServer.checkPosition(player,pos);
            var state=player.serverLevel().getBlockState(pos);
            if((p.junctionBuild()||!RailPWConfig.isPW(state))&&occupied(player,pos))collisions.add(pos);
        }
        if(collisions.isEmpty())return;
        var links=new HashMap<BlockPos,List<BlockPos>>();
        for(var pos:hosts){
            var state=p.blocks.get(pos);
            var parent=RailPW.bracket(state)?pos.offset(RailPW.bracketSupport(state))
                :RailPW.connector(state)?pos.offset(RailPW.supportOffset(state)):pos.below();
            link(hosts,links,pos,parent);
            // Opposed bracket halves meet at their tips, in addition to their directed supports.
            if(RailPW.bracket(state))for(var nearby:BlockPos.betweenClosed(pos.offset(-1,0,-1),pos.offset(1,0,1))){
                var neighbor=p.blocks.get(nearby);
                if(!pos.equals(nearby)&&neighbor!=null&&RailPW.bracket(neighbor))link(hosts,links,pos,nearby.immutable());
            }
        }
        var moves=new HashMap<BlockPos,BlockPos>();
        while(!collisions.isEmpty()){
            var group=new LinkedHashSet<BlockPos>();var todo=new ArrayDeque<BlockPos>();
            todo.add(collisions.iterator().next());
            while(!todo.isEmpty()){
                var pos=todo.remove();if(!group.add(pos))continue;
                todo.addAll(links.getOrDefault(pos,List.of()));
            }
            collisions.removeAll(group);
            var shift=RailPlan.REPAIR_OFFSETS.stream().filter(d->!d.equals(BlockPos.ZERO))
                .filter(d->available(p,player,group,d,reserved)).findFirst().orElse(null);
            String reason="附近没有能容纳整组 P&W 原生连接的空闲承载格："+group.iterator().next().toShortString();
            if(shift==null){if(player!=null)throw new IllegalArgumentException(reason);p.issue(group.iterator().next(),reason);continue;}
            move(p,group,shift,moves);
        }
        p.pwWires.replaceAll(w->new RailPlan.PWWire(moves.getOrDefault(w.from(),w.from()),moves.getOrDefault(w.to(),w.to()),w.port(),w.toPort()));
        p.tailPorts.replaceAll((run,v)->{
            var pos=moves.get(v.pos());
            return pos==null? v:new RailSeam.Port(run,pos,v.state(),v.config(),v.distance(),v.sequence(),p.poses.get(pos));
        });
        require(p.blocks.size()<=RailPlan.BLOCK_LIMIT,"放置规模超限，请分段施工");
    }
    private static void link(Set<BlockPos> hosts,Map<BlockPos,List<BlockPos>> links,BlockPos a,BlockPos b){
        if(!hosts.contains(b))return;
        links.computeIfAbsent(a,k->new ArrayList<>()).add(b);
        links.computeIfAbsent(b,k->new ArrayList<>()).add(a);
    }
    private static boolean available(RailPlan p,ServerPlayer player,Set<BlockPos> group,BlockPos shift,Set<BlockPos> reserved){
        for(var pos:group){
            var state=p.blocks.get(pos);if(!(state.getBlock() instanceof RailPoseStore.Rotatable))return false;
            var target=pos.offset(shift);var planned=p.blocks.get(target);
            if(reserved.contains(target)||p.coveredBlocks.containsKey(target)||p.fakeTracks.contains(target)||p.strutFootprint.contains(target)
                ||planned!=null&&!planned.isAir()&&!group.contains(target))return false;
            if(player!=null){
                var level=player.serverLevel();
                if(level.isOutsideBuildHeight(target)||!level.hasChunkAt(target)||!level.getWorldBorder().isWithinBounds(target)||!level.mayInteract(player,target)
                    ||player.position().distanceToSqr(target.getCenter())>4608.0*4608||occupied(player,target))return false;
            }
            if(RailPW.connector(state)){
                var parent=pos.offset(RailPW.supportOffset(state));
                if(!group.contains(parent)){
                    var support=parent.offset(shift);
                    var next=group.contains(support)?p.coveredBlocks.get(support):p.blocks.get(support);
                    if(next==null&&player!=null)next=player.serverLevel().getBlockState(support);
                    if(next==null)return false;
                    if(!next.equals(p.blocks.get(parent))){
                        var face=Direction.getNearest(-RailPW.supportOffset(state).getX(),-RailPW.supportOffset(state).getY(),-RailPW.supportOffset(state).getZ());
                        if(!RailPlan.ordinary(next)||!next.isFaceSturdy(EmptyBlockGetter.INSTANCE,support,face))return false;
                        if(RailPW.cantilever(state)&&!sameMount(next,p.blocks.get(parent)))return false;
                    }
                }
            }
        }
        return true;
    }
    private static boolean sameMount(BlockState a,BlockState b){
        return de.mrjulsen.paw.registry.ModBlocks.getFirstCantileverConnectionTagForState(a)==de.mrjulsen.paw.registry.ModBlocks.getFirstCantileverConnectionTagForState(b)
            &&de.mrjulsen.paw.block.property.ECantileverMastConnection.getFirstForState(a)==de.mrjulsen.paw.block.property.ECantileverMastConnection.getFirstForState(b);
    }
    private static void move(RailPlan p,Set<BlockPos> group,BlockPos shift,Map<BlockPos,BlockPos> moves){
        var states=new LinkedHashMap<BlockPos,BlockState>();var poses=new HashMap<BlockPos,RailPose>();
        var nodes=new HashMap<BlockPos,RailPlan.PWNode>();
        for(var pos:group){
            var state=p.blocks.remove(pos);states.put(pos,state);
            var civil=p.coveredBlocks.remove(pos);if(civil!=null)p.blocks.put(pos,civil);
            var pose=p.poses.remove(pos);
            if(pose!=null)for(var cell:RailPoseSpace.cells(pos,pose.shape(state.getShape(EmptyBlockGetter.INSTANCE,pos)))){
                var owners=p.posedCells.get(cell);
                if(owners!=null){owners.remove(pos);if(owners.isEmpty())p.posedCells.remove(cell);}
            }
            poses.put(pos,pose==null?new RailPose(0,0,0):pose);
            var node=p.pwNodes.remove(pos);if(node!=null)nodes.put(pos,node);
        }
        for(var pos:group){
            var target=pos.offset(shift);moves.put(pos,target);var state=states.get(pos);p.blocks.put(target,state);
            var prior=poses.get(pos);var pose=new RailPose(prior.dx()-shift.getX(),prior.dy()-shift.getY(),prior.dz()-shift.getZ(),prior.radians());
            p.poses.put(target,pose);
            for(var cell:RailPoseSpace.cells(target,pose.shape(state.getShape(EmptyBlockGetter.INSTANCE,target))))
                p.posedCells.computeIfAbsent(cell,k->new HashSet<>()).add(target);
            var node=nodes.get(pos);
            if(node!=null)p.pwNodes.put(target,new RailPlan.PWNode(node.config(),pose.ports(RailPW.ports(state,node.config())),node.catenary()));
        }
    }
}
