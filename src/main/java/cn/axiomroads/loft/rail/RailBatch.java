package cn.axiomroads.loft.rail;

import net.minecraft.core.BlockPos;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Resolve draft junctions against the selected main lines before any world writes. */
final class RailBatch {
    static final int LIMIT=8;
    private static boolean sharedBed(RailPlan a,RailPlan b,BlockPos pos){
        var state=a.blocks.get(pos);
        return state!=null&&state.equals(b.blocks.get(pos))&&RailPlan.ordinary(state)&&!state.hasBlockEntity()
            &&!RailPWConfig.isPW(state)&&!RailStructures.isPole(state)
            &&!a.fakeTracks.contains(pos)&&!b.fakeTracks.contains(pos)&&!a.strutFootprint.contains(pos)&&!b.strutFootprint.contains(pos)
            &&Objects.equals(a.pavingMaterials.get(pos),b.pavingMaterials.get(pos));
    }
    static RailPlan compile(List<RailRequest> requests){
        require(requests.size()>=2&&requests.size()<=LIMIT,"合并施工请选择 2～8 条路径");
        var occupied=new HashSet<BlockPos>();RailPlan combined=null;
        var remaining=new LinkedHashMap<RailPlan,RailRequest>();
        long plannedBlocks=0;
        for(var r:requests){
            require(!r.placement().route().active()&&!r.vegetation().enabled()&&(!r.anchors().any()||
                r.anchors().end()==null&&r.anchors().start().junction()),"末端续建、既有线补网和整树清理需单独施工");
            var plan=new RailPlan(r);plan.validatePlacement();remaining.put(plan,r);
            plannedBlocks+=plan.blocks.size();require(plannedBlocks<=RailPlan.BLOCK_LIMIT,"多路径工程方块规模超限");
        }
        var available=new HashMap<BlockPos,RailAnchors.Anchor>();
        var used=new HashSet<BlockPos>();
        while(!remaining.isEmpty()){
            var p=remaining.keySet().stream().filter(plan->plan.anchors().start()==null||available.containsKey(plan.anchors().start().pos()))
                .findFirst().orElseThrow(()->new IllegalArgumentException("未找到支线所接的草稿节点，请一同选择主线；主线改线后请重新选择分岔点"));
            var request=remaining.remove(p);
            var anchor=p.anchors().start();
            if(anchor!=null){
                var parent=available.get(anchor.pos());
                boolean forward=parent.tangent().dot(anchor.tangent())>0;
                require(parent.center().distance(anchor.center())<1e-6&&parent.normal().distance(anchor.normal())<1e-6&&parent.state().equals(anchor.state())
                    &&parent.tangent().mul(forward?1:-1).distance(anchor.tangent())<1e-6
                    &&Objects.equals(forward?parent.incoming():parent.through(),anchor.incoming())
                    &&Objects.equals(forward?parent.through():parent.incoming(),anchor.through()),"主线节点或方向已改变，请重新绘制分岔");
                require(used.add(anchor.pos()),"同一节点只能生成一组单开道岔");
                for(var pos:p.nodes.keySet())require(pos.equals(anchor.pos())||!combined.nodes.containsKey(pos),"支线与另一实体轨道节点重合，请调整岔后走向");
                if(!p.pwNodes.isEmpty()||p.blocks.values().stream().anyMatch(RailPWConfig::isPW)){
                    RailPWHosts.resolve(p,null,occupied);p.validatePlacement();
                }
                if(combined.blocks.values().stream().anyMatch(RailPWConfig::isPW)){
                    var devices=new HashSet<>(p.nodes.keySet());devices.addAll(p.electricalNodes.keySet());devices.addAll(p.strutFootprint);
                    var existing=combined.blocks;
                    if(devices.stream().anyMatch(pos->existing.containsKey(pos)&&RailPWConfig.isPW(existing.get(pos)))){
                        devices.addAll(p.blocks.keySet());devices.addAll(p.fakeTracks);
                        RailPWHosts.resolve(combined,null,devices);combined.validatePlacement();
                        occupied.addAll(combined.blocks.keySet());
                    }
                }
                combined.batchJunctions.add(anchor.pos());
            }
            available.putAll(p.plannedJunctions());
            var footprint=new HashSet<>(p.blocks.keySet());footprint.addAll(p.strutFootprint);footprint.addAll(p.fakeTracks);
            for(var pos:footprint)if(!occupied.add(pos)&&anchor==null&&!sharedBed(combined,p,pos))throw new IllegalArgumentException("独立路径占地相交："+pos.toShortString()+"；请从主线草稿节点绘制支线");
            require(occupied.size()<=RailPlan.BLOCK_LIMIT,"多路径工程总占地超限");
            var record=RailRouteHistory.entry(p,request,false);
            if(combined==null){combined=p;combined.batchRoutes.add(record);combined.batchRoots.add(p.curves.getFirst().bePositions.getFirst());continue;}
            combined.batchRoutes.add(record);
            combined.batchRoots.add(p.curves.getFirst().bePositions.getFirst());
            for(var e:p.blocks.entrySet()){
                var pos=e.getKey();var incoming=e.getValue();var prior=combined.blocks.get(pos);
                if(prior!=null&&!prior.isAir()&&(incoming.isAir()||RailPlan.ordinary(incoming)||combined.nodes.containsKey(pos)))continue;
                combined.blocks.put(pos,incoming);
                var material=p.pavingMaterials.get(pos);
                if(material==null)combined.pavingMaterials.remove(pos);else combined.pavingMaterials.put(pos,material);
            }
            p.nodes.forEach(combined.nodes::putIfAbsent);combined.curves.addAll(p.curves);
            combined.terminals.addAll(p.terminals);combined.fakeTracks.addAll(p.fakeTracks);
            combined.electricalNodes.putAll(p.electricalNodes);combined.holders.addAll(p.holders);combined.concretePoles.addAll(p.concretePoles);
            var catenary=new HashSet<>(combined.wires);
            for(var w:p.wires)if(!catenary.contains(new RailPlan.Wire(w.to(),w.from()))&&catenary.add(w))combined.wires.add(w);
            var terminals=new HashSet<>(combined.terminalWires);
            for(var w:p.terminalWires)if(!terminals.contains(new RailPlan.TerminalWire(w.to(),w.toId(),w.from(),w.fromId()))&&terminals.add(w))combined.terminalWires.add(w);
            combined.struts.addAll(p.struts);combined.strutNodes.addAll(p.strutNodes);combined.strutFootprint.addAll(p.strutFootprint);
            combined.poses.putAll(p.poses);
            for(var e:p.posedCells.entrySet())combined.posedCells.computeIfAbsent(e.getKey(),k->new HashSet<>()).addAll(e.getValue());
            combined.pwNodes.putAll(p.pwNodes);combined.pwWires.addAll(p.pwWires);
            combined.adjustedFrames+=p.adjustedFrames;combined.rotatedFrames+=p.rotatedFrames;
            combined.unsupportedFrames+=p.unsupportedFrames;combined.shortSetbackFrames+=p.shortSetbackFrames;
            combined.totalLength+=p.path.length();combined.routeCount++;
            require(combined.curves.size()<=4096&&combined.nodes.size()<=4096&&combined.fakeTracks.size()<=131072&&combined.pwNodes.size()<=8192&&combined.electricalNodes.size()<=8192,"工程总节点数量超限，请减少所选路径");
        }
        return combined;
    }
}
