package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.AxiomLoftRasterizer;
import cn.axiomroads.loft.RoadBlocks;
import cn.axiomroads.loft.rail.RailClient;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import cn.axiomroads.loft.core.LoftOptions;
import com.moulberry.axiom.editor.ImGuiHelper;
import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.ChunkRenderOverrider;
import com.moulberry.axiom.tools.modelling.GizmoList;
import com.moulberry.axiom.tools.path.PathRasterizer;
import com.moulberry.axiom.tools.path.PathTool;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Arrays;

@Mixin(value = PathTool.class, remap = false)
public abstract class PathToolMixin implements cn.axiomroads.loft.rail.RailMapAccess {
    @Shadow @Final private int[] shape;
    @Shadow @Final private ChunkedBlockRegion chunkedBlockRegion;
    @Shadow private GizmoList gizmoList;
    @Shadow private boolean cutout;
    @Shadow private boolean keepExisting;
    @Unique private cn.axiomroads.loft.road.RoadClient acl$network;
    @Unique private boolean acl$roadMode;
    @Shadow @Final private int[] curveType;
    @Shadow private boolean looped;
    @Shadow private boolean recalculate;
    @Shadow private com.moulberry.axiom.gizmo.ExtrudedGizmo extrudedGizmo;
    @Unique private boolean acl$rail;
    @Unique private RailClient acl$railClient;
    @Unique private boolean acl$enabled;
    @Unique private boolean acl$roads;
    @Unique private boolean acl$halves = true;
    @Unique private AxiomLoftRasterizer acl$rasterizer;
    @Unique private String acl$error;
    @Unique private CompoundTag acl$mapDraft,acl$mapOriginal;
    @Unique private Object acl$mapConnection;

    @Override public void acl$openRoads() {
        var mc=net.minecraft.client.Minecraft.getInstance();
        if(mc.level==null||mc.player==null)return;
        if(acl$network==null||!acl$network.valid())acl$network=new cn.axiomroads.loft.road.RoadClient();
        if(cutout){ChunkRenderOverrider.release("Path Tool");cutout=false;}
        acl$rail=false;
        acl$enabled=false;
        acl$roadMode=true;
        extrudedGizmo=null;
        acl$network.clear(chunkedBlockRegion);
        mc.tell(()->{
            if(acl$roadMode)acl$network.open(chunkedBlockRegion,()->keepExisting);
        });
    }
    @Unique private void acl$exitRoads() {
        if(acl$roadMode)acl$network.clear(chunkedBlockRegion);
        acl$roadMode=false;
    }
    @Override public void acl$openMap() {
        acl$exitRoads();
        var mc=net.minecraft.client.Minecraft.getInstance();if(mc.level==null||mc.player==null)return;
        if(acl$mapConnection!=mc.getConnection()){acl$mapConnection=mc.getConnection();acl$mapDraft=null;acl$mapOriginal=null;}
        acl$rail=true;acl$enabled=false;shape[0]=2;extrudedGizmo=null;
        var tag=new CompoundTag();((PathTool)(Object)this).writeSettings(tag);
        tag.remove("PlayerPosX");tag.remove("PlayerPosY");tag.remove("PlayerPosZ");
        tag.putString("RailDimension",mc.level.dimension().location().toString());
        var draft=tag.equals(acl$mapOriginal)&&acl$mapDraft!=null?acl$mapDraft.copy():tag;
        acl$mapOriginal=tag.copy();acl$railClient().mapStart();
        // Queue the screen change outside Axiom's live ImGui frame.
        mc.tell(()->cn.axiomroads.loft.rail.RailMapBridge.open(draft,acl$railClient(),(settings,survey)->{
                ((PathTool)(Object)this).loadSettings(settings);extrudedGizmo=null;
                var loaded=new CompoundTag();((PathTool)(Object)this).writeSettings(loaded);
                if(!cn.axiomroads.loft.rail.RailMapDocument.matchesApplied(settings,loaded))throw new IllegalStateException("二维线路同步校验失败，草稿已保留，请重新应用");
                acl$error=acl$railClient().preview(gizmoList,curveType[0],false,chunkedBlockRegion);recalculate=false;
                if(survey)acl$railClient().mapSurvey();
                var applied=new CompoundTag();((PathTool)(Object)this).writeSettings(applied);applied.remove("PlayerPosX");applied.remove("PlayerPosY");applied.remove("PlayerPosZ");applied.putString("RailDimension",mc.level.dimension().location().toString());acl$mapOriginal=applied;
            },()->{if(acl$railClient().mapNeedsRefresh())acl$error=acl$railClient().preview(gizmoList,curveType[0],false,chunkedBlockRegion);},savedDraft->{acl$mapDraft=savedDraft;recalculate=true;}));
    }

