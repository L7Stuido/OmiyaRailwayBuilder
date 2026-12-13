package cn.axiomroads.loft.rail;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import java.util.List;
import java.util.function.*;

/** Keep anonymous UI adapters outside a mixin class; callbacks are remapped lambdas. */
public final class RailMapBridge {
    private RailMapBridge() {}
    private static java.lang.ref.WeakReference<net.minecraft.client.multiplayer.ClientLevel> previewLevel=new java.lang.ref.WeakReference<>(null);
    private static RailMapScreen.ReturnView pending;
    static void remember(RailMapScreen.ReturnView state){
        previewLevel=new java.lang.ref.WeakReference<>(Minecraft.getInstance().level);pending=state;
    }
    public static void open(CompoundTag draft,RailClient client,BiConsumer<CompoundTag,Boolean> apply,Runnable refresh,Consumer<CompoundTag> close) {
        var resume=previewLevel.get()==Minecraft.getInstance().level?pending:null;
        var screen=new RailMapScreen(resume==null?draft:resume.draft(),new RailMapScreen.Host(){
            public CompoundTag continueDraft(CompoundTag draft){return client.continueDraft(draft);}
            public CompoundTag branchDraft(CompoundTag draft,net.minecraft.core.BlockPos pos,int turn,cn.axiomroads.loft.core.RailPath.V forward){return client.branchDraft(draft,pos,turn,forward);}
            public CompoundTag branchDraft(CompoundTag draft,RailAnchors.Anchor anchor,int turn){return client.branchDraft(draft,anchor,turn);}
            public void apply(CompoundTag settings,boolean survey){apply.accept(settings,survey);}
            public cn.axiomroads.loft.core.RailPath path(CompoundTag settings){return client.mapPath(settings);}
            public CompoundTag continueRow(CompoundTag draft,List<RailAnchors.Anchor> row,boolean finish){return client.continueRow(draft,row,finish);}
            public CompoundTag overhead(CompoundTag draft,RailExistingRoute route){return client.overheadDraft(draft,route);}
            public void buildCivil(CompoundTag draft,String ids){client.buildSelected(draft,ids,true);}
            public CompoundTag groupOverhead(CompoundTag draft,String ids,RailTrackView tracks){return client.groupOverhead(draft,ids,tracks);}
            public CompoundTag endpointOverhead(CompoundTag draft,List<net.minecraft.core.BlockPos> ends,RailTrackView tracks){return client.endpointOverhead(draft,ends,tracks);}
            public RailMapAxis axis(CompoundTag tag){return client.mapAxis(tag);}
            public RailPlan civilDesign(CompoundTag tag){return client.civilDesign(tag);}
            public List<List<cn.axiomroads.loft.core.RailPath.V>> continuationLines(CompoundTag tag){return client.continuationLines(tag);}
            public CompoundTag designOverheadDraft(CompoundTag draft,String ids){return client.designOverheadDraft(draft,ids);}
            public RailPlan previewOverhead(CompoundTag draft){return client.previewOverhead(draft);}
            public String saveTemplate(String slot,boolean fromBase){return client.mapTemplate(slot,fromBase);}
            public void axiomScene(RailMapScene scene){client.mapScene=scene;com.moulberry.axiom.editor.EditorUI.enable();}
            public void refresh(){refresh.run();}
            public void buildSelected(CompoundTag draft,String ids){client.buildSelected(draft,ids);}
            public void build(){client.paste();}
            public void undo(){client.mapHistory(false);}
            public void redo(){client.mapHistory(true);}
            public String feedback(){return client.mapFeedback();}
            public List<RailTerrain.Segment> segments(){return client.mapSegments();}
            public RailPlan checkedPlan(){return client.mapPlan();}
            public List<RailPlan.Conflict> conflicts(){return client.mapConflicts();}
            public double[] bounds(){return client.mapBounds();}
            public void closed(CompoundTag draft){close.accept(draft);}
        },resume);
        Minecraft.getInstance().setScreen(screen);pending=null;
    }
}
