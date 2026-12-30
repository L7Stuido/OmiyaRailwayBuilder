package cn.axiomroads.loft.rail;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;

/** Editable route geometry scoped to the player and dimension. World snapshots live in undo history. */
final class RailRouteHistory extends SavedData {
    private final CompoundTag owners;
    private RailRouteHistory(CompoundTag tag){owners=tag;}
    private static final Factory<RailRouteHistory> FACTORY=new Factory<>(()->new RailRouteHistory(new CompoundTag()),
        (tag,registries)->new RailRouteHistory(tag.getCompound("Owners")),null);
    static RailRouteHistory get(ServerPlayer player){
        return player.serverLevel().getDataStorage().computeIfAbsent(FACTORY,"axiom_connected_loft_routes");
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider registries){tag.put("Owners",owners);return tag;}
    static CompoundTag entry(RailPlan plan,RailRequest r,boolean adaptive){
        var draft=new CompoundTag();var points=new ListTag();
        for(var p:r.controls()){
            var tag=new CompoundTag();var pos=BlockPos.containing(RailPlan.vec(p));
            tag.putInt("X",pos.getX());tag.putInt("Y",pos.getY());tag.putInt("Z",pos.getZ());points.add(tag);
        }
        if(r.base().pivot()!=(r.base().width()-1)/2)draft.putBoolean("RailTrackAxis",true);
        draft.put("PathPoints",points);draft.put("RailAlignment",RailAlignmentIO.save(r.alignment()));
        draft.put("RailAnchors",r.anchors().save());draft.put("RailBridgeFine",new RailPlacement(RailExistingRoute.EMPTY,r.placement().bridge(),r.placement().side()).save());
        if(!r.placement().group().equals(RailSpanGroup.EMPTY))draft.put("RailSpanGroup",r.placement().group().save());
        if(r.placement().route().active())draft.put("RailExisting",r.placement().route().save());
        if(r.pavingExisting())draft.putBoolean("RailExistingBed",true);
        draft.putFloat("RailGrade",(float)r.grade());draft.putFloat("RailCant",(float)r.cant());
        draft.putBoolean("RailOverrideGrade",r.overrideGrade());draft.putBoolean("RailSnap",r.snap());
        draft.putBoolean("RailWires",r.wires());draft.putBoolean("RailRepair",r.repair());draft.putBoolean("RailTunnel",r.tunnel());
        draft.putBoolean("RailTerrainAdaptive",adaptive);draft.putBoolean("RailSeparatePoles",r.separatePoles());
        draft.putFloat("RailSpan",(float)r.span());draft.putInt("RailPoleHeight",r.poleHeight());
        draft.putBoolean("RailClearVegetation",r.vegetation().enabled());draft.putInt("RailVegetationMargin",r.vegetation().margin());draft.putInt("RailVegetationAbove",r.vegetation().above());
        draft.putBoolean("RailPaving",r.paving().enabled());draft.putInt("RailPavingWidth",r.paving().sideWidth());
        draft.put("RailPavingCenter",NbtUtils.writeBlockState(r.paving().center()));draft.put("RailPavingLeft",NbtUtils.writeBlockState(r.paving().left()));draft.put("RailPavingRight",NbtUtils.writeBlockState(r.paving().right()));
        var entry=new CompoundTag();entry.put("Draft",draft);entry.putDouble("Length",plan.path.length());
        if(r.base().singleTrack()){
            var degree=new HashMap<BlockPos,Integer>();for(var curve:plan.curves)for(var p:curve.bePositions)degree.merge(p,1,Integer::sum);
            entry.putLongArray("Nodes",degree.entrySet().stream().filter(e->e.getValue()==2).mapToLong(e->e.getKey().asLong()).toArray());
        }
        return entry;
    }
    void remember(ServerPlayer player,RailPlan plan){
        var owner=player.getStringUUID();var records=owners.getList(owner,Tag.TAG_COMPOUND);
        for(var route:plan.routeRecords()){
            var entry=route.copy();entry.putUUID("Build",plan.editId);entry.putBoolean("Built",true);
            records.add(0,entry);
        }
        while(records.size()>128)records.removeLast();
        owners.put(owner,records);setDirty();
    }
    void built(ServerPlayer p,UUID id,boolean built){
        for(var value:owners.getList(p.getStringUUID(),Tag.TAG_COMPOUND)){
            var entry=(CompoundTag)value;
            if(entry.getUUID("Build").equals(id)){entry.putBoolean("Built",built);setDirty();}
        }
    }
    CompoundTag read(ServerPlayer p,int page){
        var records=owners.getList(p.getStringUUID(),Tag.TAG_COMPOUND);
        if(records.isEmpty())throw new IllegalArgumentException("此维度还没有施工历史，可读取旧版保存的钢笔线路");
        int i=Math.floorMod(page,records.size());var entry=records.getCompound(i).copy();
        entry.putInt("Page",i);entry.putInt("Count",records.size());return entry;
    }
    boolean knownNode(ServerPlayer p,BlockPos pos){
        for(var value:owners.getList(p.getStringUUID(),Tag.TAG_COMPOUND)){
            var entry=(CompoundTag)value;
            if(entry.getBoolean("Built"))for(long packed:entry.getLongArray("Nodes"))if(packed==pos.asLong())return true;
        }
        return false;
    }
}