    @Inject(method="reset",at=@At("TAIL"))
    private void acl$clearPathPreview(CallbackInfo ci) {
        acl$exitRoads();
        // Axiom reset clears points/configs/cutout, but leaves the pending extruded point.
        extrudedGizmo=null;
        chunkedBlockRegion.dirtyAll();
        acl$rasterizer=null;acl$error=null;
        if(acl$railClient!=null)acl$railClient.clearPath();
    }

    @Inject(method="displayImguiOptions",at=@At("HEAD"))
    private void acl$clearPathHint(CallbackInfo ci) {
        if(imgui.moulberry92.ImGui.button("二维地图（全屏定线）"))acl$openMap();
        if(imgui.moulberry92.ImGui.button(acl$roadMode&&acl$network.editing()?"返回二维公路图":"公路路网 · 编辑"))acl$openRoads();
        if(acl$roadMode){
            if(acl$network.editing())imgui.moulberry92.ImGui.textWrapped(acl$network.editorLabel());
            if(acl$network.ready()&&imgui.moulberry92.ImGui.button("施工整个路网"))acl$network.paste(chunkedBlockRegion);
            if(imgui.moulberry92.ImGui.button("返回钢笔")){
                acl$exitRoads();
                recalculate=true;
            }
            imgui.moulberry92.ImGui.textWrapped(acl$network.message);
        }
        imgui.moulberry92.ImGui.textWrapped("Alt+D：清除全部钢笔控制点和预览（已施工线路保留）");
    }

    @Redirect(method = "displayImguiOptions", at = @At(value = "INVOKE",
        target = "Lcom/moulberry/axiom/editor/ImGuiHelper;combo(Ljava/lang/String;[I[Ljava/lang/String;)Z"))
    private boolean acl$shapeOption(String label, int[] value, String[] choices) {
        if (value != shape) return ImGuiHelper.combo(label, value, choices);
        String[] extended = Arrays.copyOf(choices, choices.length + 2);
        extended[choices.length] = I18n.get("axiom_connected_loft.shape");
        extended[choices.length+1] = "铁路（Create／RailX＋CEE／P&W）";
        int[] selection = {acl$rail ? choices.length+1 : acl$enabled && shape[0] == 2 ? choices.length : shape[0]};
        boolean changed = ImGuiHelper.combo(label, selection, extended);
        if (changed) {
            acl$exitRoads();
            acl$enabled = selection[0] == choices.length;
            acl$rail = selection[0] == choices.length+1;
            shape[0] = acl$enabled || acl$rail ? 2 : selection[0];
        }
        if(acl$rail) {
            changed |= acl$railClient().options(gizmoList);
            var restored=acl$railClient().takeRestoredSettings();
            if(restored!=null){((PathTool)(Object)this).loadSettings(restored);changed=true;recalculate=true;}
        }
        if (acl$enabled && shape[0] == 2) {
            ImGuiHelper.helpMarker(I18n.get("axiom_connected_loft.note"));
            if(imgui.moulberry92.ImGui.checkbox(I18n.get("axiom_connected_loft.roads"),acl$roads)) {
                acl$roads=!acl$roads; changed=true;
            }
            ImGuiHelper.helpMarker(I18n.get("axiom_connected_loft.roads_help"));
            if(acl$roads && imgui.moulberry92.ImGui.checkbox(I18n.get("axiom_connected_loft.halves"),acl$halves)) {
                acl$halves=!acl$halves; changed=true;
            }
        }
        if (acl$error != null && (acl$enabled || acl$rail)) imgui.moulberry92.ImGui.textWrapped("Connected Loft: " + acl$error);
        return changed;
    }

