package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.*;
import cn.axiomroads.loft.core.RailMapGeometry.*;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.joml.Quaternionf;
import org.lwjgl.glfw.GLFW;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import java.util.function.*;

/** Full-screen railway drafting. Drawing never constructs a RailPlan or mutates the world. */
public final class RailMapScreen extends Screen {
    private static final String[] TABS={"点","平面","纵断","文件","网架","股道"};
    record TrackPair(BlockPos a,BlockPos b){
        static TrackPair of(BlockPos a,BlockPos b){return a.compareTo(b)<0?new TrackPair(a,b):new TrackPair(b,a);}
    }
    public interface Host {
        void apply(CompoundTag settings,boolean survey);
        CompoundTag continueDraft(CompoundTag draft);
        CompoundTag branchDraft(CompoundTag draft,BlockPos pos,int turn,V forward);
        default CompoundTag branchDraft(CompoundTag draft,RailAnchors.Anchor anchor,int turn){return branchDraft(draft,anchor.pos(),turn,anchor.tangent());}
        RailPath path(CompoundTag settings);
        void buildSelected(CompoundTag draft,String ids);
        default CompoundTag continueRow(CompoundTag draft,List<RailAnchors.Anchor> row,boolean finish){throw new IllegalStateException("请先选择轨基模板");}
        default CompoundTag overhead(CompoundTag draft,RailExistingRoute route){throw new IllegalStateException("缺少网架模板");}
        default void buildCivil(CompoundTag draft,String ids){throw new IllegalStateException("未连接施工工具");}
        default CompoundTag groupOverhead(CompoundTag draft,String ids,RailTrackView tracks){throw new IllegalStateException("未连接施工工具");}
        default CompoundTag endpointOverhead(CompoundTag draft,List<BlockPos> ends,RailTrackView tracks){throw new IllegalStateException("未连接施工工具");}
        default RailMapAxis axis(CompoundTag tag){return RailMapAxis.ZERO;}
        default RailPlan civilDesign(CompoundTag tag){throw new IllegalStateException("请选择单线轨基");}
        default List<List<V>> continuationLines(CompoundTag tag){return List.of();}
        default CompoundTag designOverheadDraft(CompoundTag draft,String ids){throw new IllegalStateException("缺少网架");}
        default RailPlan previewOverhead(CompoundTag draft){throw new IllegalStateException("缺少网架");}
        default String saveTemplate(String slot,boolean fromBase){throw new IllegalStateException("模板不可用");}
        default void axiomScene(RailMapScene scene){}
        void refresh(); void build(); void undo(); void redo();
        String feedback(); List<RailTerrain.Segment> segments(); double[] bounds();
        List<RailPlan.Conflict> conflicts();
        default RailPlan checkedPlan(){return null;}
        void closed(CompoundTag draft);
    }
    private final Host host;private final RailMapDocument doc;private final RailMapTiles tiles;
    private double[] routeBounds;
    private RailMapAxis mapAxis=RailMapAxis.ZERO;
    private View view;private List<Key> visible=List.of(),colorTiles=List.of();private RailPath path;
    private Map<Integer,List<V>> inactiveLines=Map.of();
    private final Map<Integer,List<RailMapPoint>> handles=new TreeMap<>();
    private final LinkedHashSet<RailMapPoint> selection=new LinkedHashSet<>();
    private final LinkedHashSet<BlockPos> surveyEnds=new LinkedHashSet<>();
    private List<CompoundTag> copiedSections=List.of();
    private V copyOrigin;
    private double pointerX,pointerY;
    private List<RailMapPoint> moving=List.of();
    private RailMapDrag drag;
    private V previewDelta;
    private final List<List<V>> dragLines=new ArrayList<>();
    private String dragError="";
    private boolean leftAltHeld;
    private final Map<Integer,NavigableMap<Double,RailAnchors.Anchor>> anchorCache=new HashMap<>();
    private int anchorRevision=-1,angleStep,dragFrame=-1;
    private boolean headingScrolled,dialOpen;
    private int xaeroMix;
    private int trackRadius;
    private final RailMapProbe probe;
    private int baseK,deleteLane=-1;
    private List<List<V>> existingLines=List.of();
    private List<List<V>> continuedRails=List.of();
    private List<V> invalidTransition=List.of();
    private final RailMapTracks trackCache=new RailMapTracks();
    private List<V> menuTrack=List.of();
    private NodePick extendFrom;
    private record NodePick(int lane,RailAnchors.Anchor anchor,V baseline){
        V drawingOrigin(){return new V(anchor.center().x(),baseline.y(),anchor.center().z());}
    }
    private RailMapScene projectScene;
    private RailPlan draftOverhead;
    private int overheadRevision=-1;
    private void keepView(CompoundTag next){var previous=view;switchDraft(next);view=previous;}
    private void activate(int id){
        if(id==doc.activeId())return;
        var previous=view;var picks=List.copyOf(selection);
        doc.navigate(RailProject.slot(settings(),id,false));syncDraft();view=previous;selection.addAll(picks);
    }
    private void newLane(){
        var draft=settings();
        if(!doc.state().points().isEmpty())draft=RailProject.slot(draft,0,true);
        draft.putBoolean("RailTrackAxis",true);
        draft.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.nodes(0)));
        draft.putBoolean("RailSnap",false);draft.putFloat("RailGrade",0);draft.putBoolean("RailOverrideGrade",false);keepView(draft);selected=-1;drawing=true;
        message="左键放置起点";
    }
    private void alignStoredPoints(CompoundTag draft){
        for(var route:RailProject.routes(draft).values()){
            var y=RailLaneLevel.get(route);
            if(y!=null&&!route.contains("RailExisting"))RailLaneLevel.set(route,y,host.axis(route));
        }
    }
    private Double defaultLaneLevel(CompoundTag draft){
        var shared=RailLaneLevel.get(draft.getCompound(RailProject.KEY));
        if(shared!=null)return shared;
        for(var route:RailProject.routes(draft).values()){
            if(route.contains("RailExisting"))continue;
            var level=RailLaneLevel.get(route);if(level!=null)return level;
            var points=RailMapDocument.decode(route).points();
            if(!points.isEmpty())return points.getFirst().y()+host.axis(route).height();
        }
        return null;
    }
    private void firstLanePoint(V at){
        var draft=settings();Double surface=defaultLaneLevel(draft);
        if(surface==null){
            var ground=tiles.exactGround((int)Math.floor(at.x()),(int)Math.floor(at.z()));
            RailPath.require(ground!=RailMapGeometry.UNKNOWN,"P1 地面尚无记录，请加载此处地表或在股道页填写轨面 Y");
            surface=ground+1d;
        }
        var project=draft.getCompound(RailProject.KEY);project.putDouble(RailLaneLevel.Y,surface);draft.put(RailProject.KEY,project);
        RailProject.points(draft,at,at);draft.getList("PathPoints",Tag.TAG_COMPOUND).remove(1);
        draft.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.nodes(0)));
        RailLaneLevel.set(draft,surface,host.axis(draft));
        doc.switchRoute(draft);selected=0;firstY=doc.state().points().getFirst().y();drawing=true;
        message="工程轨面 Y "+fmt(surface);rebuild();
    }
    private void setLaneLevel(double surface){
        RailPath.require(Double.isFinite(surface)&&surface>=minecraft.level.getMinBuildHeight()&&surface<minecraft.level.getMaxBuildHeight(),"轨面超出世界高度");
        var before=settings();var next=before.copy();var project=next.getCompound(RailProject.KEY);
        project.putDouble(RailLaneLevel.Y,surface);next.put(RailProject.KEY,project);
        var changed=new LinkedHashSet<Integer>();
        for(var entry:RailProject.routes(next).entrySet()){
            var route=entry.getValue();if(route.contains("RailExisting"))continue;
            var anchors=RailAnchors.load(route.getCompound("RailAnchors"));String key=entry.getKey().toString();
            if(anchors.start()!=null&&!project.getCompound("Parents").contains(key)||anchors.end()!=null&&!project.getCompound("EndParents").contains(key)){
                throw new IllegalArgumentException("第 "+(entry.getKey()+1)+" 股绑定了实轨高程，无法整组改高");
            }
            RailLaneLevel.set(route,surface,host.axis(route));changed.add(entry.getKey());
        }
        RailProjectBindings.update(before,next,changed,host::civilDesign,id->invalidLane=id);
        keepView(next);message="各股轨面 Y "+fmt(surface);
    }
    private CompoundTag lastProject;
    private List<V> polyline=List.of();private String geometryError="",message="";
    private int panel,mapX,mapY,mapW,mapH,profileY,profileH,tab,selected=-1,revision=-1,applied=-1;
    private boolean drawing,sidebar;private int sidebarScroll;private long lastGeometry;
    private int contour=10,gradeIndex;private double firstY,gradeStation=100,nextGrade,vertical=40,legLength=100,legAngle=30;
    private String fileName="我的线路";private List<String> files=List.of();private int fileIndex;
    private Button buildButton;private EditBox nameBox,radiusBox;private int conflictIndex;
    record ReturnView(CompoundTag draft,RailMapDocument document,View view,int tab,int selected,boolean drawing,boolean snapping,List<RailMapPoint> selection){}
    public RailMapScreen(CompoundTag initial,Host host){this(initial,host,null);}
    RailMapScreen(CompoundTag initial,Host host,ReturnView resume) {
        super(Component.literal("二维铁路定线"));this.host=host;tab=5;
        var draft=initial.copy();if(resume==null)alignStoredPoints(draft);
        if(draft.getList("PathPoints",Tag.TAG_COMPOUND).isEmpty()&&!draft.contains("RailExisting"))draft.putBoolean("RailTrackAxis",true);
        doc=resume==null?new RailMapDocument(draft):resume.document();
        doc.onGeometryChange(this::reconnect);tiles=new RailMapTiles();baseK=Math.floorMod(initial.getCompound(RailProject.KEY).getInt("BaseK"),256);
        var project=initial.getCompound(RailProject.KEY);
        laneSpacing=project.contains("LaneSpacing")?Math.clamp(project.getDouble("LaneSpacing"),2,32):5;
        xaeroMix=project.contains("XaeroMix")?Math.clamp(project.getInt("XaeroMix"),0,100):65;
        probe=new RailMapProbe(tiles);
        trackRadius=readTrackRadius(project);
        double[] limits;try{limits=host.bounds();}catch(RuntimeException ex){limits=new double[]{-3,3};}routeBounds=limits;
        var mc=Minecraft.getInstance();firstY=mc.player==null?64.5:Math.floor(mc.player.getY())+.5;
        var p=doc.state().points();if(!p.isEmpty()){firstY=p.getFirst().y();selected=p.size()>2?Math.clamp(initial.getInt("RailSelectedBend"),1,p.size()-2):0;}
        double x=p.isEmpty()?mc.player.getX():p.getFirst().x(),z=p.isEmpty()?mc.player.getZ():p.getFirst().z();view=new View(x,z,1);drawing=p.isEmpty()||branchDrawing();
        if(resume!=null){view=resume.view();tab=resume.tab();selected=resume.selected();drawing=resume.drawing();snapLanes=resume.snapping();selection.addAll(resume.selection());}
        restoreOverhead(draft);
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){} // No world blur or panorama.
    @Override protected void init() {
        closeMenu();
        if(scene){
            button("返回二维图",8,8,108,()->{scene=false;rebuild();});
            if(spanIndex>=0){
                int count=diagnosticPlan.contactSpans.size();
                button("上一跨",8,54,62,()->sceneSpan(Math.floorMod(spanIndex-1,count)));
                button("下一跨",74,54,62,()->sceneSpan((spanIndex+1)%count));
                button("最大偏差跨",140,54,86,()->sceneSpan(diagnosticPlan.worstSpan));
            }
            button("在 Axiom 中查看",120,8,118,()->{
                RailMapBridge.remember(new ReturnView(settings(),doc.forPreviewReturn(),view,tab,selected,drawing,snapLanes,List.copyOf(selection)));
                host.axiomScene(projectScene);minecraft.setScreen(null);
            });
            if(applied==doc.revision()&&settings().contains("RailExisting"))button(settings().getBoolean("RailExistingBed")?"确认补铺":"确认架网",242,8,84,host::build);
            return;
        }
        panel=Math.min(224,Math.max(178,width/4));mapX=panel+8;mapY=53;mapW=Math.max(32,width-mapX-8);
        profileH=tab==5||tab==4?0:Math.min(130,Math.max(72,height/4));profileY=height-profileH-43;mapH=Math.max(32,profileY-mapY-6);
        int toolW=(width-36)/6;
        button("仅存草稿",8,7,toolW,()->onClose());
        button("应用返回",12+toolW,7,toolW,()->{if(apply(false))onClose();});
        button("勘测检查",16+toolW*2,7,toolW,()->apply(true));
        buildButton=button("施工",20+toolW*3,7,toolW,()->{if(applied!=doc.revision()){message="线路有未应用修改，请先点击勘测检查";return;}host.build();});
        button("施工撤销",24+toolW*4,7,toolW,host::undo);button("施工重做",28+toolW*5,7,toolW,host::redo);
        int mixWidth=Math.clamp(mapW/5,58,110);
        int navW=Math.max(16,(mapW-2*mixWidth-20)/4);
        button(navW<38?"全图":"全工程",mapX,31,navW,this::fit);
        button(navW<38?"定位":"定位人",mapX+navW+4,31,navW,()->{if(minecraft.player!=null)view=new View(minecraft.player.getX(),minecraft.player.getZ(),view.scale());});
        button(navW<48?"三维":"三维总览",mapX+(navW+4)*2,31,navW,this::openScene);
        button("远处",mapX+(navW+4)*3,31,navW,()->{probe.refresh();tiles.refresh(visible,true);});
        int range=RailTrackScan.MAX-RailTrackScan.MIN;
        var slider=addRenderableWidget(new AbstractSliderButton(mapX+(navW+4)*4,31,mixWidth,20,
            Component.literal("实轨 "+trackRadius+"格"),(trackRadius-RailTrackScan.MIN)/(double)range){
            protected void updateMessage(){setMessage(Component.literal("实轨 "+trackRadius+"格"));}
            protected void applyValue(){trackRadius=RailTrackScan.snapRadius(RailTrackScan.MIN+(int)Math.round(value*range));}
        });
        slider.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("以地图中心为圆心，探测半径 128～1024 格")));
        addRenderableWidget(new AbstractSliderButton(mapX+mapW-mixWidth,31,mixWidth,20,Component.literal("Xaero "+xaeroMix+"%"),xaeroMix/100d){
            protected void updateMessage(){setMessage(Component.literal("Xaero "+Math.round(value*100)+"%"));}
            protected void applyValue(){xaeroMix=(int)Math.round(value*100);}
        });
        for(int i=0;i<6;i++){final int t=i;button(TABS[i],8+i*(panel-8)/6,34,(panel-12)/6,()->{tab=t;sidebarScroll=0;rebuild();});}
        radiusBox=null;sidebar=true;switch(tab){case 0->pointOptions();case 1->alignmentOptions();case 2->gradeOptions();case 3->fileOptions();case 4->bridgeOptions();default->laneOptions();}sidebar=false;
    }
    private void rebuild(){clearWidgets();init();}
    private Button button(String title,int x,int y,int w,Runnable action){
        if(sidebar)y-=sidebarScroll;
        var b=addRenderableWidget(new Button(x,y,w,20,Component.literal(title),unused->{
            try{action.run();}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").debug("二维地图操作失败 {}",title,e);message=Objects.toString(e.getMessage(),"操作失败");}
        },java.util.function.Supplier::get){
            @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial){
                int left=getX(),top=getY();
                boolean hot=isHoveredOrFocused()&&active;
                int color=!active?0xff282a2e:hot?0xff475469:0xff373a40;
                g.fill(left,top,left+getWidth(),top+getHeight(),color);
                if(title.equals(TABS[tab]))g.fill(left,top+18,left+getWidth(),top+20,0xff92b5d8);
                if(hot)g.renderOutline(left,top,getWidth(),getHeight(),0xff91b7dc);
                boolean danger=title.equals("删除")||title.equals("确认删");
                g.drawCenteredString(font,getMessage(),left+getWidth()/2,top+(height-font.lineHeight)/2,
                    !active?0xff8a8d92:danger?0xffffb4a9:0xffe7e9ed);
            }
        });
        if(sidebar)b.visible=y>=60&&y+20<=height-42;
        return b;
    }
    private void label(GuiGraphics g,String text,int y){g.drawString(font,text,10,y-sidebarScroll,0xffcad6d1,false);}
    private EditBox field(String title,int y,String value,Consumer<String> accept) {
        y-=sidebarScroll;var box=new EditBox(font,74,y,panel-82,18,Component.literal(title));box.visible=y>=60&&y+18<=height-42;box.setMaxLength(Math.max(64,value.length()));box.setValue(value);box.setResponder(s->{if(s.isBlank()||s.equals("-")||s.equals("."))return;try{accept.accept(s);message="";}catch(RuntimeException ex){message=Objects.toString(ex.getMessage(),"参数无效");}});addRenderableWidget(box);return box;
    }
    private void number(String title,int y,double value,DoubleConsumer action){field(title,y,fmt(value),s->{double v=Double.parseDouble(s);if(!Double.isFinite(v))throw new IllegalArgumentException("请输入有限数值");action.accept(v);});}
    private String fmt(double d){return String.format(Locale.ROOT,"%.3f",d).replaceAll("0+$","").replaceAll("\\.$","");}
    private void change(RailMapDocument.State s){if(doc.change(s)){selection.clear();moving=List.of();extendFrom=null;}}
    private void spec(Consumer<CompoundTag> edit){var t=RailAlignmentIO.save(doc.state().alignment());edit.accept(t);change(doc.state().alignment(RailAlignmentIO.load(t)));}
    private boolean branchDrawing(){return doc.junction()&&doc.state().alignment().mode()==2;}
    private void pointOptions() {
        if(branchDrawing()){
            button(drawing?"绘制支线中 · 点击暂停":"继续绘制支线",8,63,panel-16,()->{drawing=!drawing;rebuild();});
            button("撤销绘制",8,88,(panel-20)/2,()->{restoreEdit(false);});
            button("重做绘制",panel/2+2,88,(panel-20)/2,()->{restoreEdit(true);});
            return;
        }
        button(drawing?"绘制中 · 点击暂停":"继续设点",8,63,panel-16,()->{drawing=!drawing;rebuild();});
        button("上一点",8,87,62,()->{selected=Math.max(0,selected-1);rebuild();});button("下一点",74,87,62,()->{selected=Math.min(doc.state().points().size()-1,selected+1);rebuild();});
        button("删除",140,87,panel-148,this::deletePoint);
        var points=doc.state().points();
        if(selected>=0&&selected<points.size()) {
            V p=points.get(selected);number("X",119,Math.floor(p.x()),v->editPoint(v+.5,null,null));if(!settings().contains(RailLaneLevel.Y))number("Y",143,Math.floor(p.y()),v->editPoint(null,v+.5,null));number("Z",167,Math.floor(p.z()),v->editPoint(null,null,v+.5));
        }
        if(!settings().contains(RailLaneLevel.Y))number("新点 Y",195,Math.floor(firstY),v->firstY=Math.floor(v)+.5);
        button("编辑撤销",8,222,(panel-20)/2,()->{restoreEdit(false);});button("编辑重做",panel/2+2,222,(panel-20)/2,()->{restoreEdit(true);});
        button("清空草稿路径",8,246,panel-16,()->{change(doc.state().points(List.of()));selected=-1;drawing=true;rebuild();});
        button("等高距："+contour+"m",8,270,panel-16,()->{contour=switch(contour){case 2->5;case 5->10;case 10->20;default->2;};rebuild();});
        button("定位下一处红色冲突",8,294,panel-16,()->{var cs=conflicts();if(cs.isEmpty()){message="当前无已检查的冲突点；修改线路后先勘测检查";return;}var c=cs.get(conflictIndex++%cs.size());view=new View(c.pos().getX()+.5,c.pos().getZ()+.5,Math.max(2,view.scale()));message=c.pos().toShortString()+"："+c.reason();});
    }
    private void editPoint(Double x,Double y,Double z){var points=new ArrayList<>(doc.state().points());if(selected<0||selected>=points.size())return;var p=points.get(selected);points.set(selected,RailMapDocument.grid(x==null?p.x():x,y==null?p.y():y,z==null?p.z():z));change(doc.state().points(points));}
    private void deletePoint(){
        if(branchDrawing())return;
        updateGeometry(true);
        var points=new ArrayList<>(doc.state().points());
        if(selected<0||selected>=points.size())return;
        var anchors=RailAnchors.load(settings().getCompound("RailAnchors"));
        RailPath.require(!(selected==0&&anchors.start()!=null||selected==points.size()-1&&anchors.end()!=null),
            "此端点已连接轨道。要移除整条连接，请在股道页删除这股");
        if(path!=null&&doc.state().alignment().mode()==3&&(selected==0||selected==points.size()-1)){
            var stops=path.trackStations();
            if(stops.size()>2){
                boolean first=selected==0;
                var shortened=RailMapSection.extract(settings(),path,first?stops.get(1):0,first?path.length():stops.get(stops.size()-2));
                change(shortened);selected=first?0:shortened.points().size()-1;
                drawing=true;message="已截短到相邻轨道节点";rebuild();return;
            }
        }
        points.remove(selected);
        var state=doc.state().points(points);
        if(state.alignment().mode()==3){
            int mask=state.alignment().straightMask();
            int keep=(1<<Math.max(0,selected-1))-1;
            int shifted=(mask>>1)&~keep;
            if(selected>0&&selected<points.size()&&(mask&(1<<(selected-1)))==0)shifted&=~(1<<(selected-1));
            var spec=RailAlignmentIO.save(state.alignment());
            spec.putInt("StraightMask",(mask&keep|shifted)&((1<<Math.max(0,points.size()-1))-1));
            state=state.alignment(RailAlignmentIO.load(spec));
        }
        try{
            change(state);
            message="已删除 P"+(selected+1);
        }catch(IllegalArgumentException pending){
            // Keep a free-point deletion editable even when another point or linked lane still needs repair.
            var draft=settings();
            var project=draft.getCompound(RailProject.KEY);
            var unresolved=project.getCompound("PendingRebind");
            unresolved.putBoolean(Integer.toString(doc.activeId()),true);project.put("PendingRebind",unresolved);
            var repair=new RailMapDocument(draft);repair.change(state);
            doc.switchRoute(repair.encode(tiles.dimension.toString()));selection.clear();moving=List.of();extendFrom=null;
            message="点已删除，关联线路待修整 · "+pending.getMessage();
        }
        selected=Math.min(selected,points.size()-1);
        rebuild();
    }
    private void alignmentOptions() {
        var s=doc.state().alignment();
        double selectedRadius=doc.radius(selected);
        button(new String[]{"贝塞尔控制点","交点＋固定半径","逐段延伸","轨道节点"}[s.mode()],8,63,panel-16,()->{spec(t->t.putInt("Mode",(s.mode()+1)%4));rebuild();});
        addRenderableWidget(new AbstractSliderButton(8,89-sidebarScroll,panel-16,20,Component.empty(),(selectedRadius-100)/2900) {
            protected void updateMessage(){setMessage(Component.literal("半径 R"+Math.round(100+value*2900)+"m"));}
            protected void applyValue(){
                double r=Math.round(100+value*2900);
                try{doc.radius(selected,r,false);if(radiusBox!=null)radiusBox.setValue(fmt(r));message="";}
                catch(IllegalArgumentException ex){message=ex.getMessage();}
            }
            @Override public void renderWidget(GuiGraphics g,int x,int y,float partial){value=(doc.radius(selected)-100)/2900;updateMessage();super.renderWidget(g,x,y,partial);}
            {updateMessage();visible=getY()>=60&&getY()+20<=RailMapScreen.this.height-42;}
        });
        radiusBox=field("半径 m",113,fmt(selectedRadius),v->doc.radius(selected,Double.parseDouble(v),false));
        button("所有交点使用此半径",8,137,panel-16,()->doc.radius(selected,doc.radius(selected),true));
        number("缓和长",164,s.transition(),v->spec(t->t.putDouble("Transition",v)));
        button((s.mode()==0?doc.state().snap():s.quantize())?"方向档位对齐：开":"方向档位对齐：关",8,188,panel-16,()->{if(s.mode()==0){var a=doc.state();change(new RailMapDocument.State(a.points(),a.alignment(),a.grade(),a.cant(),a.overrideGrade(),!a.snap()));}else spec(t->t.putBoolean("Quantize",!s.quantize()));rebuild();});
        if(s.mode()==2) {
            number("起始档",216,s.headingStep(),v->spec(t->t.putInt("Heading",(int)v)));
            number("直线长",240,legLength,v->legLength=v);number("弯道角",264,legAngle,v->legAngle=v);
            button("加直线",8,288,(panel-20)/2,()->addLeg(false));button("加圆弧",panel/2+2,288,(panel-20)/2,()->addLeg(true));
            button("删除最后一段（"+s.legs().size()+"）",8,312,panel-16,()->{spec(t->{var a=t.getList("Legs",10);if(!a.isEmpty())a.remove(a.size()-1);t.put("Legs",a);});rebuild();});
        }else {
            number("超高角",218,doc.state().cant(),v->{var a=doc.state();change(new RailMapDocument.State(a.points(),a.alignment(),a.grade(),v,a.overrideGrade(),a.snap()));});
            button(s.autoCant()?"弯道自动内倾：开":"弯道自动内倾：关",8,242,panel-16,()->{spec(t->t.putBoolean("AutoCant",!s.autoCant()));rebuild();});
            number("超高渐变",270,s.cantRamp(),v->spec(t->t.putDouble("CantRamp",v)));
        }
    }
    private void addLeg(boolean arc){try{spec(t->{var legs=t.getList("Legs",10);var n=new CompoundTag();n.putBoolean("Arc",arc);n.putDouble("Length",legLength);n.putDouble("Angle",legAngle);n.putDouble("Radius",doc.state().alignment().radius());n.putDouble("Transition",doc.state().alignment().transition());legs.add(n);t.put("Legs",legs);});rebuild();}catch(RuntimeException ex){message=ex.getMessage();}}
    private void gradeOptions() {
        if(settings().contains(RailLaneLevel.Y)){
            button("转为独立纵断",8,67,panel-16,()->{
                var next=settings();alignStoredPoints(next);next.remove(RailLaneLevel.Y);keepView(next);
            });
            return;
        }
        var a=doc.state();number("首段 ‰",67,a.grade(),v->{var s=doc.state();var spec=s.alignment();if(!spec.grades().isEmpty()){var t=RailAlignmentIO.save(spec);t.getList("Grades",10).getCompound(0).putDouble("Grade",v);spec=RailAlignmentIO.load(t);}change(new RailMapDocument.State(s.points(),spec,v,s.cant(),s.overrideGrade(),s.snap()));});
        button(a.overrideGrade()?"贝塞尔指定坡度：开":"贝塞尔指定坡度：关",8,91,panel-16,()->{var s=doc.state();change(new RailMapDocument.State(s.points(),s.alignment(),s.grade(),s.cant(),!s.overrideGrade(),s.snap()));rebuild();});
        number("起点 Y",119,a.points().isEmpty()?Math.floor(firstY):Math.floor(a.points().getFirst().y()),v->{firstY=Math.floor(v)+.5;if(!doc.state().points().isEmpty()){var p=new ArrayList<>(doc.state().points());var f=p.getFirst();p.set(0,new V(f.x(),firstY,f.z()));change(doc.state().points(p));}});
        number("变坡里程",151,gradeStation,v->gradeStation=v);number("变坡后 ‰",175,nextGrade,v->nextGrade=v);number("竖曲线长",199,vertical,v->vertical=v);
        button("添加／更新变坡点",8,223,panel-16,()->{try{
            if(doc.state().alignment().mode()==0)throw new IllegalArgumentException("分段坡度请先选择交点定线或逐段延伸");
            var gs=new ArrayList<>(doc.state().alignment().grades());gs.removeIf(g->g.station()==0||Math.abs(g.station()-gradeStation)<.01);gs.add(new RailAlignment.Grade(0,doc.state().grade(),0));gs.add(new RailAlignment.Grade(gradeStation,nextGrade,vertical));gs.sort(Comparator.comparingDouble(RailAlignment.Grade::station));
            spec(t->{var list=new ListTag();for(var g:gs){var n=new CompoundTag();n.putDouble("Station",g.station());n.putDouble("Grade",g.perMille());n.putDouble("Vertical",g.verticalLength());list.add(n);}t.put("Grades",list);});rebuild();
        }catch(RuntimeException e){message=e.getMessage();}});
        button("选下一个变坡点",8,247,panel-16,()->{var gs=doc.state().alignment().grades();if(gs.size()>1){gradeIndex=1+(gradeIndex%(gs.size()-1));var g=gs.get(gradeIndex);gradeStation=g.station();nextGrade=g.perMille();vertical=g.verticalLength();rebuild();}});
        button("删除该里程变坡点",8,271,panel-16,()->{spec(t->{var gs=t.getList("Grades",10);gs.removeIf(n->Math.abs(((CompoundTag)n).getDouble("Station")-gradeStation)<.01);t.put("Grades",gs);});rebuild();});
        number("超高角",299,a.cant(),v->{var s=doc.state();change(new RailMapDocument.State(s.points(),s.alignment(),s.grade(),v,s.overrideGrade(),s.snap()));});
        button(a.alignment().autoCant()?"弯道自动内倾：开":"弯道自动内倾：关",8,323,panel-16,()->{spec(t->t.putBoolean("AutoCant",!doc.state().alignment().autoCant()));rebuild();});
        number("超高渐变",351,a.alignment().cantRamp(),v->spec(t->t.putDouble("CantRamp",v)));
    }
    private Path directory(){return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("axiom-connected-loft/map-routes");}
    private Path file(){String n=fileName.strip();if(!n.matches("[\\p{L}\\p{N} _.-]{1,64}")||n.equals(".")||n.equals("..")||n.endsWith(".")||n.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?"))throw new IllegalArgumentException("文件名请用文字、数字、空格或短横线");return directory().resolve(n+".snbt");}
    private void switchDraft(CompoundTag next){doc.switchRoute(next);syncDraft();}
    private void restoreEdit(boolean redo){
        var previous=view;
        if(redo)doc.redo();else doc.undo();
        syncDraft();view=previous;updateGeometry(true);message=redo?"已重做草稿编辑":"已撤销草稿编辑";
    }
    private int invalidLane=-1;
    private CompoundTag reconnect(CompoundTag before,CompoundTag after){
        invalidLane=-1;
        return RailProjectBindings.update(before,after,host::civilDesign,id->invalidLane=id);
    }
    private void syncDraft(){
        var next=settings();invalidLane=-1;pickTurn=0;moving=List.of();
        frameIndex=0;draftOverhead=null;projectScene=null;dragFrame=-1;
        routeQuery++;selection.clear();surveyEnds.clear();extendFrom=null;headingScrolled=false;deleteLane=-1;
        baseK=Math.floorMod(next.getCompound(RailProject.KEY).getInt("BaseK"),256);
        selected=doc.state().points().isEmpty()?-1:0;
        drawing=selected<0||branchDrawing()||doc.state().points().size()==1&&next.getCompound("RailAnchors").contains("Starts");applied=-1;
        restoreOverhead(next);
        if(selected>=0){firstY=doc.state().points().getFirst().y();fit();}
        rebuild();
    }
    private void restoreOverhead(CompoundTag draft){
        if(!draft.contains("RailExisting")||!draft.contains("RailSpanGroup")&&!draft.getBoolean("RailExistingBed"))return;
        try{draftOverhead=host.previewOverhead(draft);overheadRevision=doc.revision();}
        catch(IllegalArgumentException ex){message=ex.getMessage();}
    }
    private String batchIds="1,2";
    private int pickTurn;
    private List<BlockPos> junctions=List.of();
    private int nodeRefresh;
    private Set<BlockPos> historyNodes=Set.of();
    private RailPlan nodePlan;
    private Map<BlockPos,RailAnchors.Anchor> plannedNodes=Map.of();
    private int historyPage,routeQuery;
    private void query(int page,Junction node,Consumer<CompoundTag> accept){
        if(!minecraft.getConnection().hasChannel(RailMapPackets.RouteQuery.TYPE))throw new IllegalArgumentException("请同步安装支持施工历史的服务端版本");
        int id=++routeQuery;var dimension=tiles.dimension;
        RailMapPackets.routes=result->{
            if(routeQuery!=id||id!=result.sequence()||!tiles.session.equals(result.session())||!tiles.valid())return;
            if(!result.error().isEmpty()){message=result.error();return;}
            try{accept.accept(result.data());}catch(RuntimeException ex){message=ex.getMessage();}
        };
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(new RailMapPackets.RouteQuery(tiles.session,id,dimension,page,
            node==null?null:node.pos(),node==null?0:node.forward().x(),node==null?0:node.forward().z()));
    }
    private void readHistory(){
        query(historyPage,null,entry->{
            var draft=entry.getCompound("Draft");switchDraft(draft);
            var positions=new HashSet<BlockPos>();if(entry.getBoolean("Built"))for(long p:entry.getLongArray("Nodes"))positions.add(BlockPos.of(p));
            historyNodes=positions;refreshNodes();historyPage=(entry.getInt("Page")+1)%entry.getInt("Count");
            message=String.format(Locale.ROOT,"施工历史 %d/%d · %.1f 米%s",entry.getInt("Page")+1,entry.getInt("Count"),entry.getDouble("Length"),entry.getBoolean("Built")?"":" · 已撤销");
        });
    }
    private boolean loaded(BlockPos pos){return minecraft.level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null;}
    private static int readTrackRadius(CompoundTag project){
        return project.contains("TrackRadius")?RailTrackScan.snapRadius(project.getInt("TrackRadius")):RailTrackScan.DEFAULT;
    }
    private RailTrackScan scan(){return new RailTrackScan((int)Math.floor(view.x()),(int)Math.floor(view.z()),trackRadius);}
    private void refreshNodes(){
        var scan=scan();
        var a=view.world(0,0,mapW,mapH);var b=view.world(mapW,mapH,mapW,mapH);
        var center=minecraft.player.chunkPosition();
        int radius=minecraft.options.getEffectiveRenderDistance()+2;
        int x0=Math.max(center.x-radius,(int)Math.floor(Math.min(a.x(),b.x())/16));
        int x1=Math.min(center.x+radius,(int)Math.floor(Math.max(a.x(),b.x())/16));
        int z0=Math.max(center.z-radius,(int)Math.floor(Math.min(a.z(),b.z())/16));
        int z1=Math.min(center.z+radius,(int)Math.floor(Math.max(a.z(),b.z())/16));
        var nodes=new LinkedHashSet<BlockPos>();
        var lines=new ArrayList<List<V>>();
        var seen=new HashSet<TrackPair>();trackCache.begin();
        var checked=applied==doc.revision()?host.checkedPlan():null;
        if(checked!=nodePlan){nodePlan=checked;plannedNodes=checked==null?Map.of():checked.plannedJunctions();}
        for(var pos:plannedNodes.keySet())if(!loaded(pos)||minecraft.level.getBlockEntity(pos)==null)nodes.add(pos);
        // A long curve may cross the viewport with both node blocks outside it.
        int margin=16; // native connections in this editor span up to 256 blocks
        for(int x=Math.max(center.x-radius,x0-margin);x<=Math.min(center.x+radius,x1+margin);x++)
        for(int z=Math.max(center.z-radius,z0-margin);z<=Math.min(center.z+radius,z1+margin);z++){
            var chunk=minecraft.level.getChunkSource().getChunkNow(x,z);if(chunk==null)continue;
            trackCache.collect(minecraft.level,chunk,x>=x0&&x<=x1&&z>=z0&&z<=z1,scan,nodes,seen,lines);
        }
        trackCache.end();
        trackCache.remote(probe.tracks,scan,nodes,seen,lines);
        existingLines=lines;
        for(var pos:historyNodes)if(!loaded(pos))nodes.add(pos);
        junctions=List.copyOf(nodes);
    }
    private void pickBranch(int turn){
        if(selected>=0&&selected<doc.state().points().size()){
            var p=visibleControls().get(selected);var cursor=screen(p.x(),p.z());var node=nodeAt(cursor.x(),cursor.z());
            if(node!=null){startBranch(node,turn);return;}
        }
        refreshNodes();pickTurn=turn;message="点击轨道节点，绿色为已铺设，青色为已检查的草稿";
    }
    private boolean scene;
    private RailSpanCamera orbit;
    public RailSpanCamera spanCamera(){return scene?orbit:null;}
    public boolean showsWorld(){return scene;}
    RailMapScene sceneSnapshot(){return scene?projectScene:null;}
    private void openScene(){
        updateGeometry(true);
        var lines=new TreeMap<>(inactiveLines);
        if(continuedRails.isEmpty()&&!polyline.isEmpty())lines.put(doc.activeId(),polyline);
        var plan=settings().contains("RailExisting")?overheadPlan():null;
        if(!invalidTransition.isEmpty())throw new IllegalArgumentException(geometryError);
        if(lines.isEmpty()&&continuedRails.isEmpty()&&plan==null)throw new IllegalArgumentException("请先绘制一条线路");
        inspect(plan);projectScene=new RailMapScene(lines,plan);
        for(var rail:continuedRails)projectScene.addRail(doc.activeId(),rail);
        orbit=null;
        if(spanIndex>=0)sceneSpan(spanIndex);
        scene=true;rebuild();
    }
    private RailPlan diagnosticPlan;
    private int spanIndex=-1;
    private void inspect(RailPlan plan){
        if(diagnosticPlan!=plan){diagnosticPlan=plan;spanIndex=plan==null?-1:plan.worstSpan;}
    }
    private String edgeRoom(double station){
        Double value=diagnosticPlan.footClearance.get(station);
        if(value==null)return "未测";
        if(value<0)return "悬出";
        return value==4?"≥4":fmt(value);
    }
    private String spanLabel(){
        if(spanIndex<0||diagnosticPlan==null)return "";
        var span=diagnosticPlan.contactSpans.get(spanIndex);
        return String.format(Locale.ROOT,"第 %d 跨%s　杆距 %.1f　最大横偏 %.3f　挂点 %+.2f / %+.2f　脚座余量 %s / %s 格",
            spanIndex+1,spanIndex==diagnosticPlan.worstSpan?"（最大偏差）":"",span.spacing(),span.deviation(),span.fromOffset(),span.toOffset(),
            edgeRoom(span.startStation()),edgeRoom(span.endStation()));
    }
    private int nearestSpan(double x,double y){
        if(diagnosticPlan==null)return -1;
        var at=view.world(x-mapX,y-mapY,mapW,mapH);double nearest=6/view.scale();int found=-1;
        for(int i=0;i<diagnosticPlan.contactSpans.size();i++){
            var span=diagnosticPlan.contactSpans.get(i);
            double dist=segmentDistance(at.x(),at.z(),span.from(),span.to());
            if(dist<nearest){nearest=dist;found=i;}
        }
        return found;
    }
    private void sceneSpan(int index){
        var span=diagnosticPlan.contactSpans.get(index);
        var camera=minecraft.gameRenderer.getMainCamera();
        var framed=RailSpanCamera.frame(span.from(),span.to(),orbit==null?camera.getYRot():orbit.yaw());
        orbit=orbit==null?framed:new RailSpanCamera(framed.target(),framed.radius(),orbit.yaw(),orbit.pitch());
        projectScene.highlight(span);
        spanIndex=index;
    }
    private int frameIndex;
    private RailPlan.Mast pickedMast;
    private RailPlan overheadPlan(){
        return applied==doc.revision()?host.checkedPlan():overheadRevision==doc.revision()?draftOverhead:null;
    }
    private RailSpanGroup.Frame mastEdit(RailSpanGroup group,RailPlan.Mast mast){
        var section=group.frames().getOrDefault(mast.section(),new RailSpanGroup.Frame(group.split(),0));
        var edit=group.frames().get(RailSpanGroup.mastKey(mast.section(),mast.lane()));
        if(edit!=null)return edit;
        var plan=overheadPlan();
        return mast.lane()<0?section:section.move(0,(int)Math.round(mast.station()-plan.sectionStations.get(mast.section())));
    }
    private void spanOptions(RailSpanGroup group,int top){
        var plan=overheadPlan();if(plan==null||plan.spanStations.isEmpty())return;
        frameIndex=Math.clamp(frameIndex,0,plan.spanStations.size()-1);
        int index=frameIndex;
        var current=group.frames().getOrDefault(index,new RailSpanGroup.Frame(group.split(),0));
        button("门架 "+(index+1)+" / "+plan.spanStations.size()+" · "+plan.sectionTracks.get(index)+" 股",8,top,panel-16,()->{
            frameIndex=(index+1)%plan.spanStations.size();var p=plan.spanStations.get(frameIndex);
            view=new View(p.x(),p.z(),view.scale());rebuild();
        });
        button(current.split()?"此架 · 分股立柱":"此架 · 共用横梁",8,top+22,panel-16,()->setFrame(group,index,current.split(!current.split())));
        button("柱位 −1",8,top+44,(panel-20)/2,()->setFrame(group,index,current.foot(current.foot()-1)));
        button("柱位 +1",panel/2+2,top+44,(panel-20)/2,()->setFrame(group,index,current.foot(current.foot()+1)));
        if(!plan.stretchRows.isEmpty()){
            int row=Math.max(0,group.row());
            button("横杆 "+plan.stretchRows.get(Math.min(row,plan.stretchRows.size()-1)),8,top+66,panel-16,()->setGroup(new RailSpanGroup(group.peers(),group.split(),(row+1)%plan.stretchRows.size(),group.frames(),0)));
        }
        if(!plan.stretchRows.isEmpty()){
            button("架宽 −1",8,top+88,(panel-20)/2,()->setFrame(group,index,current.width(current.width()-1)));
            button("架宽 +1",panel/2+2,top+88,(panel-20)/2,()->setFrame(group,index,current.width(current.width()+1)));
        }
        button("恢复此架自动柱位",8,top+110,panel-16,()->setFrame(group,index,null));
    }
    private void setFrame(RailSpanGroup group,int index,RailSpanGroup.Frame frame){
        var edits=new HashMap<>(group.frames());
        if(frame==null){
            edits.remove(index);
            for(int lane=0;lane<=group.peers().size();lane++)edits.remove(RailSpanGroup.mastKey(index,lane));
        }else edits.put(index,frame);
        setGroup(new RailSpanGroup(group.peers(),group.split(),group.row(),edits,0));
    }
    private void setGroup(RailSpanGroup group){
        var previous=settings();var draft=previous.copy();draft.put("RailSpanGroup",group.save());
        if(applied!=doc.revision()&&overheadRevision==doc.revision()&&draftOverhead!=null){
            var preview=host.previewOverhead(draft);preview.validatePlacement();
            doc.switchRoute(draft);draftOverhead=preview;overheadRevision=doc.revision();projectScene=null;rebuild();return;
        }
        doc.beginGesture();doc.switchRoute(draft);
        if(!apply(true)||host.checkedPlan()==null||host.checkedPlan().hasConflicts()){
            String reason=host.feedback();doc.cancelGesture();apply(true);message=reason;
        }else doc.endGesture();
        rebuild();
    }
    private void bridgeOptions(){
        if(settings().getBoolean("RailExistingBed")){
            button("三维预览路基",8,64,panel-16,()->{if(apply(true)&&host.checkedPlan()!=null)openScene();});
            button("返回调整材质及宽度",8,88,panel-16,()->{if(apply(false))onClose();});
            return;
        }
        var b=doc.bridge();
        button(b.enabled()?"关闭脚座微调":"启用脚座微调",8,64,panel-16,()->{doc.bridge(new RailPlacement.Bridge(!b.enabled(),b.setback(),b.along(),b.lateral(),b.yaw(),b.lockLeft(),b.precise()));rebuild();});
        button("网架侧别 · "+doc.side().label,8,b.enabled()?244:92,panel-16,()->{doc.side(doc.side().next());rebuild();});
        var group=RailSpanGroup.load(settings().getCompound("RailSpanGroup"));
        int start=b.enabled()?270:118;
        if(settings().contains("RailExisting")){
            button("三维预览",8,start,panel-16,()->{
                if(overheadPlan()==null&&(!apply(true)||host.checkedPlan()==null))throw new IllegalArgumentException("请先完成网架勘测");
                openScene();
            });start+=24;
        }
        if(!group.equals(RailSpanGroup.EMPTY))spanOptions(group,start);
        int slots=group.equals(RailSpanGroup.EMPTY)?start:start+140;
        button("保存剪贴板网架",8,slots,panel-16,()->message=host.saveTemplate("Pole",false));
        button("从已存轨基提取网架",8,slots+22,panel-16,()->message=host.saveTemplate("Pole",true));
        if(!b.enabled())return;
        number("最小退距",96,b.setback(),v->updateBridge(0,v));
        number("纵移",120,b.precise()?b.along()*16:b.along(),v->updateBridge(1,b.precise()?v/16:v));
        number("横移",144,b.precise()?b.lateral()*16:b.lateral(),v->updateBridge(2,b.precise()?v/16:v));
        number("偏航",168,b.precise()?b.yaw()*256/360:b.yaw(),v->updateBridge(3,b.precise()?v*360/256:v));
        button(b.precise()?(b.lockLeft()?"旋转轴：左柱脚":"旋转轴：右柱脚"):(b.lockLeft()?"解锁左柱脚":"锁定左柱脚"),8,194,panel-16,()->{var current=doc.bridge();doc.bridge(new RailPlacement.Bridge(true,current.setback(),current.along(),current.lateral(),current.yaw(),!current.lockLeft(),current.precise()));rebuild();});
        button(b.precise()?"整架精调 · 1/16 格 / 256 向":"原生档位 · 切换整架精调",8,218,panel-16,()->{
            var c=doc.bridge();doc.bridge(new RailPlacement.Bridge(true,c.setback(),c.along(),c.lateral(),c.precise()?Math.clamp(c.yaw(),-45,45):c.yaw(),c.lockLeft(),!c.precise()));rebuild();
        });
    }
    private void updateBridge(int field,double value){
        var b=doc.bridge();doc.bridge(new RailPlacement.Bridge(true,field==0?value:b.setback(),field==1?value:b.along(),field==2?value:b.lateral(),field==3?value:b.yaw(),b.lockLeft(),b.precise()));
    }
    private record Junction(BlockPos pos,V forward) {}
    private Junction menuNode;

    private boolean rightDown,rightDragged;
    private double rightX,rightY;
    private View rightView;

    private Junction nodeAt(double x,double y){
        var world=view.world(x-mapX,y-mapY,mapW,mapH);
        var look=minecraft.player.getLookAngle();V forward=new V(look.x,0,look.z);
        double refY=minecraft.player.getY(),near=Double.POSITIVE_INFINITY;
        if(path!=null)for(int i=0;i<polyline.size();i++){
            var p=polyline.get(i);double d=Math.hypot(p.x()-world.x(),p.z()-world.z());
            if(d<near&&d<12){near=d;refY=p.y();forward=path.frame(path.length()*i/(polyline.size()-1),0,0,false,0).tangent();}
        }
        double tolerance=8/view.scale(),best=Double.POSITIVE_INFINITY;
        BlockPos found=null;
        if(nodeRefresh==0)refreshNodes();
        for(var pos:junctions){
            double d=Math.hypot(pos.getX()+.5-world.x(),pos.getZ()+.5-world.z());
            double score=d+.01*Math.abs(pos.getY()-refY);
            if(d<=tolerance&&score<best){found=pos;best=score;}
        }
        return found==null?null:new Junction(found,forward);
    }
    private final List<Button> contextButtons=new ArrayList<>();
    private BlockPos retrofitStart;
    private RailExistingRoute waypoints=RailExistingRoute.EMPTY;
    private void closeMenu(){
        for(var item:contextButtons)removeWidget(item);
        contextButtons.clear();menuNode=null;menuTrack=List.of();
    }
    private void continuation(CompoundTag next){
        closeMenu();tab=5;sidebarScroll=0;
        keepView(next);
        var anchors=RailAnchors.load(next.getCompound("RailAnchors"));
        selected=doc.state().points().size()-1;
        drawing=anchors.end()==null;
        message=drawing?"已锁定 "+anchors.group().starts().size()+" 股 · 左键绘线，或 Ctrl 选另一端后右键连接":"两端已绑定 · ① 铺所选轨道及轨基";
    }
    private void continueAt(Collection<BlockPos> positions,boolean finish){
        var row=positions.stream().map(pos->RailAnchors.capture(probe.tracks,pos)).toList();
        continuation(host.continueRow(settings(),row,finish));
    }
    private boolean canFinish(){
        var anchors=settings().getCompound("RailAnchors");
        return anchors.contains("Starts")&&!anchors.contains("End");
    }
    private void openMenu(double x,double y){
        closeMenu();
        if(!surveyEnds.isEmpty()){
            int w=Math.min(mapW,148);
            int left=Math.clamp((int)x,mapX,mapX+mapW-w),top=Math.clamp((int)y,mapY,Math.max(mapY,mapY+mapH-84));
            if(canFinish()){
                contextButtons.add(button("连接至此",left,top,w,()->continueAt(surveyEnds,true)));top+=21;
            }
            contextButtons.add(button("整体续建",left,top,w,()->continueAt(surveyEnds,false)));top+=21;
            if(surveyEnds.size()>=2){
                contextButtons.add(button("补铺伪装猫路基",left,top,w,()->{
                    var routes=RailEndpointSurvey.routes(probe.tracks,surveyEnds);
                    if(surveyEnds.size()==2&&routes.size()==1&&routes.getFirst().edges().getLast().to().equals(surveyEnds.getFirst())){
                        var reversed=routes.getFirst().edges().reversed().stream().map(RailExistingRoute.Edge::reversed).toList();
                        routes=List.of(new RailExistingRoute(reversed));
                    }
                    previewBed(routes);
                }));
                top+=21;
            }
            if(surveyEnds.size()>=2)contextButtons.add(button("设为补网区间",left,top,w,()->{
                var draft=host.endpointOverhead(settings(),List.copyOf(surveyEnds),probe.tracks);
                closeMenu();retrofitStart=null;waypoints=RailExistingRoute.EMPTY;
                tab=4;sidebarScroll=0;keepView(draft);apply(true);rebuild();
            }));
            return;
        }
        var mast=mastAt(x,y);
        if(mast!=null){
            int left=Math.clamp((int)x,mapX,mapX+mapW-110),top=Math.clamp((int)y,mapY,mapY+mapH-20);
            contextButtons.add(button("切换立柱方向",left,top,110,()->{
                closeMenu();frameIndex=mast.section();var group=RailSpanGroup.load(settings().getCompound("RailSpanGroup"));
                setFrame(group,RailSpanGroup.mastKey(frameIndex,mast.lane()),mastEdit(group,mast).turn());
            }));return;
        }
        if(selection.size()==2){
            int left=Math.clamp((int)x,mapX,mapX+mapW-110),top=Math.clamp((int)y,mapY,mapY+mapH-20);
            var pair=List.copyOf(selection);
            var a=branchNode(pair.getFirst());var b=branchNode(pair.getLast());
            var direction=b.anchor().center().sub(a.anchor().center());
            boolean extendA=a.lane()!=b.lane()&&!a.anchor().junction()&&a.anchor().tangent().dot(direction)<0;
            boolean extendB=a.lane()!=b.lane()&&!b.anchor().junction()&&b.anchor().tangent().dot(direction)>0;
            if(extendA||extendB)message="建立连接将沿第 "+((extendA?a:b).lane()+1)+" 股"+(extendA&&extendB?"及另一端":"")+"向外续铺约 32 格，使原端点成为道岔";
            contextButtons.add(button("建立连接",left,top,110,()->{
                closeMenu();
                var project=settings();
                var first=a;var second=b;
                if(extendA||extendB){
                    var next=project.copy();
                    var extended=new HashSet<Integer>();
                    if(extendA){first=extendReceivingEnd(next,a);extended.add(a.lane());}
                    if(extendB){second=extendReceivingEnd(next,b);extended.add(b.lane());}
                    RailProjectBindings.update(project,next,extended,host::civilDesign,id->invalidLane=id);
                    first=refreshedPick(next,first);
                    second=refreshedPick(next,second);
                    project=next;
                }
                connection(project,first,second,second.anchor().center());
            }));
            return;
        }
        var closest=nodeAt(x,y);
        var hit=pointAt(x,y);
        var draftNode=branchNode(hit);
        if(draftNode!=null&&!probe.tracks.track(draftNode.anchor().pos())){
            var anchor=draftNode.anchor();
            menuNode=new Junction(anchor.pos(),anchor.tangent());
            int left=Math.clamp((int)x,mapX,mapX+mapW-110),top=Math.clamp((int)y,mapY,mapY+mapH-20);
            contextButtons.add(button(anchor.junction()?"从此节点分岔":"从此端续画",left,top,110,()->{
                closeMenu();activate(draftNode.lane());extendFrom=draftNode;drawing=true;message="点击支线下一节点";
            }));
            return;
        }
        if(draftNode!=null){
            var anchor=draftNode.anchor();
            closest=new Junction(anchor.pos(),anchor.tangent());
        }
        var world=view.world(x-mapX,y-mapY,mapW,mapH);
        var candidates=new ArrayList<Junction>();
        // A column scan happens only on a click. Ordinary hand-laid tracks can have no block entity.
        int bx=(int)Math.floor(world.x()),bz=(int)Math.floor(world.z());
        for(var pos:tracksAt(bx,bz))candidates.add(new Junction(pos,closest==null?RailPlan.point(minecraft.player.getLookAngle()):closest.forward()));
        if(closest!=null){
            var center=closest.pos();
            if(candidates.stream().noneMatch(n->n.pos().equals(center)))candidates.add(closest);
            for(var pos:junctions)if(pos.getX()==center.getX()&&pos.getZ()==center.getZ()&&candidates.stream().noneMatch(n->n.pos().equals(pos)))
                candidates.add(new Junction(pos,closest.forward()));
        }
        if(candidates.isEmpty()){message="请右键轨道或彩色节点";return;}
        candidates.sort(Comparator.comparingDouble(n->n.pos().distToCenterSqr(world.x(),minecraft.player.getY(),world.z())));
        showNodeMenu(candidates,0,x,y);
    }
    private void showNodeMenu(List<Junction> candidates,int index,double x,double y){
        closeMenu();var node=candidates.get(index);var pos=node.pos();menuNode=node;
        int w=Math.min(mapW,148);
        int left=Math.clamp((int)x,mapX,mapX+mapW-w);
        var actions=new LinkedHashMap<String,Runnable>();
        var entity=loaded(pos)?minecraft.level.getBlockEntity(pos):null;
        var track=entity instanceof com.simibubi.create.content.trains.track.TrackBlockEntity t?t:null;
        boolean flex=entity instanceof com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity;
        if(candidates.size()>1){
            var links=probe.tracks.connections(pos);
            String dir=links.isEmpty()?"直轨":direction(links.values().iterator().next().axes.getFirst());
            actions.put("Y "+pos.getY()+" · "+dir+" · "+(index+1)+"/"+candidates.size(),()->showNodeMenu(candidates,(index+1)%candidates.size(),x,y));
        }
        if(plannedNodes.containsKey(pos)||historyNodes.contains(pos)||flex&&track.getConnections().size()>=2){
            actions.put("向左分岔",()->startBranch(node,1));actions.put("向右分岔",()->startBranch(node,-1));
        }
        if(probe.tracks.track(pos)){
            actions.put(surveyEnds.contains(pos)?"移除补网端点":"选作补网端点",()->toggleSurveyEnd(pos));
            actions.put("设为补网／补铺起点",()->{retrofitStart=pos;waypoints=RailExistingRoute.EMPTY;closeMenu();message="已选起点 "+pos.toShortString()+"，右键终点";});
            if(retrofitStart!=null&&!retrofitStart.equals(pos)){
                try{
                    var route=extendWaypoints(pos).geometry();var samples=new ArrayList<V>();
                    int count=Math.max(1,(int)Math.ceil(route.length()/2));
                    for(int i=0;i<=count;i++)samples.add(route.at(route.length()*i/count));
                    menuTrack=samples;
                }catch(IllegalArgumentException ex){message=ex.getMessage();}
                actions.put("至此预览补网",()->{
                    var next=host.overhead(settings(),extendWaypoints(pos));
                    retrofitStart=null;waypoints=RailExistingRoute.EMPTY;switchDraft(next);apply(true);
                });
                actions.put("至此补铺伪装猫路基",()->previewBed(List.of(extendWaypoints(pos))));
                actions.put("经此股道",()->{waypoints=extendWaypoints(pos);retrofitStart=pos;closeMenu();message="已指定股道，继续右键选终点";});
            }
            if(probe.tracks.connections(pos).size()==1)actions.put("从此端续建",()->continueAt(List.of(pos),false));
        }
        int top=Math.clamp((int)y,mapY,Math.max(mapY,mapY+mapH-actions.size()*21));
        for(var action:actions.entrySet()){contextButtons.add(button(action.getKey(),left,top,w,action.getValue()));top+=21;}
    }
    private void previewBed(List<RailExistingRoute> routes){
        var next=RailProject.bedDraft(settings(),routes);
        closeMenu();
        retrofitStart=null;
        waypoints=RailExistingRoute.EMPTY;
        keepView(next);
        if(apply(true))message="补铺预览 · 点「施工」确认，或「应用返回」调整路基材质与宽度";
        rebuild();
    }
    private RailExistingRoute extendWaypoints(BlockPos pos){
        var edges=new ArrayList<>(waypoints.edges());edges.addAll(RailExistingRoute.between(probe.tracks,retrofitStart,pos).edges());
        return new RailExistingRoute(edges);
    }
    private static String direction(net.minecraft.world.phys.Vec3 axis){
        return Math.round(Math.toDegrees(Math.atan2(axis.x,axis.z)))+"°";
    }
    private void startBranch(Junction node,int turn){
        if(node==null)throw new IllegalArgumentException("请点击单线的中间轨道节点；草稿线路先点「勘测检查」");
        closeMenu();
        var planned=plannedNodes.get(node.pos());
        if(planned!=null&&(!loaded(node.pos())||minecraft.level.getBlockEntity(node.pos())==null)){
            var next=host.branchDraft(settings(),planned.facing(node.forward()),turn);
            RailProject.linkBranch(next,doc.activeId());
            beginBranch(next);message="点击支线第一点；施工将一并生成主线和支线";
        }else if(historyNodes.contains(node.pos())&&!loaded(node.pos())){
            query(0,node,t->beginBranch(host.branchDraft(settings(),RailAnchors.load(t).start(),turn)));
        }else beginBranch(host.branchDraft(settings(),node.pos(),turn,node.forward()));
    }
    private void beginBranch(CompoundTag next){
        var draftPath=host.path(next);RailProject.points(next,draftPath.at(0),draftPath.at(draftPath.length()));
        next.getList("PathPoints",10).remove(1);
        var originalView=view;
        pickTurn=0;tab=0;sidebarScroll=0;switchDraft(next);view=originalView;
        drawing=true;selected=0;message="已选分岔点，请在所选一侧点击支线第一点";rebuild();
    }
    private boolean shiftHeld,ctrlHeld;
    private boolean shift(){return shiftHeld||hasShiftDown();}
    private boolean ctrl(){return ctrlHeld||hasControlDown();}
    @Override public boolean keyReleased(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_LEFT_ALT)leftAltHeld=false;
        if(key==GLFW.GLFW_KEY_LEFT_SHIFT||key==GLFW.GLFW_KEY_RIGHT_SHIFT){shiftHeld=false;headingScrolled=false;}
        if(key==GLFW.GLFW_KEY_LEFT_CONTROL||key==GLFW.GLFW_KEY_RIGHT_CONTROL)ctrlHeld=false;
        if(key==GLFW.GLFW_KEY_W)wHeld=false;
        return super.keyReleased(key,scan,modifiers);
    }
    private boolean parallelOptions;
    private int laneCount=2;
    private double laneSpacing=5;
    private boolean snapLanes,wHeld;
    private RailMapPoint grabbed;
    private double dragX,dragY;
    private LaneSnap snapGuide;
    private record LaneSnap(V delta,V foot,V target,double error){}
    private String selectedIds(){
        var routes=RailProject.routes(settings());var ids=new ArrayList<String>();
        var project=settings().getCompound(RailProject.KEY);
        var skipped=Arrays.stream(project.getIntArray("Skipped")).boxed().toList();
        for(int id:routes.keySet())if(!skipped.contains(id)&&!routes.get(id).contains("RailExisting")&&routes.get(id).getList("PathPoints",Tag.TAG_COMPOUND).size()>=2)ids.add(Integer.toString(id+1));
        if(ids.isEmpty())throw new IllegalArgumentException("请勾选至少一条已画好两个点的股道");
        return String.join(",",ids);
    }
    private void laneOptions(){
        button("保存轨基模板",8,62,(panel-20)/2,()->{
            message=host.saveTemplate("Base",false);var draft=settings();
            alignStoredPoints(draft);doc.navigate(draft);
            anchorCache.clear();lastProject=null;routeBounds=host.bounds();updateGeometry(true);
        });
        button("新建轨道",panel/2+2,62,(panel-20)/2,this::newLane);
        button("平行复制",8,86,(panel-20)/2,()->{keepView(RailProject.parallel(settings(),laneCount,laneSpacing));fit();});
        button("股数 "+laneCount+" · "+fmt(laneSpacing)+"m",panel/2+2,86,(panel-20)/2,()->{parallelOptions=!parallelOptions;rebuild();});
        button("基准方向  "+kLabel(),8,110,panel-16,()->{dialOpen=!dialOpen;rebuild();});
        int y=laneToolsY();
        if(parallelOptions){
            number("总股数",y,laneCount,v->{if(v!=Math.rint(v)||v<2||v>Integer.MAX_VALUE)throw new IllegalArgumentException("请输入至少 2 股的整数");laneCount=(int)v;});
            number("中心间距",y+23,laneSpacing,v->{RailPath.require(v>=2&&v<=32,"中心间距 2～32 米");laneSpacing=v;});y+=48;
        }
        button("① 铺所选轨道及轨基",8,y,panel-16,()->host.buildCivil(settings(),selectedIds()));
        button("② 勘测实轨网架",8,y+23,panel-16,()->{var next=host.groupOverhead(settings(),selectedIds(),probe.tracks);tab=4;sidebarScroll=0;keepView(next);apply(true);rebuild();});
        button("预览设计网架",8,y+46,panel-16,()->{
            var draft=host.designOverheadDraft(settings(),selectedIds());var preview=host.previewOverhead(draft);
            keepView(draft);draftOverhead=preview;overheadRevision=doc.revision();
            tab=4;sidebarScroll=0;message="Shift 右拖柱位 · 右键切换方向";rebuild();fit();
        });
        var draft=settings();var skipped=Arrays.stream(draft.getCompound(RailProject.KEY).getIntArray("Skipped")).boxed().collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        y+=73;
        for(var entry:RailProject.routes(draft).entrySet()){
            int id=entry.getKey();if(entry.getValue().contains("RailExisting"))continue;
            button((id==doc.activeId()?"编辑中 ":"编辑 ")+(id+1)+" 股",8,y,panel-100,()->activate(id));
            button(entry.getValue().getList("PathPoints",Tag.TAG_COMPOUND).size()<2?"待绘":skipped.contains(id)?"未选":"已选",panel-89,y,39,()->{
                if(!skipped.remove(id))skipped.add(id);
                var next=settings();var project=next.getCompound(RailProject.KEY);
                project.putIntArray("Skipped",skipped.stream().mapToInt(Integer::intValue).toArray());next.put(RailProject.KEY,project);
                doc.switchRoute(next);rebuild();
            });
            button(deleteLane==id?"确认删":"删除",panel-46,y,38,()->{
                if(deleteLane!=id){
                    deleteLane=id;
                    var affected=RailProject.removalSet(settings(),id).stream().map(n->Integer.toString(n+1)).toList();
                    message="再点确认删，移除草稿编号 "+String.join("、",affected)+"　Esc 取消";
                    rebuild();
                    return;
                }
                keepView(RailProject.remove(settings(),id));
                updateGeometry(true);
                draftOverhead=null;projectScene=null;message="已删除第 "+(id+1)+" 股及其关联草稿";
            });y+=22;
        }
        var level=defaultLaneLevel(draft);
        var input=field("轨面 Y",y+3,level==null?"":fmt(level),unused->{});
        button("统一轨面高度",8,y+25,panel-16,()->setLaneLevel(Double.parseDouble(input.getValue())));
    }
    private void fileOptions() {
        field("路径编号",345,batchIds,s->batchIds=s).setMaxLength(Integer.MAX_VALUE);
        button("合并施工所选路径",8,369,panel-16,()->host.buildSelected(settings(),batchIds));
        nameBox=field("线路名",67,fileName,s->fileName=s);
        button("保存／更新线路",8,95,panel-16,()->{try{Files.createDirectories(directory());var target=file();var tmp=Files.createTempFile(directory(),"route-",".tmp");try{Files.writeString(tmp,settings().toString());Files.move(tmp,target,StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(tmp);}message="线路已保存；模板继续使用 Axiom 当前配置";listFiles();}catch(IOException|RuntimeException e){message=e.getMessage();}});
        button("读取此线路",8,119,panel-16,()->{try{var file=file();if(Files.size(file)>RailProject.FILE_BYTES)throw new IllegalArgumentException("线路文件过大");openFile(TagParser.parseTag(Files.readString(file)));}catch(Exception e){message=e.getMessage();}});
        button("切换已保存文件",8,143,panel-16,()->{listFiles();if(!files.isEmpty()){fileName=files.get(fileIndex++%files.size());rebuild();}});
        button("打开线路文件夹",8,167,panel-16,()->{try{Files.createDirectories(directory());net.minecraft.Util.getPlatform().openPath(directory());}catch(IOException e){message=e.getMessage();}});
        button("读取旧版钢笔线路",8,191,panel-16,()->{try{openFile(NbtIo.readCompressed(directory().resolveSibling("rail-alignment.nbt"),NbtAccounter.create(8*1024*1024)));}catch(IOException ex){message="未找到可读取的旧版钢笔线路";}});
        button("读取施工历史／下一条",8,215,panel-16,this::readHistory);
        button("新路径",8,271,(panel-20)/2,()->switchDraft(RailProject.slot(settings(),0,true)));
        button("切换路径",panel/2+2,271,(panel-20)/2,()->activate(RailProject.active(RailProject.next(settings()))));
        button("从上次终点续建",8,295,panel-16,()->continuation(host.continueDraft(settings())));
        button("左分岔",8,319,(panel-20)/2,()->pickBranch(1));
        button("右分岔",panel/2+2,319,(panel-20)/2,()->pickBranch(-1));
    }
    private void openFile(CompoundTag tag){
        if(!tiles.dimension.toString().equals(tag.getString("RailDimension")))throw new IllegalArgumentException("线路文件维度不匹配");
        var project=tag.getCompound(RailProject.KEY);
        laneSpacing=project.contains("LaneSpacing")?Math.clamp(project.getDouble("LaneSpacing"),2,32):5;
        if(project.contains("XaeroMix"))xaeroMix=Math.clamp(project.getInt("XaeroMix"),0,100);
        trackRadius=readTrackRadius(project);
        tag=tag.copy();alignStoredPoints(tag);historyNodes=Set.of();switchDraft(tag);message="已读取线路，应用后同步钢笔";
    }
    private void listFiles(){try{if(!Files.isDirectory(directory())){files=List.of();return;}try(var list=Files.list(directory())){files=list.map(p->p.getFileName().toString()).filter(s->s.endsWith(".snbt")).sorted().limit(128).map(s->s.substring(0,s.length()-5)).toList();}}catch(IOException e){message=e.getMessage();}}
    private CompoundTag settings(){var tag=doc.encode(tiles.dimension.toString());tag.putInt("RailSelectedBend",Math.clamp(selected,1,14));var project=tag.getCompound(RailProject.KEY);project.putInt("XaeroMix",xaeroMix);project.putInt("TrackRadius",trackRadius);project.putDouble("LaneSpacing",laneSpacing);tag.put(RailProject.KEY,project);return tag;}
    private boolean apply(boolean survey){updateGeometry(true);if(branchDrawing()&&doc.state().points().size()==1){message="请先在地图上点击支线第一点";return false;}if(survey&&path==null){message=geometryError.isEmpty()?"请先完成当前股道，或在股道页选择已绘线路勘测":geometryError;return false;}try{host.apply(settings(),survey);applied=doc.revision();message=survey?"已应用线路，等待勘测／检查反馈":"已将控制点和属性同步到 Axiom；施工错误可继续在三维修正";return true;}catch(RuntimeException e){message=e.getMessage();return false;}}
    private void updateGeometry(boolean force){if(!force&&(revision==doc.revision()||System.nanoTime()-lastGeometry<100_000_000))return;lastGeometry=System.nanoTime();revision=doc.revision();var current=settings();
        var project=current.getCompound(RailProject.KEY);
        if(!project.equals(lastProject)){
            var lines=new TreeMap<Integer,List<V>>();handles.clear();
            for(var value:RailProject.others(current))try{
                var tag=((CompoundTag)value).getCompound("Settings");var route=host.path(tag);var axis=host.axis(tag);
                int id=((CompoundTag)value).getInt("Id");
                lines.put(id,sampleLine(route,axis,false));handles.put(id,RailMapPoint.handles(id,tag,route,axis));
            }catch(IllegalArgumentException incomplete){
                var entry=(CompoundTag)value;int id=entry.getInt("Id");
                handles.put(id,RailMapPoint.handles(id,entry.getCompound("Settings"),null,RailMapAxis.ZERO));
            }
            inactiveLines=lines;lastProject=project.copy();
        }
        mapAxis=host.axis(current);
        continuedRails=List.of();invalidTransition=List.of();
        handles.put(doc.activeId(),RailMapPoint.handles(doc.activeId(),current,null,mapAxis));
        if(!current.contains("RailExisting")&&doc.state().points().size()<2){path=null;polyline=List.of();geometryError="";return;}
        boolean grouped=current.getCompound("RailAnchors").contains("Starts");
        try{
            path=host.path(current);
            polyline=sampleLine(path,mapAxis,true);
            handles.put(doc.activeId(),RailMapPoint.handles(doc.activeId(),current,path,mapAxis));
            if(grouped)continuedRails=host.continuationLines(current);
            geometryError="";
        }catch(RuntimeException e){
            if(grouped)invalidTransition=doc.state().points();
            path=null;polyline=List.of();geometryError=Objects.toString(e.getMessage(),"无法生成线路");
        }
    }
    private void fit(){updateGeometry(true);var p=new ArrayList<>(polyline.isEmpty()?doc.state().points():polyline);inactiveLines.values().forEach(p::addAll);if(p.isEmpty())return;double x1=p.stream().mapToDouble(V::x).min().orElse(0),x2=p.stream().mapToDouble(V::x).max().orElse(0),z1=p.stream().mapToDouble(V::z).min().orElse(0),z2=p.stream().mapToDouble(V::z).max().orElse(0);view=new View((x1+x2)/2,(z1+z2)/2,Math.clamp(Math.min(mapW/Math.max(64,x2-x1+48),mapH/Math.max(64,z2-z1+48)),.02,16));}
    @Override public void tick(){
        if(!tiles.valid()){onClose();return;}
        host.refresh();updateGeometry(false);
        if(probe.tick(scan())||nodeRefresh++%20==0)refreshNodes();
        visible=view.visible(mapW,mapH);colorTiles=xaeroMix==0?List.of():view.colors(mapW,mapH,minecraft.getWindow().getGuiScale());
        tiles.tick(visible,colorTiles);
        if(buildButton!=null)buildButton.active=path!=null&&applied==doc.revision();
    }
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial) {
        if(scene){
            super.render(g,mouseX,mouseY,partial);
            boolean bed=diagnosticPlan!=null&&diagnosticPlan.designRequest().pavingExisting();
            String legend=bed?"蓝色轮廓为伪装猫路基":spanIndex<0?"绿：伸缩横梁　蓝：网架　黄：接触线":spanLabel();
            g.drawString(font,legend,8,34,0xffffffff,true);return;
        }
        g.fill(0,0,width,height,0xff202124);g.fill(4,57,panel,height-42,new int[]{0xff293139,0xff302e39,0xff293530,0xff373229,0xff2e352c,0xff2a3039}[tab]);g.fill(mapX,mapY,mapX+mapW,mapY+mapH,0xff30312e);
        g.enableScissor(mapX,mapY,mapX+mapW,mapY+mapH);
        for(var key:visible){var tile=tiles.cache.get(key);if(tile==null)continue;var a=screen(key.originX(),key.originZ());int x=(int)Math.floor(a.x()),y=(int)Math.floor(a.z()),size=(int)Math.ceil(key.span()*view.scale())+1;g.blit(tile.texture,x,y,size,size,0,0,32,32,32,32);
        }
        boolean drewXaero=false;
        if(xaeroMix>0){
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();g.setColor(1,1,1,xaeroMix/100f);
            int side=RailMapSource.COLOR_SIDE;
            for(var key:colorTiles){
                var overlay=tiles.overlay(key);if(overlay==null)continue;drewXaero=true;
                var a=screen(key.originX(),key.originZ());var b=screen(key.originX()+key.span(),key.originZ()+key.span());
                int x=(int)Math.floor(a.x()),y=(int)Math.floor(a.z());
                g.blit(overlay,x,y,(int)Math.floor(b.x())-x,(int)Math.floor(b.z())-y,0,0,side,side,side,side);
            }
            g.setColor(1,1,1,1);
        }
        for(var key:visible){
            var tile=tiles.cache.get(key);if(tile==null)continue;
            for(var c:tile.contours(contour)){var p=screen(key.originX()+c.x1(),key.originZ()+c.z1());var q=screen(key.originX()+c.x2(),key.originZ()+c.z2());line(g,p.x(),p.z(),q.x(),q.z(),c.height()%(contour*5)==0?0xffb7b797:0x887b896e,1);}
        }
        List<V> hoveredTrack=null;
        var cursor=view.world(mouseX-mapX,mouseY-mapY,mapW,mapH);
        double nearest=inside(mouseX,mouseY)&&menuNode==null?5/view.scale():-1;
        for(var track:existingLines)for(int i=1;i<track.size();i++){
            var a=track.get(i-1);var b=track.get(i);
            var p=screen(a.x(),a.z());var q=screen(b.x(),b.z());
            if(Math.max(p.x(),q.x())<mapX||Math.min(p.x(),q.x())>mapX+mapW||
                Math.max(p.z(),q.z())<mapY||Math.min(p.z(),q.z())>mapY+mapH)continue;
            line(g,p.x(),p.z(),q.x(),q.z(),0xffbcc1c7,2);
            if(nearest>=0){
                double d=segmentDistance(cursor.x(),cursor.z(),a,b);
                if(d<nearest){nearest=d;hoveredTrack=track;}
            }
        }
        drawRoute(g);
        for(var rail:continuedRails)drawHighlight(g,rail,0xff87e5ff);
        drawHighlight(g,invalidTransition,0xffff514d);
        drawHighlight(g,menuTrack.isEmpty()?hoveredTrack:menuTrack,0xff52e8d4);
        for(var entry:handles.entrySet())for(var handle:entry.getValue()){
            if(handle.control()>=0&&handle.lane()==doc.activeId())continue;
            var at=handle.position();
            var p=screen(at.x(),at.z());g.renderOutline((int)p.x()-3,(int)p.z()-3,7,7,RailMapScene.color(entry.getKey()));
        }
        if(dragFrame>=0&&pickedMast!=null){
            var origin=pickedMast.foot();var from=screen(origin.x(),origin.z());
            double dx=mouseX-rightX,dy=mouseY-rightY;line(g,from.x(),from.z(),from.x()+dx,from.z()+dy,0xffffcf74,2);
            g.renderOutline((int)(from.x()+dx)-6,(int)(from.z()+dy)-6,13,13,0xffffcf74);
        }
        var delta=dragDelta(dragX,dragY);
        if(!moving.isEmpty())drawDrag(g,delta);
        if(!moving.isEmpty()&&snapGuide!=null){
            var a=screen(snapGuide.foot().x(),snapGuide.foot().z());var b=screen(snapGuide.target().x(),snapGuide.target().z());
            line(g,a.x(),a.z(),b.x(),b.z(),0xff66e0e4,2);
            g.drawString(font,fmt(laneSpacing)+" m",(int)b.x()+8,(int)b.z()-11,0xff8ff8ff,true);
        }
        for(var pos:surveyEnds){
            var p=screen(pos.getX()+.5,pos.getZ()+.5);
            g.renderOutline((int)p.x()-8,(int)p.z()-8,17,17,0xffffbb58);
        }
        for(var point:moving.isEmpty()?selection:drag.points()){
            var at=point.position();var origin=screen(at.x(),at.z());
            var dest=screen(at.x()+delta.x(),at.z()+delta.z());
            int color=moving.isEmpty()||dragError.isEmpty()?0xffffc35e:0xffff514d;
            if(!moving.isEmpty())line(g,origin.x(),origin.z(),dest.x(),dest.z(),color,1);
            g.renderOutline((int)dest.x()-7,(int)dest.z()-7,15,15,color);
        }
        if(moving.isEmpty()&&selection.isEmpty()&&drawing&&shift()&&(extendFrom!=null||selected>=0&&selected<doc.state().points().size())&&inside(mouseX,mouseY)){
            var origin=drawingOrigin();var end=placementPoint(mouseX,mouseY,origin);
            var a=screen(origin.x(),origin.z());var b=screen(end.x(),end.z());line(g,a.x(),a.z(),b.x(),b.z(),0xfff9e785,2);
            g.drawString(font,fmt(Math.toDegrees(lockedAngle()))+"°",(int)b.x()+5,(int)b.z(),0xffffffff,true);
        }
        var controls=visibleControls();for(int i=0;i<controls.size();i++){var p=screen(controls.get(i).x(),controls.get(i).z());if(i>0){var q=screen(controls.get(i-1).x(),controls.get(i-1).z());line(g,p.x(),p.z(),q.x(),q.z(),0x887bb4c2,1);}int x=(int)p.x(),y=(int)p.z();g.fill(x-4,y-4,x+5,y+5,i==selected?0xffffce66:0xfff4f1e6);g.drawString(font,"P"+(i+1),x+7,y-4,0xfff4f1e6,false);}
        for(var pos:junctions){var p=screen(pos.getX()+.5,pos.getZ()+.5);int x=(int)p.x(),y=(int)p.z();g.renderOutline(x-5,y-5,11,11,plannedNodes.containsKey(pos)?0xff55d8ea:0xff55ed94);}
        var plan=overheadPlan();
        if(plan!=null&&plan.placement().route().active()){
            for(var part:plan.blocks.entrySet()){
                var at=part.getKey();var p=screen(at.getX()+.5,at.getZ()+.5);
                if(inside(p.x(),p.z()))g.fill((int)p.x()-1,(int)p.z()-1,(int)p.x()+2,(int)p.z()+2,0xff80c9e4);
            }
            for(var wire:plan.wires){var a=screen(wire.from().getX()+.5,wire.from().getZ()+.5);var b=screen(wire.to().getX()+.5,wire.to().getZ()+.5);line(g,a.x(),a.z(),b.x(),b.z(),0xffc592ea,2);}
        }
        if(plan!=null){
            for(var mast:plan.masts){
                var mark=screen(mast.foot().x(),mast.foot().z());
                if(inside(mark.x(),mark.z()))g.renderOutline((int)mark.x()-3,(int)mark.z()-3,7,7,0xfff4c478);
            }
            for(var cell:plan.stretchPreview){var p=screen(cell.getX()+.5,cell.getZ()+.5);g.fill((int)p.x()-1,(int)p.z()-1,(int)p.x()+2,(int)p.z()+2,0xff79efaa);}
            if(!plan.spanStations.isEmpty()){
                var at=plan.spanStations.get(Math.min(frameIndex,plan.spanStations.size()-1));var p=screen(at.x(),at.z());
                g.renderOutline((int)p.x()-7,(int)p.z()-7,15,15,0xffffcb5a);
            }
            for(var entry:plan.poses.entrySet()){
                var hostPos=entry.getKey();var p=screen(hostPos.getX()+.5+entry.getValue().dx(),hostPos.getZ()+.5+entry.getValue().dz());
                if(inside(p.x(),p.z()))g.fill((int)p.x()-1,(int)p.z()-1,(int)p.x()+2,(int)p.z()+2,0xff8bd1dd);
            }
            for(var wire:plan.terminalWires){var a=plan.terminalPosition(wire.from(),wire.fromId());var b=plan.terminalPosition(wire.to(),wire.toId());if(a!=null&&b!=null){var p=screen(a.x,a.z);var q=screen(b.x,b.z);line(g,p.x(),p.z(),q.x(),q.z(),0xff97dbac,1);}}
            for(var wire:plan.pwWires){
                var a=plan.pwPosition(wire.from(),wire.port(),false);var b=plan.pwPosition(wire.to(),wire.toPort(),false);
                var p=screen(a.x,a.z);var q=screen(b.x,b.z);line(g,p.x(),p.z(),q.x(),q.z(),0xffc592ea,1);
            }
        }
        inspect(plan);
        if(spanIndex>=0){
            var span=plan.contactSpans.get(spanIndex);drawHighlight(g,List.of(span.from(),span.to()),0xffff7948);
        }
        RailPlan.Conflict hovered=null;var conflicts=conflicts();for(var c:conflicts){var p=screen(c.pos().getX()+.5,c.pos().getZ()+.5);if(!inside(p.x(),p.z()))continue;int x=(int)p.x(),y=(int)p.z();g.renderOutline(x-4,y-4,9,9,0xffff4e4e);line(g,x-3,y-3,x+4,y+4,0xffff4e4e,1);line(g,x-3,y+3,x+3,y-3,0xffff4e4e,1);if(inside(mouseX,mouseY)&&Math.hypot(mouseX-x,mouseY-y)<9)hovered=c;}
        if(minecraft.player!=null){var p=screen(minecraft.player.getX(),minecraft.player.getZ());g.fill((int)p.x()-2,(int)p.z()-2,(int)p.x()+3,(int)p.z()+3,0xff5bbdff);}
        g.disableScissor();g.drawString(font,"N ↑  北 / -Z",mapX+8,mapY+7,0xfff1f1db,false);String detail=(drewXaero?"Xaero "+colorTiles.getFirst().span()/RailMapSource.COLOR_SIDE+"m · ":"")+"等高距 "+contour+"m";
        g.drawString(font,detail,width-16-font.width(detail),mapY+7,0xfff1f1db,false);
        if(!probe.status.isEmpty()){
            var label=font.plainSubstrByWidth(probe.status,mapW-16);
            g.drawString(font,label,width-16-font.width(label),mapY+19,0xff96ffbb,true);
        }
        double scale=Math.pow(10,Math.floor(Math.log10(100/view.scale())));int bar=(int)(scale*view.scale());g.fill(mapX+8,mapY+mapH-15,mapX+8+bar,mapY+mapH-13,0xffeee8c8);g.drawString(font,fmt(scale)+"m",mapX+10,mapY+mapH-27,0xffeee8c8,false);
        if(profileH>0)drawProfile(g,mouseX,mouseY);drawLabels(g);
        if(inside(mouseX,mouseY)){var p=view.world(mouseX-mapX,mouseY-mapY,mapW,mapH);short y=tiles.height(p.x(),p.z());String s=String.format(Locale.ROOT,"X %.0f  Z %.0f  地面 %s",p.x(),p.z(),y==RailMapGeometry.UNKNOWN?"未知":Short.toString(y));g.drawString(font,s,mapX+6,mapY+mapH-40,0xffffffff,false);}
        String feedback=message.isEmpty()||!invalidTransition.isEmpty()?geometryError:message;if(!conflicts.isEmpty())feedback="红色冲突 "+conflicts.size()+" 处 · "+feedback;
        if(!moving.isEmpty()&&!dragError.isEmpty())feedback=dragError;
        g.drawString(font,font.plainSubstrByWidth(feedback==null?"":feedback,width-16),8,height-36,geometryError.isEmpty()?0xffe8d39c:0xffff8d82,false);
        g.drawString(font,font.plainSubstrByWidth(host.feedback(),width-16),8,height-24,0xffc4d6df,false);
        String hint=tab==4?"Ctrl 选实轨端点 · 右键设区间 · Shift 右拖柱脚 · 右键翻向":tab==5?"左键续画 · 右键分岔 · Ctrl 多选 · 右键建连接 · Shift 右拖 · 左 Alt 锁轴":tiles.sourceStatus()+" · "+tiles.message;
        g.drawString(font,font.plainSubstrByWidth(spanIndex>=0?spanLabel():hint,width-16),8,height-12,0xffbacdd5,false);
        super.render(g,mouseX,mouseY,partial);
        if(hovered!=null)g.renderComponentTooltip(font,List.of(Component.literal(hovered.pos().toShortString()),Component.literal(hovered.reason())),mouseX,mouseY);
    }
    private List<RailPlan.Conflict> conflicts(){return applied==doc.revision()?host.conflicts():List.of();}
    private Point screen(double x,double z){var p=view.screen(x,z,mapW,mapH);return new Point(p.x()+mapX,p.z()+mapY);}
    private static double segmentDistance(double x,double z,V a,V b){
        double dx=b.x()-a.x(),dz=b.z()-a.z(),len=dx*dx+dz*dz;
        double t=len==0?0:Math.clamp(((x-a.x())*dx+(z-a.z())*dz)/len,0,1);
        return Math.hypot(x-a.x()-t*dx,z-a.z()-t*dz);
    }
    private void drawHighlight(GuiGraphics g,List<V> points,int color){
        if(points==null)return;
        for(int i=1;i<points.size();i++){
            var p=screen(points.get(i-1).x(),points.get(i-1).z());
            var q=screen(points.get(i).x(),points.get(i).z());
            line(g,p.x(),p.z(),q.x(),q.z(),color,3);
        }
    }
    private void drawRoute(GuiGraphics g){
        for(var entry:inactiveLines.entrySet())for(int i=1;i<entry.getValue().size();i++){var points=entry.getValue();var a=screen(points.get(i-1).x(),points.get(i-1).z());var b=screen(points.get(i).x(),points.get(i).z());line(g,a.x(),a.z(),b.x(),b.z(),entry.getKey()==invalidLane?0xffff514d:RailMapScene.color(entry.getKey()),2);}

        if(path==null)return;var bounds=routeBounds;int n=polyline.size()-1;var segments=applied==doc.revision()?host.segments():List.<RailTerrain.Segment>of();
        for(int i=1;i<=n;i++){double station=path.length()*i/n;var a=polyline.get(i-1);var b=polyline.get(i);var p=screen(a.x(),a.z());var q=screen(b.x(),b.z());int color=0xffffd27b;
            for(var s:segments)if(station>=s.start()&&station<=s.end()){color=switch(s.kind()){case BRIDGE->0xff54d5e7;case TUNNEL->0xffc28bf2;case CUT->0xffefa451;case FILL->0xff74d98a;case BED->0xff69a9dc;default->0xfff07878;};break;}
            line(g,p.x(),p.z(),q.x(),q.z(),invalidLane==doc.activeId()?0xffff514d:color,2);
            double dx=b.x()-a.x(),dz=b.z()-a.z(),len=Math.hypot(dx,dz);if(len>0)for(double d:new double[]{bounds[0],bounds[1]}){var u=screen(a.x()+dz/len*d,a.z()-dx/len*d);var v=screen(b.x()+dz/len*d,b.z()-dx/len*d);line(g,u.x(),u.z(),v.x(),v.z(),0x8876cfcb,1);}
        }
        for(double s=0;s<=path.length();s+=100){var a=mapAxis.at(path,s);var p=screen(a.x(),a.z());if(p.x()>mapX&&p.x()<mapX+mapW&&p.z()>mapY&&p.z()<mapY+mapH)g.drawString(font,"K"+fmt(s/1000), (int)p.x()+3,(int)p.z()+5,0xffffe5a9,false);}
    }
    private void drawProfile(GuiGraphics g,int mx,int my) {
        g.fill(mapX,profileY,mapX+mapW,profileY+profileH,0xff202b34);g.drawString(font,"纵断面：黄=路径基准高程，绿=近似地面；未知处断开",mapX+6,profileY+4,0xffcdd8d2,false);
        if(path==null)return;int n=Math.min(256,Math.max(2,mapW-16));double[] ys=new double[n+1],ground=new double[n+1];double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        for(int i=0;i<=n;i++){var p=path.at(path.length()*i/n);ys[i]=p.y();short h=tiles.height(p.x(),p.z());ground[i]=h==RailMapGeometry.UNKNOWN?Double.NaN:h;min=Math.min(min,ys[i]);max=Math.max(max,ys[i]);if(!Double.isNaN(ground[i])){min=Math.min(min,ground[i]);max=Math.max(max,ground[i]);}}
        min-=5;max+=5;int top=profileY+20,bottom=profileY+profileH-15;g.enableScissor(mapX,profileY,mapX+mapW,profileY+profileH);
        for(int i=1;i<=n;i++){double x1=mapX+8+(mapW-16.0)*(i-1)/n,x2=mapX+8+(mapW-16.0)*i/n;line(g,x1,bottom-(ys[i-1]-min)/(max-min)*(bottom-top),x2,bottom-(ys[i]-min)/(max-min)*(bottom-top),0xffffce73,2);if(Double.isFinite(ground[i-1])&&Double.isFinite(ground[i]))line(g,x1,bottom-(ground[i-1]-min)/(max-min)*(bottom-top),x2,bottom-(ground[i]-min)/(max-min)*(bottom-top),0xff80b97c,1);}
        g.drawString(font,String.format(Locale.ROOT,"Y %.1f → %.1f   长 %.1fm",ys[0],ys[n],path.length()),mapX+6,profileY+profileH-12,0xffcad6d1,false);
        if(mx>=mapX&&mx<mapX+mapW&&my>=profileY&&my<profileY+profileH){double s=Math.clamp((mx-mapX-8)/(mapW-16.0),0,1)*path.length();var p=path.at(s);line(g,mx,top,mx,bottom,0x99ffffff,1);double grade=path.frame(s,0,0,false,0).tangent().y()/path.frame(s,0,0,false,0).tangent().horizontal()*1000;g.drawString(font,String.format(Locale.ROOT,"%.1fm / Y%.2f / %.2f‰",s,p.y(),grade),mapX+8,top,0xffffffff,false);}
        g.disableScissor();
    }
    private void drawLabels(GuiGraphics g){
        g.enableScissor(4,57,panel,height-42);
        if(tab==0&&branchDrawing()){g.drawWordWrap(font,Component.literal("在分岔点前方、所选一侧点击。继续点击可延长支线。"),10,122-sidebarScroll,panel-20,0xffd6e4e9);}
        if(tab==0&&!branchDrawing()){label(g,"点 "+(selected+1)+" / "+doc.state().points().size()+"（最多16）",110);label(g,"X",123);label(g,settings().contains(RailLaneLevel.Y)?"轨面 Y   "+fmt(settings().getDouble(RailLaneLevel.Y)):"Y",147);label(g,"Z",171);if(!settings().contains(RailLaneLevel.Y))label(g,"新点 Y",199);g.drawWordWrap(font,Component.literal("右键节点分岔，Shift 右拖节点移动。"),10,324-sidebarScroll,panel-20,0xffa9bdc2);}
        if(tab==5){
            int row=laneToolsY()+(parallelOptions?48:0)+73-sidebarScroll;
            for(var entry:RailProject.routes(settings()).entrySet()){
                if(entry.getValue().contains("RailExisting"))continue;
                g.fill(5,row+2,8,row+18,RailMapScene.color(entry.getKey()));row+=22;
            }
            g.drawString(font,"轨面 Y",10,row+7,0xffcad6d1,false);
        }
        if(tab==5&&parallelOptions){label(g,"总股数",laneToolsY()+4);label(g,"中心间距",laneToolsY()+27);}
        if(tab==5&&dialOpen)drawDial(g);
        if(tab==1){label(g,"半径 m",117);label(g,"缓和长",168);if(doc.state().alignment().mode()==2){label(g,"起始档",220);label(g,"直线长",244);label(g,"弯道角",268);}else {label(g,"超高角",222);label(g,"超高渐变",274);}g.drawWordWrap(font,Component.literal("选中弯点可调半径。"),10,341-sidebarScroll,panel-20,0xffa9bdc2);}
        if(tab==2&&settings().contains(RailLaneLevel.Y))label(g,"工程轨面 Y "+fmt(settings().getDouble(RailLaneLevel.Y)),99);
        if(tab==2&&!settings().contains(RailLaneLevel.Y)){label(g,"首段 ‰",71);label(g,"起点 Y",123);label(g,"变坡里程",155);label(g,"变坡后 ‰",179);label(g,"竖曲线长",203);label(g,"超高角",303);label(g,"超高渐变",355);g.drawWordWrap(font,Component.literal("变坡里程按水平距离计算。"),10,382-sidebarScroll,panel-20,0xffa9bdc2);}
        if(tab==4&&doc.bridge().enabled()){label(g,"最小退距",100);boolean fine=doc.bridge().precise();label(g,fine?"纵移（1/16 格）":"纵移（格）",124);label(g,fine?"横移（1/16 格）":"横移（格）",148);label(g,fine?"偏航（1/256 圈）":"偏航（度）",172);}
        if(tab==3){label(g,"路径编号",349);label(g,"工程路径 "+(doc.activeId()+1),252);label(g,"线路名",71);}
        g.disableScissor();
    }
    private static void line(GuiGraphics g,double x1,double y1,double x2,double y2,int color,float thickness){double dx=x2-x1,dy=y2-y1,len=Math.hypot(dx,dy);if(len<.01)return;g.pose().pushPose();g.pose().translate(x1,y1,0);g.pose().mulPose(new Quaternionf().rotationZ((float)Math.atan2(dy,dx)));g.fill(0,0,(int)Math.ceil(len),Math.max(1,(int)thickness),color);g.pose().popPose();}
    private boolean inside(double x,double y){return x>=mapX&&x<mapX+mapW&&y>=mapY&&y<mapY+mapH;}
    private double distance(double x,double y,V at){
        var p=screen(at.x(),at.z());return Math.hypot(x-p.x(),y-p.z());
    }
    private RailMapPoint pointAt(double x,double y){
        return pointAt(x,y,8);
    }
    private RailMapPoint pointAt(double x,double y,double radius){
        if(revision!=doc.revision())updateGeometry(true);
        RailMapPoint best=null;double nearest=radius;
        for(var lane:handles.values())for(var point:lane){
            double d=distance(x,y,point.position());
            if(d<radius&&(best==null||d<nearest-.15||Math.abs(d-nearest)<=.15&&point.lane()==doc.activeId()&&best.lane()!=doc.activeId())){
                nearest=d;best=point;
            }
        }
        return best;
    }
    private RailMapPoint dragPointAt(double x,double y){
        var hit=pointAt(x,y);
        if(hit!=null)return hit;
        // Only the active lane draws P labels. A nearby marker takes priority.
        for(var point:handles.getOrDefault(doc.activeId(),List.of())){
            if(point.control()<0)continue;
            var pos=screen(point.position().x(),point.position().z());
            int left=(int)pos.x()+7,top=(int)pos.z()-4;
            if(x>=left&&x<left+font.width("P"+(point.control()+1))&&y>=top&&y<top+font.lineHeight)return point;
        }
        return pointAt(x,y,12);
    }
    private NodePick branchNode(RailMapPoint point){
        if(point==null||!Double.isFinite(point.station()))return null;
        var hit=resolve(point);
        if(hit.anchor().junction())return hit;
        // At a shared node the active branch end is drawn on top of its parent.
        var draft=settings();
        var route=RailProject.routes(draft).get(point.lane());
        var links=draft.getCompound(RailProject.KEY);
        var anchors=RailAnchors.load(route.getCompound("RailAnchors"));
        for(boolean start:new boolean[]{true,false}){
            var anchor=start?anchors.start():anchors.end();
            if(anchor==null||!anchor.junction()||!anchor.pos().equals(hit.anchor().pos()))continue;
            var parents=links.getCompound(start?"Parents":"EndParents");
            var key=Integer.toString(point.lane());
            if(!parents.contains(key))continue;
            for(var candidate:handles.getOrDefault(parents.getInt(key),List.of())){
                if(!Double.isFinite(candidate.station())||candidate.position().distance(point.position())>1e-5)continue;
                var parent=resolve(candidate);
                if(parent.anchor().junction()&&parent.anchor().pos().equals(anchor.pos()))return parent;
            }
        }
        return hit;
    }
    private NodePick resolve(RailMapPoint point){
        if(point==null)return null;
        if(!Double.isFinite(point.station()))throw new IllegalArgumentException("此控制点不在轨面节点上，请选择同股彩色节点");
        if(anchorRevision!=doc.revision()){anchorRevision=doc.revision();anchorCache.clear();}
        var stations=anchorCache.computeIfAbsent(point.lane(),id->{
            var plan=host.civilDesign(RailProject.routes(settings()).get(id));
            var byStation=new TreeMap<Double,RailAnchors.Anchor>();
            for(var anchor:plan.designNodes().values())byStation.put(plan.nodeStations.get(anchor.pos()),anchor);
            return byStation;
        });
        var entry=stations.ceilingEntry(point.station()-1e-5);
        if(entry==null||Math.abs(entry.getKey()-point.station())>1e-5)
            throw new IllegalArgumentException("此处没有可接入的单线节点，请检查超高及轨基模板");
        return new NodePick(point.lane(),entry.getValue(),point.baseline());
    }
    private V dragDelta(double x,double y){
        if(moving.isEmpty())return new V(0,0,0);
        boolean constrained=leftAltHeld||com.mojang.blaze3d.platform.InputConstants.isKeyDown(minecraft.getWindow().getWindow(),GLFW.GLFW_KEY_LEFT_ALT);
        var raw=new V((x-rightX)/view.scale(),0,(y-rightY)/view.scale());
        snapGuide=null;
        if(snapLanes&&!constrained&&grabbed!=null&&drag.whole(grabbed.lane())){
            var line=grabbed.lane()==doc.activeId()?polyline:inactiveLines.get(grabbed.lane());
            if(line!=null&&line.size()>=2){
                var anchor=grabbed.position();var target=anchor.add(raw);
                int near=0;
                for(int i=1;i<line.size();i++)if(line.get(i).distance(anchor)<line.get(near).distance(anchor))near=i;
                var tangent=line.get(Math.min(line.size()-1,near+1)).sub(line.get(Math.max(0,near-1))).unit();
                if(grabbed.lane()!=doc.activeId())checkSpacing(polyline,tangent,target,raw);
                inactiveLines.forEach((id,ref)->{if(id!=grabbed.lane())checkSpacing(ref,tangent,target,raw);});
                for(var ref:existingLines)checkSpacing(ref,tangent,target,raw);
                if(snapGuide!=null)return snapGuide.delta();
            }
        }
        return RailMapPoint.displacement(raw.x(),raw.z(),baseK,constrained);
    }
    private void checkSpacing(List<V> ref,V tangent,V target,V raw){
        double tolerance=Math.clamp(7/view.scale(),.25,2);
        for(int i=1;i<ref.size();i++){
            var a=ref.get(i-1);var span=ref.get(i).sub(a);double length=span.horizontal();
            if(length<1e-5)continue;
            var axis=new V(span.x()/length,0,span.z()/length);
            if(Math.abs(axis.dot(tangent))<.985*tangent.horizontal())continue;
            var offset=target.sub(a);double u=offset.dot(axis)/length;if(u<0||u>1)continue;
            var foot=a.add(span.mul(u));if(Math.abs(foot.y()-target.y())>1.5)continue;
            var normal=new V(-axis.z(),0,axis.x());double side=offset.dot(normal);
            double correction=Math.copySign(laneSpacing,side)-side,error=Math.abs(correction);
            if(error>tolerance||snapGuide!=null&&error>=snapGuide.error())continue;
            var move=normal.mul(correction);snapGuide=new LaneSnap(raw.add(move),foot,target.add(move),error);
        }
    }
    private void copySections(){
        RailPath.require(!selection.isEmpty(),"请先 Ctrl 选择要复制的节点");
        var routes=RailProject.routes(settings());
        var groups=new LinkedHashMap<Integer,List<RailMapPoint>>();
        for(var point:selection)groups.computeIfAbsent(point.lane(),id->new ArrayList<>()).add(point);
        var copied=new ArrayList<CompoundTag>();
        for(var group:groups.entrySet()){
            var route=routes.get(group.getKey());
            var picks=group.getValue();
            var state=RailMapDocument.decode(route);
            if(state.points().size()>1){
                var source=host.path(route);
                var stations=picks.stream().mapToDouble(RailMapPoint::station).summaryStatistics();
                RailPath.require(Double.isFinite(stations.getMin()),"请选择位于路径上的轨道节点");
                state=RailMapSection.extract(route,source,stations.getMin(),stations.getMax(),picks.stream().map(RailMapPoint::station).toList());
            }
            copied.add(RailMapSection.detached(route,state));
        }
        copiedSections=List.copyOf(copied);copyOrigin=selection.getFirst().position();
        message="已复制 "+copied.size()+" 股 · 将鼠标移到目标位置，Ctrl+V 粘贴";
    }
    private void pasteSections(){
        RailPath.require(!copiedSections.isEmpty(),"请先 Ctrl+C 复制路径");
        RailPath.require(inside(pointerX,pointerY),"请将鼠标移到地图上的粘贴位置");
        var target=view.world(pointerX-mapX,pointerY-mapY,mapW,mapH);
        int dx=(int)(Math.floor(target.x())-Math.floor(copyOrigin.x())),dz=(int)(Math.floor(target.z())-Math.floor(copyOrigin.z()));
        var next=settings();var projectLevel=defaultLaneLevel(next);
        for(var saved:copiedSections){
            if(!next.getList("PathPoints",Tag.TAG_COMPOUND).isEmpty()||next.contains("RailExisting"))next=RailProject.slot(next,0,true);
            var copy=saved.copy();copy.put(RailProject.KEY,next.getCompound(RailProject.KEY));next=copy;
            for(var tag:copy.getList("PathPoints",Tag.TAG_COMPOUND)){
                var p=(CompoundTag)tag;p.putInt("X",p.getInt("X")+dx);p.putInt("Z",p.getInt("Z")+dz);
            }
            if(projectLevel!=null&&copy.contains(RailLaneLevel.Y))RailLaneLevel.set(copy,projectLevel,host.axis(copy));
            if(RailMapDocument.decode(copy).points().size()>1)host.path(copy).trackStations();
        }
        keepView(next);message="已粘贴 "+copiedSections.size()+" 股 · Ctrl+Z 撤销";
    }
    @Override public void mouseMoved(double x,double y){
        pointerX=x;pointerY=y;
        if(!moving.isEmpty()){dragX=x;dragY=y;}
        super.mouseMoved(x,y);
    }
    private static List<V> sampleLine(RailPath route,RailMapAxis axis,boolean active){
        int count=Math.clamp((int)Math.ceil(route.length()/(active?1:4)),1,4096);
        var samples=new ArrayList<V>(count+1);
        for(int i=0;i<=count;i++)samples.add(axis.at(route,route.length()*i/count));
        return samples;
    }
    private void drawDrag(GuiGraphics g,V delta){
        if(!delta.equals(previewDelta)){
            previewDelta=delta;
            dragLines.clear();
            dragError="";
            if(delta.horizontal()==0)return;
            try{
                var paths=drag.preview(delta,host::path);
                for(int id:drag.lanes()){
                    if(drag.whole(id)){
                        var line=id==doc.activeId()?polyline:inactiveLines.get(id);
                        if(line!=null)dragLines.add(line.stream().map(p->p.add(delta)).toList());
                    }else if(paths.containsKey(id)){
                        dragLines.add(sampleLine(paths.get(id),host.axis(drag.original(id)),id==doc.activeId()));
                    }
                }
            }catch(RuntimeException ex){
                dragLines.clear();
                dragError=Objects.toString(ex.getMessage(),"无法生成线路");
            }
        }
        for(var line:dragLines)drawHighlight(g,line,0xffffc35e);
    }
    private void finishMove(V delta){
        if(delta.x()==0&&delta.z()==0)return;
        var result=drag.apply(delta,id->invalidLane=id,host::path);
        var routes=RailProject.routes(result.draft());
        for(int id:drag.lanes()){
            invalidLane=id;
            if(RailMapDocument.decode(routes.get(id)).points().size()>=2)host.path(routes.get(id)).trackStations();
        }
        doc.switchRoute(result.draft());invalidLane=-1;extendFrom=null;
        updateGeometry(true);
        selection.clear();
        for(var entry:handles.entrySet())for(var point:entry.getValue())
            if(drag.whole(entry.getKey())||result.selectedControls().getOrDefault(entry.getKey(),Set.of()).contains(point.control()))selection.add(point);
        message="已移动 "+moving.size()+" 个节点";
    }
    private int laneToolsY(){return dialOpen?219:134;}
    private String kLabel(){return String.format(Locale.ROOT,"K%02d",baseK);}
    private void drawDial(GuiGraphics g){
        int x=panel/2,y=173-sidebarScroll;
        for(int i=0;i<32;i++){
            double a=i*Math.PI/16;
            double dx=Math.sin(a),dy=Math.cos(a);
            line(g,x+dx*(i%4==0?23:27),y+dy*(i%4==0?23:27),x+dx*30,y+dy*30,0xffb6c2ce,1);
        }
        double a=baseK*Math.PI/128;
        line(g,x,y,x+Math.sin(a)*29,y+Math.cos(a)*29,0xffffcb72,2);
        g.drawCenteredString(font,"北",x,y-40,0xffd7dce2);
        g.drawCenteredString(font,"南",x,y+32,0xffd7dce2);
    }
    private boolean overDial(double x,double y){
        return tab==5&&dialOpen&&y>=60&&y<height-42&&Math.hypot(x-panel/2,y-173+sidebarScroll)<=32;
    }
    private void setBase(int k){
        baseK=Math.floorMod(k,256);headingScrolled=false;
        var next=settings();var project=next.getCompound(RailProject.KEY);
        project.putInt("BaseK",baseK);next.put(RailProject.KEY,project);doc.switchRoute(next);rebuild();
    }
    private double relativeHeading(){
        var points=doc.state().points();
        V tangent=null;
        if(extendFrom!=null)tangent=extendFrom.anchor().tangent();
        else if(selected>=0&&points.size()>=2&&selected<points.size()){
            if(path!=null&&(selected==0||selected==points.size()-1)){
                tangent=path.frame(selected==0?0:path.length(),0,0,false,0).tangent().mul(selected==0?-1:1);
            }else tangent=selected==0?points.get(0).sub(points.get(1)):points.get(selected).sub(points.get(selected-1));
        }
        return tangent==null?0:(RailAlignment.bearing(tangent)*128/Math.PI-baseK)/8;
    }
    private double lockedAngle(){
        int step=headingScrolled?angleStep:0;
        return Math.floorMod(baseK+8*step,256)*Math.PI/128;
    }
    private List<V> visibleControls(){
        var lane=handles.get(doc.activeId());
        if(lane==null||revision!=doc.revision())return doc.state().points();
        return lane.stream().filter(p->p.control()>=0).map(RailMapPoint::position).toList();
    }
    private V drawingOrigin(){
        if(extendFrom!=null)return extendFrom.drawingOrigin();
        var visible=visibleControls().get(selected);
        return new V(visible.x(),doc.state().points().get(selected).y(),visible.z());
    }
    private V placementPoint(double x,double y,V origin){
        var p=view.world(x-mapX,y-mapY,mapW,mapH);
        if(origin==null||!shift())return RailMapDocument.grid(p.x(),origin==null?firstY:origin.y(),p.z());
        var dir=RailAlignment.direction(lockedAngle());
        double length=Math.max(1,(p.x()-origin.x())*dir.x()+(p.z()-origin.z())*dir.z());
        return RailMapDocument.grid(origin.x()+dir.x()*length,origin.y(),origin.z()+dir.z()*length);
    }
    private NodePick refreshedPick(CompoundTag project,NodePick pick){
        var design=host.civilDesign(RailProject.routes(project).get(pick.lane()));
        var anchor=design.designNodes().get(pick.anchor().pos());
        RailPath.require(anchor!=null&&anchor.center().distance(pick.anchor().center())<1e-6,"续铺后所选接点位置已改变，请重新选点");
        return new NodePick(pick.lane(),anchor.facing(pick.anchor().tangent()),design.path.at(design.nodeStations.get(anchor.pos())));
    }
    private NodePick extendReceivingEnd(CompoundTag project,NodePick end){
        var route=RailProject.routes(project).get(end.lane());
        var state=RailMapDocument.decode(route);
        var path=host.path(route);
        boolean start=path.at(0).distance(end.baseline())<path.at(path.length()).distance(end.baseline());
        var anchors=RailAnchors.load(route.getCompound("RailAnchors"));
        RailPath.require((start?anchors.start():anchors.end())==null,"此端已经绑定其他轨道，请选择父线接点");
        RailPath.require(state.alignment().mode()==3||state.alignment().mode()==0&&state.points().size()==2,"此端请先手动续画一段，再选原端点分岔");
        var controls=route.getList("PathPoints",Tag.TAG_COMPOUND);
        RailPath.require(controls.size()<16,"接收股道的控制点已满");
        var tip=start?state.points().getFirst():state.points().getLast();
        var heading=path.frame(start?0:path.length(),0,0,false,0).tangent();
        var outside=tip.add(heading.mul(start?-32:32));
        var point=new CompoundTag();
        point.putInt("X",(int)Math.floor(outside.x()));point.putInt("Y",(int)Math.floor(outside.y()));point.putInt("Z",(int)Math.floor(outside.z()));
        controls.add(start?0:controls.size(),point);
        var updatedSpec=state.alignment().mode()==3?state.alignment():RailAlignment.Spec.nodes(0).shifted(state.alignment().shiftX(),state.alignment().shiftZ());
        if(start&&!updatedSpec.spans().isEmpty()){
            var shifted=new HashMap<Integer,RailCurveSpan>();
            updatedSpec.spans().forEach((index,shape)->shifted.put(index+1,shape));
            updatedSpec=updatedSpec.withSpans(shifted);
        }
        var alignment=RailAlignmentIO.save(updatedSpec);
        if(start)alignment.putInt("StraightMask",state.alignment().straightMask()<<1);
        route.put("RailAlignment",alignment);
        var design=host.civilDesign(route);
        var s=design.path.controlStations().get(start?1:controls.size()-2);
        var joint=design.designNodes().values().stream().filter(n->n.junction()&&Math.abs(design.nodeStations.get(n.pos())-s)<1e-5)
            .findFirst().orElseThrow(()->new IllegalArgumentException("原端点无法设岔，请调整接收股的末段"));
        return new NodePick(end.lane(),joint,design.path.at(s));
    }
    private void connection(CompoundTag project,NodePick first,NodePick second,V end){
        var a=first.anchor().facing(end.sub(first.anchor().center()));
        var b=second==null?null:second.anchor().facing(a.center().sub(end));
        if(b!=null&&a.pos().equals(b.pos()))throw new IllegalArgumentException("请选择不同的节点");
        var next=RailProject.slot(project,0,true);
        next.putBoolean("RailTrackAxis",true);
        next.put("RailAlignment",RailAlignmentIO.save(RailAlignment.Spec.nodes(0)));
        next.put("RailAnchors",new RailAnchors(a,b).save());
        next.putBoolean("RailSnap",false);next.putBoolean("RailOverrideGrade",false);
        var parent=RailProject.routes(project).get(first.lane());
        if(parent.contains(RailLaneLevel.Y)&&(b==null||Math.abs(a.center().y()-b.center().y())<1e-6)){
            next.putDouble(RailLaneLevel.Y,a.center().y());
            next.putFloat("RailGrade",0);
        }
        var baseline=first.drawingOrigin();
        double along=end.sub(baseline).dot(a.tangent());
        var target=b==null?new V(end.x(),baseline.y()+along*a.tangent().y(),end.z()):second.drawingOrigin();
        RailProject.points(next,baseline,target);
        RailProject.linkBranch(next,first.lane());
        if(second!=null)RailProject.linkEnd(next,second.lane());
        host.civilDesign(next).validatePlacement();
        keepView(next);selected=1;drawing=b==null;message=b==null?"继续点击可延长支线":"已连接两个节点，随所选轨道一同施工";
    }
    private RailPlan.Mast mastAt(double x,double y){
        var plan=overheadPlan();if(plan==null)return null;
        RailPlan.Mast nearest=null;double best=9;
        for(var mast:plan.masts){
            double d=distance(x,y,mast.foot());
            if(d<best){nearest=mast;best=d;}
        }
        return nearest;
    }
    private int frameAt(double x,double y){
        var plan=overheadPlan();if(plan==null)return -1;
        var mast=mastAt(x,y);if(mast!=null)return mast.section();
        var stations=plan.spanStations;int best=-1;double nearest=10;
        for(int i=0;i<stations.size();i++){
            var at=stations.get(i);double d=distance(x,y,at);
            if(d<nearest){nearest=d;best=i;}
        }
        if(best>=0||stations.isEmpty())return best;
        var p=view.world(x-mapX,y-mapY,mapW,mapH);
        for(var pos:plan.blocks.keySet())if(Math.hypot(pos.getX()+.5-p.x(),pos.getZ()+.5-p.z())*view.scale()<5){
            double min=Double.POSITIVE_INFINITY;
            for(int i=0;i<stations.size();i++){
                var at=stations.get(i);double v=Math.hypot(at.x()-p.x(),at.z()-p.z());
                if(v<min){min=v;best=i;}
            }
            break;
        }
        return best;
    }
    private void moveFrame(double x,double y){
        var a=view.world(rightX-mapX,rightY-mapY,mapW,mapH);var b=view.world(x-mapX,y-mapY,mapW,mapH);
        var plan=overheadPlan();double station=pickedMast.station();
        var t=plan.path.frame(station,0,0,false,0).tangent();var dx=b.x()-a.x();var dz=b.z()-a.z();
        var group=RailSpanGroup.load(settings().getCompound("RailSpanGroup"));var base=mastEdit(group,pickedMast);
        int along=(int)Math.round(dx*t.x()+dz*t.z()),side=(int)Math.round(dx*t.z()-dz*t.x());
        if(side!=0||along!=0)setFrame(group,RailSpanGroup.mastKey(frameIndex,pickedMast.lane()),base.move(side,along));
    }
    private void toggleSurveyEnd(BlockPos pos){
        closeMenu();selection.clear();extendFrom=null;
        if(!surveyEnds.remove(pos))surveyEnds.add(pos);
        message="已选 "+surveyEnds.size()+" 个实轨端点 · 右键续建、连接、补网或补铺路基";
    }
    private List<BlockPos> tracksAt(int bx,int bz){
        var level=minecraft.level;
        var candidates=new ArrayList<BlockPos>();
        if(!scan().contains(new BlockPos(bx,0,bz)))return candidates;
        for(int h=level.getMinBuildHeight();h<level.getMaxBuildHeight();h++){
            var pos=new BlockPos(bx,h,bz);
            if(probe.tracks.track(pos))candidates.add(pos);
        }
        return candidates;
    }
    private boolean selectSurveyEnd(double x,double y){
        var world=view.world(x-mapX,y-mapY,mapW,mapH);
        var candidates=tracksAt((int)Math.floor(world.x()),(int)Math.floor(world.z()));
        if(candidates.isEmpty()){
            var near=nodeAt(x,y);
            if(near==null)return false;
            for(var pos:junctions)if(pos.getX()==near.pos().getX()&&pos.getZ()==near.pos().getZ()&&probe.tracks.track(pos))candidates.add(pos);
        }
        if(candidates.isEmpty())return false;
        if(candidates.size()==1){toggleSurveyEnd(candidates.getFirst());return true;}
        candidates.sort(Comparator.comparingDouble(p->Math.abs(p.getY()-minecraft.player.getY())));
        showEndpointLayer(candidates,0,x,y);return true;
    }
    private void showEndpointLayer(List<BlockPos> layers,int index,double x,double y){
        closeMenu();var pos=layers.get(index);int w=Math.min(148,mapW);
        int left=Math.clamp((int)x,mapX,mapX+mapW-w),top=Math.clamp((int)y,mapY,Math.max(mapY,mapY+mapH-42));
        contextButtons.add(button("轨面 Y "+pos.getY()+" · 换层",left,top,w,()->showEndpointLayer(layers,(index+1)%layers.size(),x,y)));
        contextButtons.add(button(surveyEnds.contains(pos)?"移除补网端点":"选作补网端点",left,top+21,w,()->toggleSurveyEnd(pos)));
    }
    private void beginRightEdit(){
        // Shift may arrive after the button press and the first pan event.
        rightDown=false;
        view=rightView;
        var pick=dragPointAt(rightX,rightY);
        if(tab==4||pick==null){
            pickedMast=mastAt(rightX,rightY);
            if(pickedMast==null){
                int frame=frameAt(rightX,rightY);
                if(frame>=0){
                    var plan=overheadPlan();
                    pickedMast=new RailPlan.Mast(frame,-1,plan.spanStations.get(frame),plan.sectionStations.get(frame));
                }
            }
            if(pickedMast!=null){
                frameIndex=dragFrame=pickedMast.section();
                tab=4;rebuild();return;
            }
        }
        if(pick==null){
            message=nodeAt(rightX,rightY)!=null?"实轨节点位置已固定，请拖动草稿控制点":"请对准草稿节点或 P 编号拖动";
            return;
        }
        if(!selection.contains(pick)){selection.clear();selection.add(pick);}
        try{
            drag=new RailMapDrag(settings(),handles,selection,host::civilDesign);
            previewDelta=null;
            moving=List.copyOf(selection);grabbed=pick;
            dragX=pointerX;dragY=pointerY;extendFrom=null;
            message="拖动所选节点 · 左 Alt 沿基准轴移动 · Esc 取消";
        }catch(IllegalArgumentException ex){message=ex.getMessage();}
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        pointerX=x;pointerY=y;
        if(scene)return super.mouseClicked(x,y,button);
        if(button==0&&overDial(x,y)){setBase((int)Math.round(Math.atan2(x-panel/2,y-173+sidebarScroll)*128/Math.PI));return true;}
        if(!contextButtons.isEmpty()){
            if(button==0&&contextButtons.stream().anyMatch(item->item.isMouseOver(x,y)))return super.mouseClicked(x,y,button);
            closeMenu();
        }
        if(super.mouseClicked(x,y,button))return true;if(!inside(x,y))return false;setFocused(null);
        if(button==1){
            rightDown=true;rightDragged=false;rightX=x;rightY=y;rightView=view;
            if(shift())beginRightEdit();
            return true;
        }
        if(button==0&&pickTurn!=0){try{startBranch(nodeAt(x,y),pickTurn);}catch(IllegalArgumentException e){message=e.getMessage();}return true;}
        if(button==0&&ctrl()){
            try{
                var pick=pointAt(x,y);
                var nearby=tab==5?nodeAt(x,y):null;
                boolean real=nearby!=null&&probe.tracks.track(nearby.pos());
                if((tab==4||pick==null||!surveyEnds.isEmpty()||canFinish()||real)&&selectSurveyEnd(x,y))return true;
                if(pick==null||!surveyEnds.isEmpty())throw new IllegalArgumentException("请 Ctrl 点击实轨方块或已铺轨道节点");
                extendFrom=null;
                if(!selection.remove(pick))selection.add(pick);
                message="已选 "+selection.size()+" 点"+(selection.size()==2?" · 右键建立连接":"")+" · Ctrl+C 复制 · Shift 右拖移动";
            }catch(IllegalArgumentException ex){message=ex.getMessage();}
            return true;
        }
        if(button==0){selection.clear();surveyEnds.clear();}
        if(button==0&&diagnosticPlan!=null){
            int hit=nearestSpan(x,y);
            if(hit>=0){
                spanIndex=hit;
                if(!settings().contains("RailExisting")||frameAt(x,y)<0)return true;
            }
        }
        if(button==0&&settings().contains("RailExisting")){
            var i=frameAt(x,y);if(i>=0){frameIndex=i;tab=4;sidebarScroll=0;rebuild();return true;}
        }
        if(button==0&&branchDrawing()){
            if(!drawing)return true;
            var p=view.world(x-mapX,y-mapY,mapW,mapH);
            try{updateGeometry(true);var previous=path;if(doc.state().points().size()==1){var reference=settings();var anchor=RailAnchors.load(reference.getCompound("RailAnchors")).start();RailProject.points(reference,anchor.center(),anchor.center().add(anchor.tangent().mul(32)));previous=host.path(reference);}doc.extendToward(previous,p.x(),p.z());selected=doc.state().points().size()-1;message="";rebuild();}catch(IllegalArgumentException ex){message=ex.getMessage();}
            return true;
        }
        if(button!=0)return button==2;
        try{
            var pick=pointAt(x,y);
            if(pick!=null&&pick.control()>=0&&extendFrom==null){
                activate(pick.lane());selected=pick.control();headingScrolled=false;drawing=true;
                extendFrom=null;
                if(selected>0&&selected+1<doc.state().points().size())extendFrom=resolve(pick);
                rebuild();return true;
            }
            var node=extendFrom==null?resolve(pick):null;
            if(node!=null&&extendFrom==null){activate(node.lane());headingScrolled=false;extendFrom=node;drawing=true;message="点击下一节点，从此处续画";return true;}
            if(!drawing)return true;
            if(extendFrom!=null){connection(settings(),extendFrom,null,placementPoint(x,y,extendFrom.drawingOrigin()));return true;}
            var points=new ArrayList<>(doc.state().points());
            var at=selected>=0&&selected<points.size()?drawingOrigin():points.isEmpty()?null:points.getLast();
            var next=placementPoint(x,y,at);
            if(points.isEmpty()&&(tab==5||settings().getBoolean("RailTrackAxis")&&doc.state().alignment().mode()==3)){firstLanePoint(next);return true;}
            boolean prepend=selected==0&&points.size()>1;
            var bound=settings().getCompound("RailAnchors");
            if(bound.contains("Starts")){
                RailPath.require(!prepend&&!bound.contains("End"),"已绑定实轨末端，请拖动中间控制点或撤销连接");
                if(points.size()==1){
                    var entry=RailAnchors.Group.direction(RailAnchors.load(bound).group().starts());
                    double rise=next.sub(at).horizontal()*entry.y()/entry.horizontal();
                    next=RailMapDocument.grid(next.x(),at.y()+rise,next.z());
                }
            }
            if(at!=null&&mapAxis.lateral()!=0){
                var direction=next.sub(at);
                double h=direction.horizontal();
                if(h>1e-7){
                    double side=mapAxis.lateral()*(prepend?-1:1);
                    next=RailMapDocument.grid(next.x()-direction.z()/h*side,next.y(),next.z()+direction.x()/h*side);
                }
            }
            int index=prepend?0:selected>=0?selected+1:points.size();
            points.add(index,next);
            var state=doc.state().points(points);
            if(state.alignment().mode()==3||points.size()<=2){
                int mask=state.alignment().straightMask();
                if(prepend)mask<<=1;
                if(shift()&&at!=null)mask|=1<<Math.max(0,index-1);
                var spec=state.alignment();
                state=state.alignment(RailAlignment.Spec.nodes(mask).withSpans(spec.spans()).shifted(spec.shiftX(),spec.shiftZ()));
            }
            change(state);selected=index;message="";rebuild();
        }catch(RuntimeException ex){message=ex.getMessage();}
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){if(scene){
            if(button==1&&orbit!=null){orbit=orbit.orbit(dx,dy);return true;}
            if(button==1&&minecraft.player!=null){minecraft.player.turn(dx*2,dy*2);return true;}
            return super.mouseDragged(x,y,button,dx,dy);
        }
        if(button==1&&rightDown&&shift())beginRightEdit();
        if(button==1&&dragFrame>=0)return true;
        if(button==1&&!moving.isEmpty()){dragX=x;dragY=y;return true;}
        if(button==1&&rightDown){
            if(!rightDragged&&Math.hypot(x-rightX,y-rightY)>3){rightDragged=true;view=view.pan(x-rightX,y-rightY);}
            else if(rightDragged)view=view.pan(dx,dy);
            return true;
        }
        if(button==2&&inside(x,y)){view=view.pan(dx,dy);return true;}return super.mouseDragged(x,y,button,dx,dy);}
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==1&&dragFrame>=0){dragFrame=-1;try{if(inside(x,y))moveFrame(x,y);}catch(RuntimeException ex){message=ex.getMessage();}return true;}
        if(button==1&&rightDown){rightDown=false;if(!rightDragged&&inside(x,y))try{openMenu(x,y);}catch(RuntimeException ex){message=ex.getMessage();}return true;}
        if(button==1&&!moving.isEmpty()){
            try{if(inside(x,y))finishMove(dragDelta(x,y));else message="已取消移动";}
            catch(RuntimeException ex){message=ex.getMessage();}
            moving=List.of();drag=null;dragLines.clear();rebuild();return true;
        }return super.mouseReleased(x,y,button);}
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){if(!scene&&overDial(x,y)){setBase(baseK+(int)Math.signum(vertical));return true;}
        if(!scene&&inside(x,y)&&shift()&&drawing){
            int delta=(int)Math.signum(vertical);if(delta==0)return true;
            if(!headingScrolled){
                double current=relativeHeading();
                angleStep=delta>0?(int)Math.floor(current+1e-7):(int)Math.ceil(current-1e-7);
            }
            angleStep=Math.floorMod(angleStep+delta,32);headingScrolled=true;
            message="直线方向 "+fmt(Math.toDegrees(lockedAngle()))+"°";return true;
        }if(inside(x,y)){view=view.zoom(vertical,x-mapX,y-mapY,mapW,mapH);return true;}if(x<panel&&y>=60){sidebarScroll=Math.clamp(sidebarScroll-(int)(vertical*24),0,Math.max(0,(tab==2?490:tab==4?547:tab==5?laneToolsY()+190+22*(RailProject.others(settings()).size()+1):420)-height+42));rebuild();return true;}return super.mouseScrolled(x,y,horizontal,vertical);}
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_ESCAPE&&contextButtons.isEmpty()&&!surveyEnds.isEmpty()){surveyEnds.clear();message="";return true;}
        if(key==GLFW.GLFW_KEY_LEFT_ALT)leftAltHeld=true;
        if(key==GLFW.GLFW_KEY_LEFT_SHIFT||key==GLFW.GLFW_KEY_RIGHT_SHIFT){
            shiftHeld=true;
            if(!scene&&rightDown){beginRightEdit();return true;}
        }
        if(key==GLFW.GLFW_KEY_LEFT_CONTROL||key==GLFW.GLFW_KEY_RIGHT_CONTROL)ctrlHeld=true;
        if(deleteLane>=0&&key==GLFW.GLFW_KEY_ESCAPE){deleteLane=-1;message="";rebuild();return true;}if(!contextButtons.isEmpty()&&key==GLFW.GLFW_KEY_ESCAPE){closeMenu();return true;}if(!selection.isEmpty()&&key==GLFW.GLFW_KEY_ESCAPE){selection.clear();moving=List.of();message="";return true;}if(getFocused() instanceof EditBox)return super.keyPressed(key,scan,modifiers);if(!scene&&ctrl()&&key==GLFW.GLFW_KEY_A){
            updateGeometry(true);selection.clear();selection.addAll(handles.getOrDefault(doc.activeId(),List.of()));
            message="本股已选 "+selection.size()+" 个节点 · Shift 右拖整股 · W 间距吸附";return true;
        }
        if(!scene&&!ctrl()&&key==GLFW.GLFW_KEY_W){
            if(!wHeld){snapLanes=!snapLanes;wHeld=true;message=snapLanes?"间距吸附已开 · "+fmt(laneSpacing)+" m":"间距吸附已关";}return true;
        }
        if(key==GLFW.GLFW_KEY_DELETE){
            try{
                if(selection.size()==1&&selection.getFirst().control()>=0){
                    var pick=selection.getFirst();activate(pick.lane());selected=pick.control();
                }
                deletePoint();
            }catch(IllegalArgumentException ex){message=ex.getMessage();}
            return true;
        }if(!scene&&ctrl()&&(key==GLFW.GLFW_KEY_C||key==GLFW.GLFW_KEY_V)){
            try{if(key==GLFW.GLFW_KEY_C)copySections();else pasteSections();}catch(IllegalArgumentException ex){message=ex.getMessage();}
            return true;
        }if(ctrl()&&key==GLFW.GLFW_KEY_Z){restoreEdit(false);return true;}if(ctrl()&&key==GLFW.GLFW_KEY_Y){restoreEdit(true);return true;}if(hasAltDown()&&key==GLFW.GLFW_KEY_D){
            try{change(doc.state().points(List.of()));selected=-1;rebuild();}catch(IllegalArgumentException ex){message=ex.getMessage();}
            return true;
        }return super.keyPressed(key,scan,modifiers);}
    @Override public void onClose(){if(scene){scene=false;rebuild();}else minecraft.setScreen(null);}
    @Override public void removed(){RailMapPackets.routes=r->{};doc.endGesture();probe.close();tiles.close();host.closed(settings());}
}
