package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.PreviewLines;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.render.*;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.core_rendering.*;
import com.moulberry.axiom.tools.modelling.GizmoList;
import com.mojang.blaze3d.vertex.*;
import imgui.moulberry92.ImGui;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;
import java.nio.file.*;
import java.io.IOException;
import static cn.axiomroads.loft.core.RailPath.require;

/** Client-only bridge. Common packets and server code never reference Axiom. */
public final class RailClient {
    private final RailAlignmentEditor alignment=new RailAlignmentEditor();
    private CompoundTag restoredSettings;
    private RailAnchors anchors=RailAnchors.NONE;
    private final float[] span={16},grade={0},cant={0};
    private final int[] poleHeight={0};
    private boolean repair,tunnel,popupRequested;
    private String popup="",previewError="";
    private boolean snap,overrideGrade,wires=true,separatePoles,templatesLoaded;
    private boolean footprintPreview=true,terrainAdaptive,blocksPreview=true;
    private boolean clearVegetation;
    private final int[] vegetationMargin={2},vegetationAbove={8};
    private RailPaving paving=RailPaving.OFF;
    private final com.moulberry.axiom.editor.widgets.SelectBlockWidget pavingPicker=new com.moulberry.axiom.editor.widgets.SelectBlockWidget(false);
    private final int[] pavingWidth={1};
    private RailTemplate savedBase,savedPole;
    private final RailPreviewState previewState=new RailPreviewState();
    private RailPlan junctionPreview;
    private Map<BlockPos,RailAnchors.Anchor> previewJunctions=Map.of();
    private RailTerrain.Selection terrain;
    private RailTemplate savedBridge,savedTunnel,savedEarthworks,savedPortal,savedPier;
    private boolean terrainWindow;
    private final int[] pierSpacing={24},pierMin={2},pierMax={64},pierEmbed={2};
    private boolean overrideSlope;
    private final int[] slopeRise={1};
    private final imgui.moulberry92.type.ImString presetName=new imgui.moulberry92.type.ImString("我的线路模板",256);
    private List<String> presetFiles=List.of();
    private final imgui.moulberry92.type.ImInt presetIndex=new imgui.moulberry92.type.ImInt(0);
    private boolean presetsListed;
    private final int[] clearance={8};
    private RailRequest surveyedRequest;
    private RailTerrain.Config surveyedConfig;
    private UUID terrainToken;
    private Object surveyedLevel;
    private int surveyPending;
    private boolean terrainUpdated,surveyRequested;
    private List<List<V>> footprint=List.of();
    private String status="";
    private Object connection;
    private int sequence,pending;
    private RailTemplate mapBase;
    private boolean trackAxis;
    private RailAnchors continuation=RailAnchors.NONE;
    private net.minecraft.resources.ResourceLocation continuationDimension;
    private Double laneLevel;
    private CompoundTag project=new CompoundTag();
    private RailSpanGroup spanGroup=RailSpanGroup.EMPTY;
    private RailExistingRoute existing=RailExistingRoute.EMPTY;
    private boolean existingBed;
    private BlockPos existingStart;
    private Object routeLevel;
    private RailPlacement.Side mastSide=RailPlacement.Side.TEMPLATE;
    private boolean bridgeFine=RailPlacement.Bridge.EDITOR_DEFAULT.enabled(),lockLeft,precisePW=RailPlacement.Bridge.EDITOR_DEFAULT.precise();
    private final float[] setback={0},along={0},lateral={0},bridgeYaw={0};
    private RailPlacement.Bridge bridgeOptions(){
        return new RailPlacement.Bridge(bridgeFine,setback[0],along[0],lateral[0],bridgeYaw[0],lockLeft,precisePW);
    }
    private static RailTemplate referenceTemplate(){
        return new RailTemplate("既有股道",List.of(new RailRequest.Seed(0,0,0,com.simibubi.create.AllBlocks.TRACK.getDefaultState())),1,1,List.of());
    }
    private BlockPos aimed(){
        var mc=Minecraft.getInstance();
        require(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit&&hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK,"请将准星对准轨道节点");
        return ((net.minecraft.world.phys.BlockHitResult)mc.hitResult).getBlockPos();
    }
    private CompoundTag draft(GizmoList gizmos){
        var tag=new CompoundTag();save(tag);var points=new net.minecraft.nbt.ListTag();
        for(var g:gizmos.getGizmos()){var p=g.getTargetPosition();var n=new CompoundTag();n.putInt("X",p.getX());n.putInt("Y",p.getY());n.putInt("Z",p.getZ());points.add(n);}
        tag.put("PathPoints",points);tag.putInt("CurveType",4);tag.putInt("ConnectedLoftShape",2);tag.putBoolean("ConnectedLoftRail",true);return tag;
    }
    public CompoundTag continueDraft(CompoundTag draft){
        var level=Minecraft.getInstance().level;
        require(level!=null&&level.dimension().location().equals(continuationDimension)&&continuation.start()!=null,"当前维度尚无可续建的终点");
        var row=continuation.group()==null?List.of(continuation.start()):continuation.group().starts();
        return continueRow(draft,row,false);
    }
    CompoundTag continueRow(CompoundTag draft,List<RailAnchors.Anchor> row,boolean finish){
        loadTemplates();
        var base=savedBase!=null?savedBase:clipboardBase();
        require(base!=null,"请先保存含轨道标记的轨基模板");
        mapBase=base;
        if(finish)return RailProject.finishContinuation(draft,row,base);
        var anchors=RailAnchors.grouped(row,List.of(),null);
        if(Minecraft.getInstance().level.dimension().location().equals(continuationDimension)
            &&anchors.group().starts().equals(continuation.all()))
            anchors=RailAnchors.grouped(row,List.of(),continuation.seam());
        return RailProject.startContinuation(draft,anchors,base);
    }
    CompoundTag overheadDraft(CompoundTag draft,BlockPos start,BlockPos end){
        return overheadDraft(draft,RailExistingRoute.between(Minecraft.getInstance().level,start,end));
    }
    CompoundTag overheadDraft(CompoundTag draft,RailExistingRoute route){
        loadTemplates();
        require(savedPole!=null,"请先保存独立网架模板");
        var next=RailProject.slot(draft,0,true);
        next.put("RailExisting",route.save());
        next.put("RailSpanGroup",new RailSpanGroup(List.of(),false,0).save());
        next.putBoolean("RailTerrainAdaptive",false);next.putBoolean("RailSeparatePoles",true);
        next.putBoolean("RailWires",true);
        RailProject.points(next,route.edges().getFirst().entry(),route.edges().getLast().exit());
        return next;
    }
    public CompoundTag branchDraft(CompoundTag draft,BlockPos pos,int turn,V forward){
        return branchDraft(draft,RailAnchors.junction(Minecraft.getInstance().level,pos,forward),turn);
    }
    private Map<BlockPos,RailAnchors.Anchor> previewJunctions(){
        if(junctionPreview!=previewState.plan()){
            junctionPreview=previewState.plan();
            previewJunctions=junctionPreview==null?Map.of():junctionPreview.plannedJunctions();
        }
        return previewJunctions;
    }
    private CompoundTag branchAtCursor(CompoundTag draft,int turn){
        var mc=Minecraft.getInstance();var camera=mc.gameRenderer.getMainCamera();
        var eye=camera.getPosition();var direction=new Vec3(camera.getLookVector());
        var forward=RailPlan.point(direction);
        if(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit&&hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK
                &&mc.level.getBlockEntity(hit.getBlockPos()) instanceof com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity)
            return branchDraft(draft,hit.getBlockPos(),turn,forward);
        var end=eye.add(direction.scale(128));
        var query=new net.minecraft.world.level.ClipContext(eye,end,net.minecraft.world.level.ClipContext.Block.OUTLINE,
            net.minecraft.world.level.ClipContext.Fluid.NONE,mc.player);
        var visible=RailPickRay.visible(mc.level,query,mc.level.clip(query));
        double nearest=visible.from().distanceTo(visible.to())+.25;
        RailAnchors.Anchor picked=null;
        for(var node:previewJunctions().values()){
            var delta=RailPlan.vec(node.center()).subtract(eye);double along=delta.dot(direction);
            if(along>0&&along<nearest&&delta.subtract(direction.scale(along)).lengthSqr()<=.45*.45){
                picked=node;nearest=along;
            }
        }
        require(picked!=null,"请对准青色主线草稿节点或已铺设的中间轨道节点");
        var next=branchDraft(draft,picked.facing(forward),turn);RailProject.linkBranch(next,RailProject.active(draft));return next;
    }
    private RailTemplate clipboardBase(){
        if(Clipboard.INSTANCE.isEmpty()&&mapBase!=null)return mapBase;
        if(Clipboard.INSTANCE.isEmpty()&&savedBase!=null)return savedBase;
        return RailClipboard.capture().longitudinal();
    }
    CompoundTag branchDraft(CompoundTag draft,RailAnchors.Anchor anchor,int turn){
        var template=draft.getBoolean("RailSeparatePoles")||draft.getBoolean("RailTerrainAdaptive")?savedBase:clipboardBase();
        require(template!=null&&template.singleTrack(),"分岔需要单线轨基模板");
        mapBase=template;
        return RailProject.extend(draft,anchor,turn);
    }
    private final imgui.moulberry92.type.ImString batchIds=new imgui.moulberry92.type.ImString("1,2",96);
    private void routeOptions(GizmoList gizmos){

        try{
            ImGui.textWrapped("当前路径 "+(project.getInt("Active")+1)+"，共 "+(project.getList("Routes",10).size()+1)+" 条。");
            if(mapScene!=null&&ImGui.button("结束全工程预览"))mapScene=null;
            if(ImGui.button("新建独立路径"))restoredSettings=RailProject.slot(draft(gizmos),0,true);
            ImGui.sameLine();if(ImGui.button("切换路径"))restoredSettings=RailProject.next(draft(gizmos));
            if(!project.getList("Routes",10).isEmpty()){
                batchIds.inputData.isResizable=true;
                ImGui.inputText("施工路径编号",batchIds);
                if(ImGui.button("合并施工所选路径"))buildSelected(draft(gizmos),batchIds.get());
            }
            if(ImGui.button("从上次施工终点继续"))restoredSettings=continueDraft(draft(gizmos));
            int turn=0;if(ImGui.button("准星节点向左分岔"))turn=1;
            ImGui.sameLine();if(ImGui.button("向右分岔"))turn=-1;
            if(turn!=0)restoredSettings=branchAtCursor(draft(gizmos),turn);
            if(ImGui.button("选实轨起点")){existingStart=aimed();status="已选择实轨起点 "+existingStart.toShortString();}
            ImGui.sameLine();if(ImGui.button("选终点并识别轨道")){
                require(existingStart!=null,"请先选实轨起点");
                restoredSettings=overheadDraft(draft(gizmos),existingStart,aimed());
                status="已识别原生轨道，请检查网架预览";
            }
            if(ImGui.button("至此补铺伪装猫路基")){
                require(existingStart!=null,"请先选实轨起点");
                var route=RailExistingRoute.between(Minecraft.getInstance().level,existingStart,aimed());
                restoredSettings=RailProject.bedDraft(draft(gizmos),List.of(route));
                status="已选择实轨区间，请检查路基预览";
            }
            if(ImGui.button("保存剪贴板网架用于补网"))capture(true);
            if(existing.active())ImGui.textWrapped(existingBed?"既有线补铺 · 在「路基与开挖」调整材质及宽度":"既有线补网 · "+existing.edges().size()+" 段，轨道只读。");
        }catch(IllegalArgumentException ex){feedback(ex.getMessage());}
    }
    public void mapStart(){mapScene=null;mapBind();mapBase=previewState.request()!=null?previewState.request().base():savedBase;if(mapBase==null&&anchors.start()!=null)try{mapBase=RailClipboard.capture().longitudinal();}catch(RuntimeException ignored){}}
    public cn.axiomroads.loft.core.RailPath mapPath(CompoundTag tag){
        if(tag.contains("RailExisting"))return RailExistingRoute.load(tag.getList("RailExisting",10)).geometry();
        var s=RailMapDocument.decode(tag);s=s.points(RailLaneLevel.controls(s.points(),RailLaneLevel.get(tag),mapAxis(tag)));var a=RailAnchors.load(tag.getCompound("RailAnchors"));
        if(a.group()==null&&(!a.any()||s.alignment().mode()!=2&&s.alignment().mode()!=3))return s.path();
        if(mapBase==null)try{mapBase=RailClipboard.capture().longitudinal();}catch(RuntimeException ignored){}
        require(mapBase!=null,"既有端点定线需要先准备轨基模板");
        return RailPlan.createPath(new RailRequest(s.points(),mapTemplateBase(tag),null,16,0,s.snap(),s.overrideGrade(),s.grade(),s.cant(),false,true,false).aligned(s.alignment()).anchored(a));
    }
    private RailTemplate mapTemplateBase(CompoundTag tag){
        var base=savedBase!=null?savedBase:mapBase;
        return base!=null&&tag.getBoolean("RailTrackAxis")?base.onTrackAxis():base;
    }
    RailMapAxis mapAxis(CompoundTag tag){
        if(tag.getCompound("RailAnchors").contains("Starts"))return RailMapAxis.ZERO;
        return tag.contains("RailExisting")?RailMapAxis.ZERO:RailMapAxis.of(mapTemplateBase(tag));
    }
    public void mapBind() {
        loadTemplates();
        var current=Minecraft.getInstance().getConnection();
        if(routeLevel!=Minecraft.getInstance().level){
            mapScene=null;
            if(routeLevel!=null){existing=RailExistingRoute.EMPTY;spanGroup=RailSpanGroup.EMPTY;project=new CompoundTag();laneLevel=null;anchors=RailAnchors.NONE;previewState.clear();pending=0;surveyPending=0;}
            routeLevel=Minecraft.getInstance().level;existingStart=null;continuation=RailAnchors.NONE;continuationDimension=null;
        }
        if(connection!=current) { connection=current;pending=0;surveyPending=0;terrain=null;terrainToken=null;surveyedRequest=null;status="";previewState.clear();footprint=List.of(); }
        RailPackets.replies=reply->{if(reply.id()==pending) {pending=0;status=reply.message();if(reply.success()){continuation=reply.continuation();continuationDimension=reply.dimension();}if(!reply.success())feedback(status);}};
        RailTerrainPackets.results=reply->{
            if(reply.id()!=surveyPending)return;
            surveyPending=0;status=reply.message();terrainToken=reply.token();
            terrain=reply.token()==null?null:new RailTerrain.Selection(surveyedConfig,reply.segments(),reply.surface());terrainUpdated=true;
        };
    }
    public void mapSurvey(){
        if(terrainAdaptive){survey();return;}
        var plan=previewState.plan();
        if(plan!=null&&plan.designRequest().pavingExisting()){
            status="伪装猫路基预览 "+plan.pavingMaterials.size()+" 格 · 施工时跳过已占位置";
            return;
        }
        if(plan!=null&&!plan.hasConflicts())status=plan.bridgeSummary().isEmpty()?"线路检查完成，可以施工":plan.bridgeSummary()+"。可以施工";
        else status=previewError.isEmpty()?"请检查施工冲突":previewError;
    }
    public boolean mapNeedsRefresh(){boolean updated=terrainUpdated;terrainUpdated=false;return updated;}
    public void mapHistory(boolean redo){send(redo?2:1);}
    public String mapFeedback(){return !previewError.isEmpty()?previewError:previewState.plan()!=null&&previewState.plan().hasConflicts()?previewState.plan().conflictMessage():status;}
    public List<RailTerrain.Segment> mapSegments(){return terrain==null?List.of():terrain.segments();}
    RailPlan mapPlan(){return previewState.plan();}
    public List<RailPlan.Conflict> mapConflicts(){return previewState.plan()==null?List.of():List.copyOf(previewState.plan().conflicts());}
    public double[] mapBounds(){var base=savedBase!=null?savedBase:mapBase;
        if(base!=null&&base.singleTrack()){
            double rail=base.pivot()+RailMapAxis.of(base).lateral();
            return new double[]{-rail-.5,base.width()-rail-.5};
        }
        if(previewState.request()!=null){var b=RailFootprint.templates(previewState.request(),terrainAdaptive?terrainConfig():null);return new double[]{b.left(),b.right()};}if(savedBase!=null)return new double[]{-savedBase.pivot()-.5,savedBase.width()-savedBase.pivot()-.5};return new double[]{-3,3};}
    private static boolean section(String title,int rgb,boolean open){
        float r=((rgb>>16)&255)/255f,g=((rgb>>8)&255)/255f,b=(rgb&255)/255f;
        ImGui.pushStyleColor(imgui.moulberry92.flag.ImGuiCol.Header,r,g,b,1);
        ImGui.pushStyleColor(imgui.moulberry92.flag.ImGuiCol.FrameBg,r*.7f,g*.7f,b*.7f,1);
        ImGui.pushStyleColor(imgui.moulberry92.flag.ImGuiCol.Button,r*.85f,g*.85f,b*.85f,1);
        return ImGui.collapsingHeader(title,open?imgui.moulberry92.flag.ImGuiTreeNodeFlags.DefaultOpen:0);
    }
    public boolean options(GizmoList gizmos) {
        mapBind();
        boolean changed=terrainUpdated;terrainUpdated=false;
        if(section("工程与道岔",0x345575,false))routeOptions(gizmos);
        ImGui.popStyleColor(3);
        if(section("网架与柱脚",0x43573a,true)){
            if(ImGui.button("网架侧别 · "+mastSide.label)){mastSide=mastSide.next();changed=true;}
            if(ImGui.checkbox("P&W 桥缘脚座微调",bridgeFine)){bridgeFine=!bridgeFine;changed=true;}
            if(bridgeFine){
                if(ImGui.checkbox("整架精调（1/16 格、256 向）",precisePW)){
                    precisePW=!precisePW;if(!precisePW)bridgeYaw[0]=Math.clamp(bridgeYaw[0],-45,45);changed=true;
                }
                changed|=ImGui.sliderFloat("脚座最小退距（格）",setback,0,4);
                if(precisePW){
                    int[] side={(int)Math.round(lateral[0]*16)},forward={(int)Math.round(along[0]*16)},angle={Math.round(bridgeYaw[0]*256/360)};
                    if(ImGui.sliderInt("横移（1/16 格）",side,-16,16)){lateral[0]=side[0]/16f;changed=true;}
                    if(ImGui.sliderInt("纵移（1/16 格）",forward,-64,64)){along[0]=forward[0]/16f;changed=true;}
                    if(ImGui.sliderInt("绕柱脚偏航（1/256 圈）",angle,-128,128)){bridgeYaw[0]=angle[0]*360f/256;changed=true;}
                }else{
                    changed|=ImGui.sliderFloat("横向位移（格）",lateral,-1,1);changed|=ImGui.sliderFloat("沿线位移（格）",along,-4,4);
                    changed|=ImGui.sliderFloat("横梁目标偏航（度）",bridgeYaw,-45,45);
                }
                if(ImGui.checkbox(precisePW?"以左柱脚为轴（关闭选右脚）":"锁定模板左柱脚",lockLeft)){lockLeft=!lockLeft;changed=true;}
            }
            if(!terrainAdaptive&&ImGui.checkbox("使用独立网架模板",separatePoles)){separatePoles=!separatePoles;changed=true;}
            if(!terrainAdaptive&&separatePoles) {
                if(ImGui.button("保存当前剪贴板为轨基模板")){capture(false);changed=true;}
                ImGui.textWrapped(templateLabel("轨基",savedBase));
                if(ImGui.button("保存当前剪贴板为网架模板")){capture(true);changed=true;}
                ImGui.textWrapped(templateLabel("网架",savedPole));
                if(savedBase!=null&&ImGui.button("从已存轨基提取网架"))try{mapTemplate("Pole",true);changed=true;}catch(IllegalArgumentException ex){feedback(ex.getMessage());}
                changed|=ImGui.sliderFloat("独立网架最大杆距（格）",span,4,48);
                changed|=ImGui.sliderInt("接触网杆模块高度偏移（格）",poleHeight,-32,32);
                ImGui.textWrapped("挂点对轨，弯道自动缩跨。");
            } else if(!terrainAdaptive) {
                int period=Clipboard.INSTANCE.isEmpty()?0:Clipboard.INSTANCE.getClipboard().blockRegion().max().getZ()-Clipboard.INSTANCE.getClipboard().blockRegion().min().getZ()+1;
                ImGui.textWrapped("默认按模板总长度重复网架："+period+" 格。复制时包含空气；路基连续铺设，网架保留模板内的位置。");
            }
            if(ImGui.checkbox("自动连线",wires)){wires=!wires;changed=true;}
        }
        ImGui.popStyleColor(3);
        if(section("预览与地形",0x435463,false)){
            if(ImGui.checkbox("显示施工边界",footprintPreview)){footprintPreview=!footprintPreview;changed=true;}
            if(ImGui.checkbox("显示模板方块预览",blocksPreview)){blocksPreview=!blocksPreview;changed=true;}
            if(!terrainAdaptive&&ImGui.checkbox("施工清理植被（整树寻根）",clearVegetation)){clearVegetation=!clearVegetation;changed=true;}
            if(terrainAdaptive)ImGui.textWrapped("勘测结果包含植被清理。");
            if(clearVegetation||terrainAdaptive) {
                changed|=ImGui.sliderInt("植被清理两侧外扩（格）",vegetationMargin,0,8);
                changed|=ImGui.sliderInt("植被清理上方余量（格）",vegetationAbove,0,32);
            }
            if(ImGui.checkbox("地形自适应组合施工",terrainAdaptive)){terrainAdaptive=!terrainAdaptive;terrainWindow=true;invalidateSurvey();changed=true;}
            if(ImGui.checkbox("打开地形与模板窗口",terrainWindow))terrainWindow=!terrainWindow;
        }
        ImGui.popStyleColor(3);
        if(terrainWindow)changed|=terrainOptions();
        if(section("定线与坡度",0x544465,true)){
            changed|=alignment.options(gizmos.size(),grade[0]);
            if(alignment.mode[0]!=0) {
                ImGui.textWrapped("准星选择单线端点。逐段延伸继承方向与坡度。");
                if(ImGui.button("读取准星轨道为起点")){captureAnchor(true);changed=true;}
                ImGui.sameLine();if(ImGui.button("读取准星轨道为终点")){captureAnchor(false);changed=true;}
                if(anchors.start()!=null)ImGui.textWrapped("起点约束："+anchors.start().pos().toShortString());
                if(anchors.end()!=null)ImGui.textWrapped("终点约束："+anchors.end().pos().toShortString());
                if(anchors.any()&&ImGui.button("清除既有轨道约束")){anchors=RailAnchors.NONE;changed=true;}
            }
            if(alignment.saveRequested){alignment.saveRequested=false;saveAlignment(gizmos);}
            if(alignment.loadRequested){alignment.loadRequested=false;loadAlignment();changed=true;}
            if(alignment.mode[0]==0&&ImGui.checkbox("方向按 1.40625° 对齐",snap)){snap=!snap;changed=true;}
            if(alignment.mode[0]==0&&ImGui.checkbox("使用指定坡度（覆盖控制点高度）",overrideGrade)){overrideGrade=!overrideGrade;changed=true;}
            if(overrideGrade||alignment.mode[0]!=0)changed|=ImGui.sliderFloat("首段／全线坡度（‰）",grade,-70,70);
            if(alignment.autoCant)cant[0]=Math.abs(cant[0]);
            changed|=ImGui.sliderFloat(alignment.autoCant?"外轨超高角度（°，自动判定内外侧）":"超高角度（°，手动正负）",cant,alignment.autoCant?0:-15,15);
        }
        ImGui.popStyleColor(3);
        if(section("路基与开挖",0x60503b,false)){
            if(existingBed)ImGui.textWrapped("既有线补铺伪装猫路基");
            else if(ImGui.checkbox("坡道填隙（压路机伪装板）",paving.enabled())){paving=new RailPaving(!paving.enabled(),paving.center(),paving.left(),paving.right(),paving.sideWidth());changed=true;}
            if(existingBed||paving.enabled()) {
                ImGui.textWrapped("点击方块选材，或拖入方块。");
                changed|=pavingMaterial("中间",0);changed|=pavingMaterial("左侧",1);changed|=pavingMaterial("右侧",2);
                if(ImGui.sliderInt("每侧填隙宽度（格）",pavingWidth,1,4)){paving=new RailPaving(true,paving.center(),paving.left(),paving.right(),pavingWidth[0]);changed=true;}
                ImGui.textWrapped("填隙需要 Copycats+。");
            }
            if(ImGui.checkbox("自动修正冲突（水平 ±8 格／竖向 ±4 格）",repair)){repair=!repair;changed=true;}
            if(!terrainAdaptive&&ImGui.checkbox("隧道模式（模板空气挖空世界）",tunnel)){tunnel=!tunnel;changed=true;}
            if(terrainAdaptive)ImGui.textWrapped("按区段模板开挖。");
            else if(tunnel)ImGui.textWrapped("模板空气参与开挖。");
        }
        ImGui.popStyleColor(3);
        if(previewState.plan()!=null&&previewState.request()!=null)alignment.summary(previewState.plan().path,previewState.request().base());
        if(ImGui.button("铁路撤销"))send(1);
        ImGui.sameLine();if(ImGui.button("铁路重做"))send(2);
        if(pending!=0)ImGui.textWrapped("等待服务器完成铁路操作……");
        if(!status.isEmpty())ImGui.textWrapped(status);
        if(!previewError.isEmpty())ImGui.textWrapped(previewError);
        if(previewState.plan()!=null)ImGui.textWrapped(String.format(Locale.ROOT,"预览：%.1f 格 / %d 段轨道 / %d 组杆件 / %d 节点 / %d 跨接触网 / %d 电线 / %d 横梁 / %d P&W 节点 / %d P&W 连线",previewState.plan().path.length(),previewState.plan().curves.size(),previewState.plan().poleCount,previewState.plan().electricalNodes.size(),previewState.plan().wires.size(),previewState.plan().terminalWires.size(),previewState.plan().struts.size(),previewState.plan().pwNodes.size(),previewState.plan().pwWires.size()));
        if(previewState.plan()!=null&&previewState.plan().hasConflicts())ImGui.textWrapped("预览已保留；红框标出重叠位置（最多显示 128 处），解决后才能施工。");
        if(previewState.plan()!=null&&previewState.plan().repaired>0)ImGui.textWrapped("已修正 "+previewState.plan().repaired+" 处相邻格冲突。");
        if(previewState.plan()!=null)for(var note:previewState.plan().notices.stream().limit(8).toList())ImGui.textWrapped(note);
        if(previewState.plan()!=null&&previewState.plan().trackLift>0)ImGui.textWrapped(String.format(Locale.ROOT,"轨基净空校正：轨道整体抬高 %.3f 格，保留原坡度与超高。",previewState.plan().trackLift));
        if(popupRequested){ImGui.openPopup("铁路施工反馈");popupRequested=false;}
        // Wrapped text cannot determine a useful automatic width on its own.
        float popupWidth=Math.max(1,Math.min(ImGui.getFontSize()*30,ImGui.getIO().getDisplaySizeX()-32));
        ImGui.setNextWindowSize(popupWidth,0);
        ImGui.setNextWindowSizeConstraints(popupWidth,0,popupWidth,Math.max(1,ImGui.getIO().getDisplaySizeY()-32));
        if(ImGui.beginPopupModal("铁路施工反馈")) {
            ImGui.textWrapped(popup);ImGui.textWrapped(previewState.request()!=null?"修改后可重新检查当前线路。":"请调整设置或重新绘制钢笔路径后再试。");
            if(ImGui.button("知道了"))ImGui.closeCurrentPopup();
            ImGui.endPopup();
        }
        return changed;
    }
    public void clearPath() {
        mapScene=null;
        invalidateSurvey();surveyRequested=false;previewState.clear();footprint=List.of();previewError="";anchors=RailAnchors.NONE;existing=RailExistingRoute.EMPTY;existingBed=false;spanGroup=RailSpanGroup.EMPTY;
        // Clearing the editor is independent of an operation already running on the server.
        status=pending==0?"已清除钢笔路径和预览。":"已清除钢笔路径和预览，服务器施工仍在进行。";
    }
    private RailRequest requestFor(List<V> controls){
        if(existingBed&&existing.active()){
            var materials=new RailPaving(true,paving.center(),paving.left(),paving.right(),paving.sideWidth());
            return RailRequest.existingBed(existing,spanGroup,materials);
        }
        var base=existing.active()?referenceTemplate():separatePoles||terrainAdaptive||anchors.group()!=null&&savedBase!=null?savedBase:clipboardBase();
        if(trackAxis&&base!=null&&!existing.active())base=base.onTrackAxis();
        if(existing.active()){
            require(savedPole!=null&&!terrainAdaptive,"补网需要独立网架并关闭地形施工");
            controls=List.of(existing.edges().getFirst().entry(),existing.edges().getLast().exit());
            return new RailRequest(controls,base,savedPole,span[0],poleHeight[0],false,false,0,0,wires,repair,false).placement(new RailPlacement(existing,bridgeOptions(),mastSide,spanGroup));
        }
        require(!separatePoles||savedPole!=null,"需要独立网架模板");
        controls=RailLaneLevel.controls(controls,laneLevel,RailMapAxis.of(base));
        return new RailRequest(controls,base,!terrainAdaptive&&separatePoles?savedPole:null,span[0],poleHeight[0],snap,overrideGrade,grade[0],cant[0],wires,repair,tunnel,paving,alignment.spec(grade[0]),activeAnchors(),new RailVegetation.Options(clearVegetation||terrainAdaptive,vegetationMargin[0],vegetationAbove[0])).placement(new RailPlacement(existing,bridgeOptions(),mastSide));
    }
    public void buildSelected(CompoundTag draft,String list){buildSelected(draft,list,false);}
    void buildSelected(CompoundTag draft,String list,boolean civil){
        var mc=Minecraft.getInstance();
        require(pending==0&&surveyPending==0&&mc.level!=null&&mc.getConnection()!=null&&mc.getConnection().hasChannel(RailPackets.Batch.TYPE),"请等待当前操作结束并确认服务端支持工程施工");
        var slots=new TreeMap<Integer,CompoundTag>();slots.put(RailProject.active(draft)+1,draft);
        for(var tag:RailProject.others(draft)){var e=(CompoundTag)tag;slots.put(e.getInt("Id")+1,e.getCompound("Settings"));}
        var ids=new LinkedHashSet<Integer>();
        for(var word:list.trim().split("[,，、\\s]+")){try{ids.add(Integer.parseInt(word));}catch(NumberFormatException ex){throw new IllegalArgumentException("请输入路径编号，例如 1,2");}}
        require(ids.size()>=(civil?1:2),civil?"请至少选择一条施工路径":"合并施工请至少选择两条路径");
        status="";
        var selected=new LinkedHashMap<Integer,RailRequest>();var reader=new RailClient();reader.savedBase=savedBase;reader.savedPole=savedPole;reader.mapBase=mapBase;
        for(int id:ids){
            var tag=slots.get(id);require(tag!=null,"工程中没有路径 "+id);
            require(!RailProject.pendingRebind(draft.getCompound(RailProject.KEY),id-1),"第 "+id+" 股的关联线路待修整，请调整控制点后再施工");
            reader.load(tag);require(!reader.terrainAdaptive,"路径 "+id+" 需按已保存的地形勘测单独施工");
            var controls=RailMapDocument.decode(tag).points();
            selected.put(id-1,civil?reader.civilRequest(controls):reader.requestFor(controls));
        }
        var requests=List.copyOf(RailProjectBindings.resolve(draft.getCompound(RailProject.KEY),selected).values());
        if(requests.size()==1){
            var req=requests.getFirst();new RailPlan(req).validatePlacement();
            pending=++sequence;PacketDistributor.sendToServer(new RailPackets.Command(pending,0,mc.level.dimension().location(),req));
        }else sendBatch(requests,ids);
    }
    private CompoundTag surveyedGroup(CompoundTag draft,List<RailExistingRoute> routes,String selection){
        var slots=RailProject.routes(draft);
        for(var entry:slots.entrySet())if(selection.equals(draft.getCompound(RailProject.KEY).getCompound("Surveys").getString(Integer.toString(entry.getKey())))){
            var next=entry.getKey()==RailProject.active(draft)?draft.copy():RailProject.slot(draft,entry.getKey(),false);
            var old=RailExistingRoute.load(next.getList("RailExisting",10));
            var group=RailSpanGroup.load(next.getCompound("RailSpanGroup"));
            if(old.equals(routes.getFirst())&&group.peers().equals(routes.subList(1,routes.size())))return next;
            next.put("RailExisting",routes.getFirst().save());
            var peers=routes.subList(1,routes.size());
            boolean same=old.sameAlignment(routes.getFirst())&&group.peers().size()==peers.size();
            for(int i=0;same&&i<peers.size();i++)same=group.peers().get(i).sameAlignment(peers.get(i));
            next.put("RailSpanGroup",(same?new RailSpanGroup(peers,group.split(),group.row(),group.frames(),0):new RailSpanGroup(peers,false,0)).save());
            RailProject.points(next,routes.getFirst().edges().getFirst().entry(),routes.getFirst().edges().getLast().exit());return next;
        }
        var next=overheadDraft(draft,routes.getFirst());
        var project=next.getCompound(RailProject.KEY);var surveys=project.getCompound("Surveys");
        surveys.putString(Integer.toString(RailProject.active(next)),selection);project.put("Surveys",surveys);
        next.put("RailSpanGroup",new RailSpanGroup(routes.subList(1,routes.size()),false,0).save());
        return next;
    }
    RailPlan civilDesign(CompoundTag tag){
        return new RailPlan(civilRequest(tag));
    }
    List<List<V>> continuationLines(CompoundTag tag){
        return RailPlan.previewRails(civilRequest(tag));
    }
    private RailRequest civilRequest(CompoundTag tag){
        var reader=new RailClient();reader.savedBase=savedBase;reader.mapBase=mapBase;reader.load(tag);
        return reader.civilRequest(RailMapDocument.decode(tag).points());
    }
    private Map<Integer,RailRequest> selectedCivil(CompoundTag draft,String selection){
        var slots=RailProject.routes(draft);
        var requests=new LinkedHashMap<Integer,RailRequest>();
        for(var word:selection.split(",")){
            int id=Integer.parseInt(word)-1;var tag=slots.get(id);
            require(tag!=null,"所选股道无效");
            requests.put(id,civilRequest(tag));
        }
        return RailProjectBindings.resolve(draft.getCompound(RailProject.KEY),requests);
    }
    CompoundTag endpointOverhead(CompoundTag draft,List<BlockPos> ends,RailTrackView tracks){
        var key=ends.stream().distinct().sorted().map(p->Long.toString(p.asLong(),36)).collect(java.util.stream.Collectors.joining("/"));
        return surveyedGroup(draft,RailEndpointSurvey.routes(tracks,ends),"world/"+tracks.world().dimension().location()+"/"+key);
    }
    CompoundTag groupOverhead(CompoundTag draft,String selection,RailTrackView tracks){
        var routes=new ArrayList<RailExistingRoute>();
        loadTemplates();
        for(var entry:selectedCivil(draft,selection).entrySet()){
            int id=entry.getKey();var design=new RailPlan(entry.getValue());
            var edges=new ArrayList<RailExistingRoute.Edge>();
            for(var curve:design.curves){
                var from=curve.bePositions.getFirst();var to=curve.bePositions.getSecond();
                require(tracks.track(from)&&tracks.track(to),"未探测到股道 "+(id+1)+"，请确认已铺轨、调大实轨半径并等待探测完成");
                var nativeCurve=tracks.connections(from).get(to);
                require(nativeCurve!=null,"股道 "+(id+1)+" 已改线，请按实轨右键选择");
                edges.add(RailExistingRoute.Edge.read(tracks::getBlockState,nativeCurve));
            }
            addSurveyLanes(routes,edges);
        }
        prepareOverheadRoutes(routes,tracks);
        return surveyedGroup(draft,routes,selection);
    }
    private static void addSurveyLanes(List<RailExistingRoute> routes,List<RailExistingRoute.Edge> edges){
        int first=0;
        for(int i=1;i<edges.size();i++){
            if(edges.get(i-1).to().equals(edges.get(i).from()))continue;
            routes.add(new RailExistingRoute(edges.subList(first,i)));
            first=i;
        }
        routes.add(new RailExistingRoute(edges.subList(first,edges.size())));
    }
    private static void prepareOverheadRoutes(List<RailExistingRoute> routes,RailTrackView tracks){
        RailExistingRoute.joinContinuations(routes,pos->tracks.connections(pos).size()>2);
        var main=Collections.max(routes,Comparator.comparingDouble(r->r.edges().stream().mapToDouble(e->e.entry().distance(e.exit())).sum()));
        if(main!=routes.getFirst()){routes.remove(main);routes.addFirst(main);}
    }
    CompoundTag designOverheadDraft(CompoundTag draft,String selection){
        var routes=new ArrayList<RailExistingRoute>();
        for(var request:selectedCivil(draft,selection).values()){
            var design=new RailPlan(request);
            var edges=design.curves.stream().map(c->RailExistingRoute.Edge.read(design.blocks::get,c)).toList();
            addSurveyLanes(routes,edges);
        }
        require(savedPole!=null,"请先保存网架模板");
        prepareOverheadRoutes(routes,new RailTrackView(Minecraft.getInstance().level));
        return surveyedGroup(draft,routes,selection);
    }
    RailPlan previewOverhead(CompoundTag draft){
        var reader=new RailClient();reader.savedPole=savedPole;reader.load(draft);
        var req=reader.requestFor(List.of());
        return new RailPlan(req,null,Minecraft.getInstance().level);
    }
    private RailAnchors activeAnchors(){
        return alignment.mode[0]==0&&anchors.group()==null?RailAnchors.NONE:anchors;
    }
    private RailRequest civilRequest(List<V> controls){
        require(!existing.active(),"补网路径不能铺轨");
        var template=savedBase!=null?savedBase:clipboardBase();
        require(template!=null&&(anchors.group()!=null||template.singleTrack()),"每条股道请选择单线模板，复线请用「整体续建」");
        if(trackAxis)template=template.onTrackAxis();
        controls=RailLaneLevel.controls(controls,laneLevel,RailMapAxis.of(template));
        return new RailRequest(controls,template.civil(),null,span[0],0,snap,overrideGrade,grade[0],cant[0],false,repair,tunnel,
            paving,alignment.spec(grade[0]),activeAnchors());
    }
    private void sendBatch(List<RailRequest> requests,Set<Integer> ids){
        var mc=Minecraft.getInstance();
        require(pending==0&&surveyPending==0&&mc.getConnection()!=null&&mc.getConnection().hasChannel(RailPackets.Batch.TYPE),"请等待当前操作结束并确认服务端支持工程施工");
        RailBatch.compile(requests);
        pending=++sequence;
        PacketDistributor.sendToServer(new RailPackets.Batch(pending,mc.level.dimension().location(),requests));
        status="已提交路径 "+ids+"，共同占用一条施工撤销记录";
    }
    public String preview(GizmoList gizmos,int curveType,boolean looped,ChunkedBlockRegion target) {
        previewState.clear();footprint=List.of();previewError="";target.clear();
        try {
            if(!existing.active()&&gizmos.size()<2)return null;
            loadTemplates();
            require(RailPackets.available(),"铁路模式需要 Create、RailX、OmiyaPlus 和 CEE");
            require(!looped,"首版暂不支持闭合线路");
            require(existing.active()||alignment.mode[0]!=0||curveType==4||gizmos.size()==2&&curveType==1,"请选择贝塞尔曲线，或用 DDA 绘制两点直线");
            require(existing.active()||terrainAdaptive||!separatePoles||savedBase!=null&&savedPole!=null,"请分别保存轨基模板和独立网架模板");
            require(!terrainAdaptive||savedBase!=null,"请先保存普通路基模板");
            List<V> controls=new ArrayList<>();
            for(var gizmo:gizmos.getGizmos()) {var p=gizmo.getTargetPosition();controls.add(new V(p.getX()+.5,p.getY()+.5,p.getZ()+.5));}
            previewState.accept(requestFor(controls));
            footprint=RailFootprint.lines(previewState.path(),RailFootprint.templates(previewState.request(),null));
            if(surveyedRequest!=null&&(surveyedLevel!=Minecraft.getInstance().level||!surveyedRequest.equals(previewState.request())||!Objects.equals(surveyedConfig,terrainConfig())))invalidateSurvey();
            if(terrainAdaptive)footprint=RailFootprint.lines(previewState.path(),RailFootprint.templates(previewState.request(),terrainConfig()));
            String terrainWarning=null;
            if(terrainAdaptive&&terrain!=null)try{terrain.validate();}catch(IllegalArgumentException ex){terrainWarning=ex.getMessage();}
            previewState.generate(terrainAdaptive&&terrainWarning==null?terrain:null,Minecraft.getInstance().level);
            footprint=RailFootprint.lines(previewState.plan());
            // Native curves and flexi-node orientation are shown as lines. BE-free block preview cannot represent them.
            for(var e:previewState.plan().blocks.entrySet())if(blocksPreview&&!(Minecraft.getInstance().screen instanceof RailMapScreen)&&!previewState.plan().nodes.containsKey(e.getKey())&&!previewState.plan().pwNodes.containsKey(e.getKey())&&!previewState.plan().poses.containsKey(e.getKey()))target.addBlockWithoutDirty(e.getKey().getX(),e.getKey().getY(),e.getKey().getZ(),e.getValue());
            return terrainWarning==null?previewState.plan().conflictMessage():terrainWarning;
        } catch(IllegalArgumentException|IllegalStateException ex) {previewState.discardPlan();target.clear();return previewError=ex.getMessage();}
        catch(RuntimeException ex) {
            previewState.discardPlan();target.clear();
            org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").error("Rail preview failed",ex);
            return previewError="铁路预览计算失败（"+ex.getClass().getSimpleName()+"），控制点和设置已保留；详细原因已写入日志。";
        }
        catch(LinkageError ex) {previewState.discardPlan();target.clear();return previewError="轨道模组接口不兼容："+ex.getClass().getSimpleName();}
        finally {
            if(previewState.plan()==null&&previewState.path()!=null&&!previewError.isEmpty())previewError="施工预览未完成；当前仅显示线路与模板参考范围。"+previewError;
            target.dirtyAll();
            // Rebuild current controls/settings before sending a button request.
            if(surveyRequested){surveyRequested=false;survey();}
        }
    }
    public void paste() {
        if(previewState.plan()==null||previewState.request()==null){feedback(previewError.isEmpty()?"没有有效铁路预览，请先放置至少两个控制点。":previewError);return;}
        if(previewState.plan().hasConflicts()){feedback("尚未施工："+previewState.plan().conflictMessage());return;}
        if(RailProject.pendingRebind(project,project.getInt("Active"))){feedback("关联线路待修整，请调整控制点后再施工");return;}
        var linked=RailProject.connected(project);
        if(linked.size()>1){
            try{
                require(!terrainAdaptive,"主支线一并施工请关闭地形自适应");
                var ids=new TreeSet<Integer>();var requests=new LinkedHashMap<Integer,RailRequest>();
                requests.put(project.getInt("Active"),previewState.request());ids.add(project.getInt("Active")+1);
                for(var value:project.getList("Routes",10)){
                    var entry=(CompoundTag)value;int id=entry.getInt("Id");
                    if(!linked.contains(id))continue;
                    var reader=new RailClient();reader.savedBase=savedBase;reader.savedPole=savedPole;reader.mapBase=mapBase;
                    var tag=entry.getCompound("Settings");reader.load(tag);
                    require(!reader.terrainAdaptive,"主支线一并施工请关闭地形自适应");
                    requests.put(id,reader.requestFor(RailMapDocument.decode(tag).points()));ids.add(id+1);
                }
                require(ids.size()==linked.size(),"工程缺少关联路径");sendBatch(List.copyOf(RailProjectBindings.resolve(project,requests).values()),ids);
            }catch(IllegalArgumentException ex){feedback(ex.getMessage());}
            return;
        }
        if(terrainAdaptive) {
            if(terrain==null||terrainToken==null||!previewState.request().equals(surveyedRequest)){feedback("请先完成服务端地形勘测并检查分色预览。");return;}
            try{terrain.validate();}catch(IllegalArgumentException ex){feedback(ex.getMessage());return;}
            if(pending!=0)return;
            var mc=Minecraft.getInstance();if(mc.level==null)return;
            pending=++sequence;PacketDistributor.sendToServer(new RailTerrainPackets.Build(pending,terrainToken,mc.level.dimension().location()));return;
        }
        send(0);
    }
    private boolean pavingMaterial(String label,int index) {
        var state=index==0?paving.center():index==1?paving.left():paving.right();
        pavingPicker.setFilter(s->RailPaving.usable(s.getVanillaState()));
        var choice=com.moulberry.axiom.editor.ImGuiHelper.blockStateWidget(pavingPicker,
            (com.moulberry.axiom.custom_blocks.CustomBlockState)(Object)state,label+"材质",8410+index);
        var selected=choice.getVanillaState();
        if(selected==state)return false;
        if(!RailPaving.usable(selected)){feedback("请选择普通非空气方块作为伪装材质");return false;}
        paving=new RailPaving(true,index==0?selected:paving.center(),index==1?selected:paving.left(),index==2?selected:paving.right(),paving.sideWidth());return true;
    }
    private void feedback(String message) {status=message;popup=message;popupRequested=true;}
    private void send(int action) {
        var mc=Minecraft.getInstance();
        if(pending!=0)return;
        if(mc.level==null||mc.getConnection()==null)return;
        if(!mc.getConnection().hasChannel(RailPackets.Command.TYPE)){feedback("服务端未安装此版本 Connected Loft，无法提交铁路施工。");return;}
        var request=action==0?previewState.request():null;
        if(request!=null&&!request.pavingExisting()&&!request.placement().group().equals(RailSpanGroup.EMPTY)){
            var place=request.placement();request=request.placement(new RailPlacement(place.route(),place.bridge(),place.side(),place.group().signed(previewState.plan().spanSignature())));
        }
        pending=++sequence;
        PacketDistributor.sendToServer(new RailPackets.Command(pending,action,mc.level.dimension().location(),request));
    }
    private List<List<V>> otherLines=List.of();
    private CompoundTag renderedProject;
    private RailTemplate renderedBase;
    private void renderOtherRoutes(AxiomWorldRenderContext rc){
        if(project.isEmpty())return;
        if(renderedProject!=project||renderedBase!=mapBase){
            var lines=new ArrayList<List<V>>();
            for(var record:project.getList("Routes",10))try{
                var tag=((CompoundTag)record).getCompound("Settings");var path=mapPath(tag);var axis=mapAxis(tag);var line=new ArrayList<V>();
                int steps=Math.max(1,(int)Math.ceil(path.length()/4));
                for(int i=0;i<=steps;i++)line.add(axis.at(path,path.length()*i/steps));lines.add(line);
            }catch(IllegalArgumentException unfinished){}
            otherLines=lines;renderedBase=mapBase;renderedProject=project;
        }
        if(otherLines.isEmpty())return;
        var pose=rc.poseStack();pose.pushPose();pose.translate(-rc.x(),-rc.y(),-rc.z());
        try{
            var provider=VertexConsumerProvider.shared();var b=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
            for(var line:otherLines)for(int i=1;i<line.size();i++)PreviewLines.line(b,pose.last(),RailPlan.vec(line.get(i-1)),RailPlan.vec(line.get(i)));
            renderLines(provider.build(),.38f,.65f,.88f);
        }finally{AxiomRenderer.setShaderColour(1,1,1,1);pose.popPose();}
    }
    RailMapScene mapScene;
    private void renderMapScene(AxiomWorldRenderContext rc){
        var pose=rc.poseStack();pose.pushPose();pose.translate(-rc.x(),-rc.y(),-rc.z());
        try{
            var provider=VertexConsumerProvider.shared();
            mapScene.layers().forEach((color,segments)->{
                var builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var segment:segments)PreviewLines.line(builder,pose.last(),segment.from(),segment.to());
                renderLines(provider.build(),((color>>16)&255)/255f,((color>>8)&255)/255f,(color&255)/255f);
            });
        }finally{AxiomRenderer.setShaderColour(1,1,1,1);pose.popPose();}
    }
    public void render(AxiomWorldRenderContext rc) {
        if(mapScene!=null){renderMapScene(rc);return;}
        renderOtherRoutes(rc);
        if(previewState.path()==null)return;
        renderFarGuides(rc);
        if(previewState.plan()==null)return;
        var pose=rc.poseStack();pose.pushPose();pose.translate(-rc.x(),-rc.y(),-rc.z());
        try {
            var provider=VertexConsumerProvider.shared();
            BufferBuilder builder;
            builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
            for(var c:previewState.plan().curves) {
                int steps=Math.max(4,(int)Math.ceil(c.getLength()*2));
                Vec3 last=c.getPosition(0);
                for(int i=1;i<=steps;i++){var next=c.getPosition((double)i/steps);PreviewLines.line(builder,pose.last(),last,next);last=next;}
            }
            for(var n:previewState.plan().nodes.values())PreviewLines.line(builder,pose.last(),RailPlan.vec(n.center().sub(n.tangent().mul(.5))),RailPlan.vec(n.center().add(n.tangent().mul(.5))));
            for(var n:previewJunctions().values()){
                var c=RailPlan.vec(n.center());PreviewLines.line(builder,pose.last(),c.add(-.35,0,0),c.add(.35,0,0));
                PreviewLines.line(builder,pose.last(),c.add(0,-.35,0),c.add(0,.35,0));
            }
            var mesh=provider.build();
            renderLines(mesh,.1f,.9f,1);
            if(!previewState.plan().stretchPreview.isEmpty()){
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var cell:previewState.plan().stretchPreview)PreviewLines.box(builder,pose.last(),Vec3.atLowerCornerOf(cell));
                renderLines(provider.build(),.35f,1f,.55f);
            }
            if(!previewState.plan().wires.isEmpty()) {
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var w:previewState.plan().wires)PreviewLines.line(builder,pose.last(),w.from().getBottomCenter(),w.to().getBottomCenter());
                mesh=provider.build();
                renderLines(mesh,1,.8f,.15f);
            }
            if(!previewState.plan().terminalWires.isEmpty()) {
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var w:previewState.plan().terminalWires){
                    var from=previewState.plan().terminalPosition(w.from(),w.fromId());var to=previewState.plan().terminalPosition(w.to(),w.toId());
                    if(from!=null&&to!=null)PreviewLines.line(builder,pose.last(),from,to);
                }
                renderLines(provider.build(),1,.45f,.15f);
            }
            if(blocksPreview&&!previewState.plan().poses.isEmpty()){
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var entry:previewState.plan().poses.entrySet()){
                    var host=entry.getKey();var offset=Vec3.atLowerCornerOf(host);
                    var shape=previewState.plan().blocks.get(host).getShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,host);
                    final var lines=builder;
                    shape.forAllEdges((x,y,z,u,v,w)->PreviewLines.line(lines,pose.last(),entry.getValue().point(new Vec3(x,y,z)).add(offset),entry.getValue().point(new Vec3(u,v,w)).add(offset)));
                }
                renderLines(provider.build(),.65f,.85f,.92f);
            }
            if(!previewState.plan().pwNodes.isEmpty()) {
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var e:previewState.plan().pwNodes.entrySet())for(int i=0;i<e.getValue().ports().size();i++) {
                    var contact=previewState.plan().pwPosition(e.getKey(),i,false);var tension=previewState.plan().pwPosition(e.getKey(),i,true);
                    var motion=previewState.plan().poses.get(e.getKey());var origin=motion==null?e.getKey().getCenter():e.getKey().getCenter().add(motion.dx(),0,motion.dz());
                    PreviewLines.line(builder,pose.last(),origin,contact);
                    if(tension!=null){PreviewLines.line(builder,pose.last(),origin,tension);PreviewLines.line(builder,pose.last(),contact,tension);}
                }
                for(var w:previewState.plan().pwWires) {
                    PreviewLines.line(builder,pose.last(),previewState.plan().pwPosition(w.from(),w.port(),false),previewState.plan().pwPosition(w.to(),w.toPort(),false));
                    var a=previewState.plan().pwPosition(w.from(),w.port(),true);var b=previewState.plan().pwPosition(w.to(),w.toPort(),true);
                    if(a!=null&&b!=null)PreviewLines.line(builder,pose.last(),a,b);
                }
                renderLines(provider.build(),.85f,.5f,1);
            }
            if(!previewState.plan().struts.isEmpty()) {
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var s:previewState.plan().struts)PreviewLines.line(builder,pose.last(),s.from().getCenter().subtract(Vec3.atLowerCornerOf(s.fromFacing().getNormal()).scale(.4)),s.to().getCenter().subtract(Vec3.atLowerCornerOf(s.toFacing().getNormal()).scale(.4)));
                renderLines(provider.build(),.7f,1,.5f);
            }
            if(previewState.plan().hasConflicts()) {
                builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                int shown=0;
                for(var conflict:previewState.plan().conflicts()) {
                    if(shown++>=128)break;
                    PreviewLines.box(builder,pose.last(),Vec3.atLowerCornerOf(conflict.pos()));
                }
                mesh=provider.build();
                cn.axiomroads.loft.AxiomRenderCompat.lines(mesh,1,.15f,.15f,false);
            }
        } finally {AxiomRenderer.setShaderColour(1,1,1,1);pose.popPose();}
    }
    private void renderFarGuides(AxiomWorldRenderContext rc) {
        if(!footprintPreview&&!terrainAdaptive)return;
        var provider=VertexConsumerProvider.shared();var camera=new V(rc.x(),rc.y(),rc.z());
        // World-sized lines are clipped by the projection far plane even without
        // depth testing. Put each camera ray inside it; x/w and y/w stay identical.
        double far=rc.projection().perspectiveFar();double radius=Double.isFinite(far)&&far>1?Math.min(32,far*.25):16;
        float fogStart=com.mojang.blaze3d.systems.RenderSystem.getShaderFogStart(),fogEnd=com.mojang.blaze3d.systems.RenderSystem.getShaderFogEnd();
        try {
            com.mojang.blaze3d.systems.RenderSystem.setShaderFogStart(10000);com.mojang.blaze3d.systems.RenderSystem.setShaderFogEnd(20000);AxiomRenderer.dirtyDynamicUniforms();
            if(footprintPreview) {
                var builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var line:footprint)for(int i=1;i<line.size();i++)farLine(builder,rc,camera,radius,line.get(i-1),line.get(i));
                overlay(provider.build(),.95f,.35f,.8f);
            }
            if(terrainAdaptive&&terrain!=null)for(var kind:RailTerrain.Kind.values()) {
                var builder=provider.begin(VertexFormat.Mode.LINES,DefaultVertexFormat.POSITION_COLOR_NORMAL);
                for(var part:terrain.segments())if(part.kind()==kind) {
                    int steps=Math.max(1,(int)Math.ceil((part.end()-part.start())*2));var prior=previewState.path().at(part.start());
                    for(int i=1;i<=steps;i++){var next=previewState.path().at(part.start()+(part.end()-part.start())*i/steps);farLine(builder,rc,camera,radius,prior,next);prior=next;}
                }
                var rgb=terrainColor(kind);overlay(provider.build(),rgb[0],rgb[1],rgb[2]);
            }
        }finally{com.mojang.blaze3d.systems.RenderSystem.setShaderFogStart(fogStart);com.mojang.blaze3d.systems.RenderSystem.setShaderFogEnd(fogEnd);AxiomRenderer.dirtyDynamicUniforms();AxiomRenderer.setShaderColour(1,1,1,1);}
    }
    private static void farLine(BufferBuilder builder,AxiomWorldRenderContext rc,V camera,double radius,V a,V b) {
        var from=cn.axiomroads.loft.core.FarPreview.project(a,camera,radius);var to=cn.axiomroads.loft.core.FarPreview.project(b,camera,radius);
        if(from.distance(to)>1e-8)PreviewLines.line(builder,rc.poseStack().last(),RailPlan.vec(from),RailPlan.vec(to));
    }
    private static void overlay(MeshData mesh,float r,float g,float b){cn.axiomroads.loft.AxiomRenderCompat.lines(mesh,r,g,b,false);}
    private static float[] terrainColor(RailTerrain.Kind kind) {
        return switch(kind) {case BED->new float[]{.35f,.65f,.85f};case FILL->new float[]{.25f,.85f,.35f};case BRIDGE->new float[]{.1f,.85f,.95f};case CUT->new float[]{1,.55f,.1f};case TUNNEL->new float[]{.65f,.25f,.9f};case UNKNOWN->new float[]{1,.12f,.12f};};
    }
    private RailTerrain.Config terrainConfig(){return new RailTerrain.Config(savedBridge,savedTunnel,clearance[0],savedEarthworks,savedPortal,savedPier,pierSpacing[0],pierMin[0],pierMax[0],pierEmbed[0],overrideSlope?slopeRise[0]:0);}
    private void invalidateSurvey() {
        if(surveyPending!=0&&Minecraft.getInstance().getConnection()!=null&&Minecraft.getInstance().getConnection().hasChannel(RailTerrainPackets.Cancel.TYPE))PacketDistributor.sendToServer(new RailTerrainPackets.Cancel(surveyPending));
        surveyPending=0;surveyedRequest=null;surveyedConfig=null;terrain=null;terrainToken=null;
    }
    private void survey() {
        try {
            var mc=Minecraft.getInstance();require(mc.level!=null,"请先进入世界再勘测");var input=previewState.surveyRequest();
            require(mc.getConnection()!=null&&mc.getConnection().hasChannel(RailTerrainPackets.Survey.TYPE),"服务端需更新到支持地形勘测的版本");
            require(pending==0,"等待当前施工完成");invalidateSurvey();surveyedConfig=terrainConfig();surveyedConfig.validate(input);surveyedRequest=input;
            surveyedLevel=mc.level;surveyPending=++sequence;PacketDistributor.sendToServer(new RailTerrainPackets.Survey(surveyPending,mc.level.dimension().location(),input,surveyedConfig));
            terrainUpdated=true;
        }catch(IllegalArgumentException ex){feedback(ex.getMessage());}
    }
    private void captureTerrain(String slot) {
        try {
            saveTemplate(slot,RailClipboard.capture());
        }catch(IllegalArgumentException ex){feedback("保存失败："+ex.getMessage());}
    }
    String mapTemplate(String slot,boolean fromBase){
        loadTemplates();
        var input=fromBase?savedBase:RailClipboard.capture();
        require(input!=null,"轨基槽为空，请先在 Axiom 中复制模板");
        if(fromBase&&slot.equals("Pole")&&input.seeds().stream().noneMatch(RailPortalSpan::contact)){
            if(savedPole==null)throw new IllegalArgumentException("轨基里没有腕臂或端子。请复制网架，再点「保存剪贴板网架」");
            var contacts=savedPole.seeds().stream().filter(RailPortalSpan::contact).count();
            require(contacts>0,"已存轨基和网架都缺少腕臂或端子");
            return status="轨基仅用于铺轨，已使用已保存网架（"+contacts+" 个腕臂或端子）";
        }
        return saveTemplate(slot,input);
    }
    private String saveTemplate(String slot,RailTemplate source){
        var template=slot.equals("Base")?source.longitudinal():source;
        if(slot.equals("Pole"))template=source.overhead();
        else require(source.seeds().stream().anyMatch(part->part.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock),"轨基需要至少一个轨道参考标记");
        if(List.of("Earthworks","Portal","Pier").contains(slot))RailTerrainWorks.validate(template);
        var slots=templateSlots();slots.put(slot,template);
        try{persistTemplates(slots);}catch(IOException ex){throw new IllegalArgumentException("写入模板失败："+ex.getMessage(),ex);}
        setTemplate(slot,template);if(slot.equals("Base"))mapBase=template;
        invalidateSurvey();
        return status="已保存"+templateLabel(slot.equals("Pole")?"网架":slot.equals("Base")?"轨基":slot,template);
    }
    private void setTemplate(String slot,RailTemplate t) {
        switch(slot){case "Base"->savedBase=t==null?null:t.longitudinal();case "Pole"->savedPole=t;case "Bridge"->savedBridge=t;case "Tunnel"->savedTunnel=t;case "Earthworks"->savedEarthworks=t;case "Portal"->savedPortal=t;case "Pier"->savedPier=t;default->throw new IllegalArgumentException("未知模板槽位");}
    }
    private Map<String,RailTemplate> templateSlots() {
        var result=new LinkedHashMap<String,RailTemplate>();var slots=new RailTemplate[]{savedBase,savedPole,savedBridge,savedTunnel,savedEarthworks,savedPortal,savedPier};
        for(int i=0;i<slots.length;i++)if(slots[i]!=null)result.put(RailPresets.SLOTS.get(i),slots[i]);return result;
    }
    private static Path presetDirectory(){return templateFile().resolveSibling("presets");}
    private void listPresets(){try{presetFiles=RailPresets.list(presetDirectory());int selected=presetFiles.indexOf(presetName.get());presetIndex.set(Math.max(0,selected));if(!presetsListed&&selected<0&&!presetFiles.isEmpty())presetName.set(presetFiles.getFirst());presetsListed=true;}catch(IOException ex){feedback("读取预设目录失败："+ex.getMessage());}}
    private boolean terrainOptions() {
        boolean changed=false;
        float width=Math.min(430,Math.max(260,ImGui.getIO().getDisplaySizeX()*.32f));
        ImGui.setNextWindowPos(Math.max(0,ImGui.getIO().getDisplaySizeX()-width-18),80,imgui.moulberry92.flag.ImGuiCond.FirstUseEver);
        ImGui.setNextWindowSize(width,Math.max(240,ImGui.getIO().getDisplaySizeY()-160),imgui.moulberry92.flag.ImGuiCond.FirstUseEver);
        if(ImGui.begin("地形适配与模板预设###ACL_Terrain")) {
            var slots=templateSlots();String[] labels={"普通路基","独立网架","桥梁","隧道","护坡单元（东填／西挖）","隧道口","桥柱"};
            for(int i=0;i<RailPresets.SLOTS.size();i++) {
                String key=RailPresets.SLOTS.get(i);var t=slots.get(key);ImGui.pushID(key);
                if(ImGui.button("从剪贴板保存 "+labels[i])){captureTerrain(key);changed=true;}
                if(t!=null){ImGui.sameLine();if(ImGui.button("清除此槽")){setTemplate(key,null);invalidateSurvey();try{persistTemplates();}catch(IOException ex){feedback(ex.getMessage());}changed=true;}}
                ImGui.textWrapped(templateLabel(labels[i],t));
                if(t!=null&&savedBase!=null&&!key.equals("Base")&&!key.equals("Pole"))try{var a=RailTerrain.alignment(savedBase,t);ImGui.textWrapped(String.format(Locale.ROOT,"自动对齐：横向 %+.2f / 高度 %+.2f",a.lateral(),a.height()));}catch(IllegalArgumentException ex){ImGui.textWrapped(ex.getMessage());}
                if(t!=null&&key.equals("Earthworks"))for(boolean fill:new boolean[]{true,false}) {
                    var unit=RailEarthworks.unit(t,fill);if(!unit.seeds().isEmpty())ImGui.textWrapped((fill?"填方":"挖方")+(overrideSlope?"外扩：每升／降 "+slopeRise[0]+" 格向外 1 格":unit.fallback()?"模板未提供斜率：默认每升／降 1 格向外 1 格":"单元续接：每层 "+unit.rise()+" 格高，向外 "+unit.run()+" 格"));
                }
                ImGui.popID();
            }
            ImGui.separator();
            changed|=ImGui.sliderInt("轨上净空（格）",clearance,4,16);
            if(ImGui.checkbox("指定护坡外扩比例",overrideSlope)){overrideSlope=!overrideSlope;changed=true;}
            if(overrideSlope)changed|=ImGui.sliderInt("每升／降几格向外 1 格",slopeRise,1,16);
            changed|=ImGui.sliderInt("桥柱间隔（米）",pierSpacing,1,256);
            changed|=ImGui.sliderInt("桥柱最小高度（格）",pierMin,0,384);
            changed|=ImGui.sliderInt("桥柱最大高度（格）",pierMax,1,384);
            if(pierMin[0]>pierMax[0]){pierMax[0]=Math.max(1,pierMin[0]);changed=true;}
            changed|=ImGui.sliderInt("桥柱插入地表（格）",pierEmbed,0,64);
            ImGui.textWrapped("护坡单元东填、西挖，按地形镜像。");
            ImGui.textWrapped("洞门 +Z 朝洞内。桥柱高度从轨基算起。");
            if(changed)invalidateSurvey();
            if(terrainAdaptive) {
                if(ImGui.button("服务端勘测并预览")){surveyRequested=true;changed=true;}
                ImGui.sameLine();if(ImGui.button("取消／清除勘测")){invalidateSurvey();changed=true;}
                if(surveyPending!=0)ImGui.textWrapped("正在分批加载区块并读取地形高度……");
                if(terrain!=null){ImGui.textWrapped(terrain.summary());int n=0;for(var part:terrain.segments()){if(n++>=24)break;ImGui.textWrapped(String.format(Locale.ROOT,"%.0f～%.0fm：%s",part.start(),part.end(),RailTerrain.label(part.kind())));}}
                ImGui.textWrapped("青 桥梁　紫 隧道　蓝 路基　橙 挖方　绿 填方");
                ImGui.textWrapped("提交使用本次勘测结果。");
            }
            ImGui.separator();ImGui.text("可分享的模板预设");
            if(!presetsListed)listPresets();
            if(!presetFiles.isEmpty()&&ImGui.combo("已保存预设",presetIndex,presetFiles.toArray(String[]::new)))presetName.set(presetFiles.get(presetIndex.get()));
            ImGui.inputText("预设文件名",presetName);
            if(ImGui.button("保存／更新预设"))try{var settings=new CompoundTag();save(settings);settings.remove("RailAnchors");settings.remove("RailExisting");settings.remove(RailProject.KEY);RailPresets.save(presetDirectory(),presetName.get(),new RailPresets.Data(templateSlots(),settings));listPresets();status="已保存全部模板与参数："+presetName.get()+".snbt";}catch(IOException|IllegalArgumentException ex){feedback("保存预设失败："+ex.getMessage());}
            ImGui.sameLine();
            if(ImGui.button("读取预设"))try {
                var data=RailPresets.load(presetDirectory(),presetName.get());
                for(var key:RailPresets.SLOTS)setTemplate(key,data.templates().get(key));
                anchors=RailAnchors.NONE;if(!data.settings().isEmpty())load(data.settings());
                invalidateSurvey();persistTemplates();changed=true;status="已载入预设："+presetName.get()+"；可替换单个槽位再保存更新";
            }catch(IOException|IllegalArgumentException ex){feedback("读取预设失败："+ex.getMessage());}
            if(ImGui.button("刷新文件列表"))listPresets();
            ImGui.sameLine();if(ImGui.button("打开预设目录"))try{Files.createDirectories(presetDirectory());net.minecraft.Util.getPlatform().openPath(presetDirectory());}catch(IOException ex){feedback(ex.getMessage());}
            ImGui.textWrapped("分享 .snbt 文件即可；可文本编辑模板方块和参数，或载入后替换槽位再保存。目录："+presetDirectory());
            if(!status.isEmpty())ImGui.textWrapped(status);
            if(previewState.plan()!=null)for(var note:previewState.plan().notices.stream().limit(10).toList())ImGui.textWrapped(note);
        }
        ImGui.end();return changed;
    }
    private static void renderLines(MeshData mesh,float r,float g,float b) {
        cn.axiomroads.loft.AxiomRenderCompat.lines(mesh,r,g,b,true);
    }
    private static String templateLabel(String kind,RailTemplate t) {return t==null?kind+"：未保存":kind+"："+t.name()+" / 宽 "+t.width()+" / 长 "+t.depth()+" / "+t.seeds().size()+" 方块";}
    private void capture(boolean pole) {
        try{mapTemplate(pole?"Pole":"Base",false);}catch(IllegalArgumentException ex){feedback("保存失败："+ex.getMessage());}
    }
    private static Path templateFile() {return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("axiom-connected-loft/rail-templates.nbt");}
    public CompoundTag takeRestoredSettings(){var t=restoredSettings;restoredSettings=null;return t;}
    private void captureAnchor(boolean start) {
        try {
            var mc=Minecraft.getInstance();require(mc.level!=null&&mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult,"请先将准星对准轨道末端节点");
            var hit=(net.minecraft.world.phys.BlockHitResult)mc.hitResult;var anchor=RailAnchors.capture(mc.level,hit.getBlockPos());
            anchors=start?new RailAnchors(anchor,anchors.end()):new RailAnchors(anchors.start(),anchor,anchors.seam());
            if(start)grade[0]=(float)(anchor.tangent().y()/anchor.tangent().horizontal()*1000);
            status="已读取"+(start?"起点":"终点")+"约束";
        }catch(IllegalArgumentException ex){feedback(ex.getMessage());}
    }
    private void saveAlignment(GizmoList gizmos) {
        try {
            require(gizmos.size()>=2,"至少放置两个钢笔点后保存线路");
            var tag=new CompoundTag();save(tag);tag.putBoolean("ConnectedLoftRail",true);tag.putInt("ConnectedLoftShape",2);tag.putInt("CurveType",4);
            var points=new net.minecraft.nbt.ListTag();for(var g:gizmos.getGizmos()){var p=g.getTargetPosition();var n=new CompoundTag();n.putInt("X",p.getX());n.putInt("Y",p.getY());n.putInt("Z",p.getZ());points.add(n);}tag.put("PathPoints",points);
            var level=Minecraft.getInstance().level;if(level!=null)tag.putString("RailDimension",level.dimension().location().toString());
            var file=templateFile().resolveSibling("rail-alignment.nbt");Files.createDirectories(file.getParent());
            var temp=Files.createTempFile(file.getParent(),"alignment-",".nbt");try{NbtIo.writeCompressed(tag,temp);Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(temp);}
            status="已保存线路参数和绝对坐标钢笔点（一个存档槽）";
        }catch(IOException|IllegalArgumentException ex){feedback("保存线路失败："+ex.getMessage());}
    }
    private void loadAlignment() {
        try {
            var tag=NbtIo.readCompressed(templateFile().resolveSibling("rail-alignment.nbt"),NbtAccounter.create(8*1024*1024));
            var level=Minecraft.getInstance().level;require(level!=null&&tag.getString("RailDimension").equals(level.dimension().location().toString()),"保存线路的维度与当前维度不同");
            RailAlignmentIO.load(tag.getCompound("RailAlignment"));require(tag.getList("PathPoints",10).size()>=2&&tag.getList("PathPoints",10).size()<=16,"保存的钢笔点数量无效");
            restoredSettings=tag;status="已重开保存线路；模板仍使用当前轨基／网架模板";
        }catch(IOException|IllegalArgumentException ex){feedback("重开线路失败："+ex.getMessage());}
    }
    private void persistTemplates() throws IOException { persistTemplates(templateSlots()); }
    private void persistTemplates(Map<String,RailTemplate> slots) throws IOException {
        var tag=new CompoundTag();for(var e:slots.entrySet())tag.put(e.getKey(),e.getValue().save());
        var file=templateFile();Files.createDirectories(file.getParent());
        var temp=Files.createTempFile(file.getParent(),"templates-",".nbt");
        try {NbtIo.writeCompressed(tag,temp);try{Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException ex){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}}
        finally {Files.deleteIfExists(temp);}
    }
    private void loadTemplates() {
        if(templatesLoaded)return;templatesLoaded=true;
        var file=templateFile();if(!Files.isRegularFile(file))return;
        try {var tag=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());if(tag.isEmpty())return;var data=RailPresets.decode(tag);for(var e:data.templates().entrySet())setTemplate(e.getKey(),e.getValue());}
        catch(IOException|IllegalArgumentException ex){status="已保存的铁路模板无法读取，请重新复制保存："+ex.getMessage();}
    }
    public void save(CompoundTag t) {if(laneLevel!=null)t.putDouble(RailLaneLevel.Y,laneLevel);else t.remove(RailLaneLevel.Y);t.putBoolean("RailTrackAxis",trackAxis);if(!project.isEmpty())t.put(RailProject.KEY,project.copy());if(existing.active())t.put("RailExisting",existing.save());if(existing.active()&&existingBed)t.putBoolean("RailExistingBed",true);else t.remove("RailExistingBed");if(!spanGroup.equals(RailSpanGroup.EMPTY))t.put("RailSpanGroup",spanGroup.save());t.put("RailBridgeFine",new RailPlacement(RailExistingRoute.EMPTY,bridgeOptions(),mastSide).save());t.putInt("RailSelectedBend",alignment.selected[0]);t.putBoolean("RailOverrideSlope",overrideSlope);t.putInt("RailSlopeRise",slopeRise[0]);t.putInt("RailPierSpacing",pierSpacing[0]);t.putInt("RailPierMin",pierMin[0]);t.putInt("RailPierMax",pierMax[0]);t.putInt("RailPierEmbed",pierEmbed[0]);t.putBoolean("RailClearVegetation",clearVegetation);t.putInt("RailVegetationMargin",vegetationMargin[0]);t.putInt("RailVegetationAbove",vegetationAbove[0]);t.put("RailAnchors",anchors.save());t.put("RailAlignment",RailAlignmentIO.save(alignment.spec(grade[0])));t.putBoolean("RailPaving",paving.enabled());t.putInt("RailPavingWidth",paving.sideWidth());t.put("RailPavingCenter",net.minecraft.nbt.NbtUtils.writeBlockState(paving.center()));t.put("RailPavingLeft",net.minecraft.nbt.NbtUtils.writeBlockState(paving.left()));t.put("RailPavingRight",net.minecraft.nbt.NbtUtils.writeBlockState(paving.right()));t.putBoolean("RailRepair",repair);t.putBoolean("RailTunnel",tunnel);t.putFloat("RailSpan",span[0]);t.putFloat("RailGrade",grade[0]);t.putFloat("RailCant",cant[0]);t.putBoolean("RailSnap",snap);t.putBoolean("RailOverrideGrade",overrideGrade);t.putBoolean("RailWires",wires);t.putBoolean("RailSeparatePoles",separatePoles);t.putInt("RailPoleHeight",poleHeight[0]);t.putBoolean("RailFootprintPreview",footprintPreview);t.putBoolean("RailBlocksPreview",blocksPreview);t.putBoolean("RailTerrainAdaptive",terrainAdaptive);t.putInt("RailTerrainClearance",clearance[0]);}
    public void load(CompoundTag t) {
        existingBed=t.contains("RailExisting")&&t.getBoolean("RailExistingBed");
        laneLevel=RailLaneLevel.get(t);trackAxis=t.getBoolean("RailTrackAxis");spanGroup=RailSpanGroup.load(t.getCompound("RailSpanGroup"));project=RailProject.load(t.getCompound(RailProject.KEY));existing=RailExistingRoute.load(t.getList("RailExisting",10));
        var placement=RailPlacement.editorSettings(t.getCompound("RailBridgeFine"));mastSide=placement.side();var bridge=placement.bridge();bridgeFine=bridge.enabled();setback[0]=(float)bridge.setback();along[0]=(float)bridge.along();lateral[0]=(float)bridge.lateral();bridgeYaw[0]=(float)bridge.yaw();lockLeft=bridge.lockLeft();precisePW=bridge.precise();
        restoredSettings=null;alignment.saveRequested=false;alignment.loadRequested=false;
        alignment.selected[0]=t.contains("RailSelectedBend")?Math.clamp(t.getInt("RailSelectedBend"),1,14):1;
        overrideSlope=t.getBoolean("RailOverrideSlope");
        slopeRise[0]=t.contains("RailSlopeRise")?Math.clamp(t.getInt("RailSlopeRise"),1,16):1;
        pierSpacing[0]=t.contains("RailPierSpacing")?Math.clamp(t.getInt("RailPierSpacing"),1,256):24;
        pierMin[0]=t.contains("RailPierMin")?Math.clamp(t.getInt("RailPierMin"),0,384):2;
        pierMax[0]=t.contains("RailPierMax")?Math.clamp(t.getInt("RailPierMax"),Math.max(1,pierMin[0]),384):64;
        pierEmbed[0]=t.contains("RailPierEmbed")?Math.clamp(t.getInt("RailPierEmbed"),0,64):2;

        clearVegetation=t.getBoolean("RailClearVegetation");vegetationMargin[0]=t.contains("RailVegetationMargin")?Math.clamp(t.getInt("RailVegetationMargin"),0,8):2;vegetationAbove[0]=t.contains("RailVegetationAbove")?Math.clamp(t.getInt("RailVegetationAbove"),0,32):8;
        try{anchors=RailAnchors.load(t.getCompound("RailAnchors"));}catch(IllegalArgumentException ex){anchors=RailAnchors.NONE;}
        if(t.contains("RailAlignment"))try{alignment.load(RailAlignmentIO.load(t.getCompound("RailAlignment")));}catch(IllegalArgumentException ex){status="保存的定线设置无效："+ex.getMessage();}
        if(t.contains("RailPavingCenter"))try {
            var lookup=net.minecraft.core.registries.BuiltInRegistries.BLOCK.asLookup();
            pavingWidth[0]=Math.clamp(t.getInt("RailPavingWidth"),1,4);
            paving=new RailPaving(t.getBoolean("RailPaving"),net.minecraft.nbt.NbtUtils.readBlockState(lookup,t.getCompound("RailPavingCenter")),net.minecraft.nbt.NbtUtils.readBlockState(lookup,t.getCompound("RailPavingLeft")),net.minecraft.nbt.NbtUtils.readBlockState(lookup,t.getCompound("RailPavingRight")),pavingWidth[0]);
        }catch(IllegalArgumentException ex){paving=RailPaving.OFF;}
        repair=t.getBoolean("RailRepair");tunnel=t.getBoolean("RailTunnel");
        span[0]=finite(t.getFloat("RailSpan"),16,4,48);grade[0]=finite(t.getFloat("RailGrade"),0,-70,70);cant[0]=finite(t.getFloat("RailCant"),0,-15,15);
        snap=t.getBoolean("RailSnap");overrideGrade=t.getBoolean("RailOverrideGrade");wires=!t.contains("RailWires")||t.getBoolean("RailWires");footprintPreview=!t.contains("RailFootprintPreview")||t.getBoolean("RailFootprintPreview");blocksPreview=!t.contains("RailBlocksPreview")||t.getBoolean("RailBlocksPreview");terrainAdaptive=t.getBoolean("RailTerrainAdaptive");clearance[0]=t.contains("RailTerrainClearance")?Math.clamp(t.getInt("RailTerrainClearance"),4,16):8;
        separatePoles=t.getBoolean("RailSeparatePoles");poleHeight[0]=Math.clamp(t.getInt("RailPoleHeight"),-32,32);
    }
    private static float finite(float f,float fallback,float min,float max) {return Float.isFinite(f)&&f>=min&&f<=max?f:fallback;}
}