    @Inject(method = "recalculate", at = @At("HEAD"), cancellable = true)
    private void acl$begin(CallbackInfo ci) {
        acl$rasterizer = null; acl$error = null;
        if(acl$roadMode){
            recalculate=false;
            acl$network.render(chunkedBlockRegion);
            ci.cancel();
            return;
        }
        if(acl$rail) {
            recalculate=false;
            if(cutout){ChunkRenderOverrider.release("Path Tool");cutout=false;}
            acl$error=acl$railClient().preview(gizmoList,curveType[0],looped,chunkedBlockRegion);
            ci.cancel();return;
        }
        if (acl$enabled && shape[0] == 2 && gizmoList.size() < 2) {
            chunkedBlockRegion.clear();
            chunkedBlockRegion.dirtyAll();
            if (cutout) { ChunkRenderOverrider.release("Path Tool"); cutout = false; }
            ci.cancel();
        }
    }

    @Redirect(method = "recalculate", at = @At(value = "INVOKE", target =
        "Lcom/moulberry/axiom/tools/path/PathRasterizer;rasterize(Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;Lcom/moulberry/axiom/mask/MaskElement;Lcom/moulberry/axiom/mask/MaskContext;Lorg/joml/Vector3d;Lorg/joml/Vector3d;IFF)V"))
    private void acl$rasterize(PathRasterizer rasterizer, ChunkedBlockRegion target, MaskElement mask, MaskContext context,
                               Vector3d from, Vector3d to, int index, float partial, float length) {
        if (!acl$enabled || !(rasterizer instanceof PathRasterizer.Custom custom)) {
            rasterizer.rasterize(target, mask, context, from, to, index, partial, length);
            return;
        }
        if (acl$error != null) return;
        try {
            if (acl$rasterizer == null) acl$rasterizer = new AxiomLoftRasterizer(custom,new LoftOptions(true,acl$roads,acl$halves));
            acl$rasterizer.segment(from, to, index, partial, length);
        } catch (IllegalStateException ex) {
            acl$error = ex.getMessage(); acl$rasterizer = null;
        }
    }

    @Redirect(method = "recalculate", at = @At(value = "INVOKE", target =
        "Lcom/moulberry/axiom/tools/path/PathRasterizer;finish(Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;Lcom/moulberry/axiom/mask/MaskElement;Lcom/moulberry/axiom/mask/MaskContext;)V"))
    private void acl$finish(PathRasterizer rasterizer, ChunkedBlockRegion target, MaskElement mask, MaskContext context) {
        if (acl$enabled && rasterizer instanceof PathRasterizer.Custom) {
            try {
                if (acl$rasterizer != null && acl$error == null) acl$rasterizer.finish(target, mask, context);
            } catch (IllegalStateException ex) {
                acl$error=ex.getMessage();
            }
            if(acl$error!=null) { target.clear(); target.dirtyAll(); }
            acl$rasterizer = null;
        } else rasterizer.finish(target, mask, context);
    }

    @Inject(method = "writeSettings", at = @At("TAIL"))
    private void acl$save(CompoundTag tag, CallbackInfo ci) {
        tag.putBoolean("ConnectedLoftRail",acl$rail);
        if(acl$railClient!=null)acl$railClient.save(tag);
        tag.putBoolean("ConnectedLoft", acl$enabled && shape[0] == 2);
        tag.putInt("ConnectedLoftShape", shape[0]);
        tag.putBoolean("ConnectedLoftRoads",acl$roads);
        tag.putBoolean("ConnectedLoftHalves",acl$halves);
    }

    @Inject(method = "loadSettings", at = @At("TAIL"))
    private void acl$load(CompoundTag tag, CallbackInfo ci) {
        acl$exitRoads();
        acl$rail=tag.getBoolean("ConnectedLoftRail");
        if(acl$rail)acl$railClient().load(tag);
        acl$enabled = tag.getBoolean("ConnectedLoft");
        acl$roads = tag.getBoolean("ConnectedLoftRoads");
        acl$halves = !tag.contains("ConnectedLoftHalves") || tag.getBoolean("ConnectedLoftHalves");
        if (tag.contains("ConnectedLoftShape")) shape[0] = Math.clamp(tag.getInt("ConnectedLoftShape"), 0, 3);
        if (acl$enabled || acl$rail) shape[0] = 2;
    }

    // Save the virtual shape in Axiom's existing immutable undo record, then decode on restore.
    @ModifyArg(method = "pastePath", at = @At(value = "INVOKE", target =
        "Lcom/moulberry/axiom/world_modification/undo/CreatePathAdditionalUndoOperation;<init>(Ljava/util/List;Ljava/util/List;IZZIIIIZIZZ)V"), index = 5)
    private int acl$saveUndoMode(int original) { return new LoftOptions(acl$enabled,acl$roads,acl$halves).encodeShape(original); }

    @Inject(method = "restore", at = @At("TAIL"))
    private void acl$restore(CallbackInfo ci) {
        acl$exitRoads();
        acl$rail=false;
        LoftOptions options=LoftOptions.decodeShape(shape[0]);
        acl$enabled=options.enabled(); acl$roads=options.roads(); acl$halves=options.halves();
        if (acl$enabled) shape[0] = 2;
    }

    @ModifyVariable(method = "lambda$pastePath$1", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private BlockState acl$foundation(BlockState surface) {
        return acl$enabled && shape[0]==2 && acl$roads ? RoadBlocks.foundation(surface) : surface;
    }
    @Unique private RailClient acl$railClient() {
        if(acl$railClient==null)acl$railClient=new RailClient();
        return acl$railClient;
    }
    @Inject(method="callAction",at=@At("HEAD"),cancellable=true)
    private void acl$roadAction(com.moulberry.axiom.UserAction action,Object value,org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<com.moulberry.axiom.UserAction.ActionResult> ci) {
        if(acl$roadMode&&action==com.moulberry.axiom.UserAction.ENTER){
            acl$network.paste(chunkedBlockRegion);
            ci.setReturnValue(com.moulberry.axiom.UserAction.ActionResult.USED_STOP);
        }else if(acl$roadMode&&acl$network.editing()){
            ci.setReturnValue(acl$network.editorAction(action));
        }
    }
    @Inject(method="callAction",at=@At(value="INVOKE",target="Lcom/moulberry/axiom/tools/path/PathTool;pastePath()V"),cancellable=true)
    private void acl$submitWithoutClearing(com.moulberry.axiom.UserAction action,Object value,org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<com.moulberry.axiom.UserAction.ActionResult> ci) {
        if(!acl$rail)return;
        acl$error=acl$railClient().preview(gizmoList,curveType[0],looped,chunkedBlockRegion);
        acl$railClient().paste();
        ci.setReturnValue(com.moulberry.axiom.UserAction.ActionResult.USED_STOP);
    }
    @Inject(method="pastePath",at=@At("HEAD"),cancellable=true)
    private void acl$pasteRail(CallbackInfo ci) {
        if(acl$roadMode){
            acl$network.paste(chunkedBlockRegion);
            ci.cancel();
            return;
        }
        if(!acl$rail)return;
        acl$error=acl$railClient().preview(gizmoList,curveType[0],looped,chunkedBlockRegion);
        acl$railClient().paste();ci.cancel();
    }
    @Inject(method="render",at=@At("HEAD"),cancellable=true)
    private void acl$renderRoads(AxiomWorldRenderContext context,CallbackInfo ci) {
        if(acl$roadMode&&acl$network.editing()){
            com.moulberry.axiom.clipboard.Selection.render(context,false);
            acl$network.drawEditor(context);
            ci.cancel();
        }
    }
    @Inject(method="render",at=@At("TAIL"))
    private void acl$renderRail(AxiomWorldRenderContext context,CallbackInfo ci) {
        if(acl$rail&&acl$railClient!=null)acl$railClient.render(context);
    }
}
