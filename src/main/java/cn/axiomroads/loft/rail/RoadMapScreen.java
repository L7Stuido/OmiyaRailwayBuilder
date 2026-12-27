package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.View;
import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.road.*;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import static cn.axiomroads.loft.road.RoadProject.*;

/** Reuses the terrain/Xaero tile cache. Only immutable geometry runs on the worker. */
public final class RoadMapScreen extends Screen {
    private final RoadClient client;
    private final ChunkedBlockRegion region;
    private final RailMapTiles tiles=new RailMapTiles();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Road preview").factory());
    private Future<?> job;
    private Plan plan;
    private RoadClient.Preview calculated;
    private String status="";
    private static final int SIDEBAR=118, HEADER=20, ROW=16, BUTTON=14;
    private static final int ACTION=0xff214573, CHOICE=0xff1c304e, PRIMARY=0xff12634e, DELETE=0xff643741;
    private int panel,uiHeight,scroll,contentHeight,row,armIndex,clipTop;
    private float uiScale;
    private double pointerX,pointerY;
    private int stripeIndex;
    private String heightInput;
    private List<RoadAxis> axes=List.of();
    private Key selected;
    private boolean dragging,panning;
    private Design original;
    private int revision;
    private final List<Control> controls=new ArrayList<>();
    private record Control(int x,int top,int w,int bottom,Runnable action){
        boolean contains(double px,double py){
            return px>=x&&px<x+w&&py>=top&&py<bottom;
        }
    }
    private record Pick(int index,int point){}
    private static final String[] KINDS={"自动","平交","汇入","分流","分层","断开","接续"};
    private static final String[] TURNS={"直右共用","原道专用","外扩转向","独立带岛"};
    private static final String[] FLOWS={"双向","单向 →","单向 ←"};

    public RoadMapScreen(RoadClient client,ChunkedBlockRegion region){
        super(Component.literal("公路路网"));
        this.client=client;
        this.region=region;
    }
    @Override protected void init(){
        // Match Axiom's ~236 physical pixels, even at Minecraft GUI scale 4.
        uiScale=(float)Math.min(1,2/minecraft.getWindow().getGuiScale());
        panel=(int)Math.ceil(SIDEBAR*uiScale);
        uiHeight=(int)(height/uiScale);
        controls.clear();
        if(client.view==null)client.view=new View(minecraft.player.getX(),minecraft.player.getZ(),3);
        if(client.design.roads().isEmpty())addRoad(null);
        else update();
    }
    private Route active(){return client.design.roads().get(client.index);}
    private void addRoad(V start){
        var list=new ArrayList<>(client.design.roads());
        int id=list.size()+1;
        Route prev=list.isEmpty()?null:active();
        var profile=prev==null?Profile.standard(11,2,false):prev.profile();
        list.add(new Route(id,start==null?List.of():List.of(start),profile,Flow.BOTH,true,false,false,
            prev==null?0:prev.template(),prev!=null&&prev.mirrored()));
        client.index=list.size()-1;
        client.point=start==null?-1:0;
        selected=null;
        if(prev==null)client.design=new Design(list,Map.of(),false,true,5);
        else edit(list);
        if(prev==null)update();
    }
    private void edit(List<Route> list){
        var d=client.design;
        change(new Design(list,d.options(),d.leftHand(),d.halves(),d.clearance()));
    }
    private void change(Design design){
        if(!dragging)client.remember(client.design);
        client.design=design;
        update();
    }
    private void replace(Route route){
        var list=new ArrayList<>(client.design.roads());
        list.set(client.index,route);
        edit(list);
    }
    private void history(boolean redo){
        var from=redo?client.redo:client.undo;
        if(from.isEmpty())return;
        (redo?client.undo:client.redo).push(client.design);
        client.design=from.pop();
        select(0);
        update();
    }
    private void select(int index){
        client.index=Math.floorMod(index,client.design.roads().size());
        client.point=active().points().size()-1;
        selected=null;
        scroll=0;
    }
    private void deleteRoad(){
        change(client.design.deleteRoad(client.index));
        select(Math.max(0,client.index-1));
    }
    private void update(){
        if(job!=null)job.cancel(true);
        int ticket=++revision;
        var snapshot=client.design;
        plan=null;
        calculated=null;
        status="计算路网…";
        boolean moving=dragging;
        axes=List.of();
        job=worker.submit(()->{
            try{
                if(moving){
                    var lines=snapshot.roads().stream().filter(r->r.points().size()>1).map(RoadAxis::new).toList();
                    minecraft.execute(()->{if(revision==ticket)axes=lines;});
                    var provisional=RoadPlanner.plan(snapshot);
                    minecraft.execute(()->{
                        if(ticket!=revision)return;
                        plan=provisional;
                        status=client.autoSurvey?"松开后勘测沿线既有路":"拖动控制点";
                    });
                    return;
                }
                var result=client.calculate(snapshot);
                var sampled=result.measured().roads().stream().filter(r->r.points().size()>1).map(RoadAxis::new).toList();
                Plan next=result.plan();
                minecraft.execute(()->{
                    if(revision!=ticket)return;
                    axes=sampled;
                    calculated=result;
                    plan=next;
                    int count=result.measured().roads().size()-snapshot.roads().size();
                    status=next.issues().isEmpty()?(result.localOnly()?"仅勘测已加载区块 · ":"")+(count==0?"":"自动识别 "+count+" 条既有路 · ")+next.nodes().size()+" 处接点 · "+next.blocks().size()+" 格":
                        next.issues().getFirst().reason();
                });
            }catch(RuntimeException ex){
                minecraft.execute(()->{if(revision==ticket)status=error(ex);});
            }
        });
    }
    private static String error(Exception ex){return Objects.toString(ex.getMessage(),"计算失败，请检查控制点");}
    private void preview(){
        if(plan==null)return;
        client.preview(calculated,region);
        onClose();
    }
    private void center(V p){client.view=new View(p.x(),p.z(),client.view.scale());}
    private void save(){
        try{client.save();status="已保存 "+client.file().getFileName();}
        catch(Exception ex){status=error(ex);}
    }
    private void load(){
        try{
            client.load();
            select(0);
            if(!active().points().isEmpty())center(active().points().getFirst());
            update();
        }catch(Exception ex){status=error(ex);}
    }
    private void importTemplate(){
        var template=client.capture();
        int id=client.templates.size()+1;
        client.templates.put(id,template);
        replace(active().profile(template.profile,id));
    }
    private void nextTemplate(){
        int id=(active().template()+1)%(client.templates.size()+1);
        Profile profile=id==0?Profile.standard(11,2,false):client.templates.get(id).profile;
        replace(active().profile(profile,id));
    }
    private void resize(int width,int left,int right){
        var r=active();
        var p=r.profile();
        width=Math.max(3,width);
        double ratio=(double)(width-1)/(p.width()-1);
        var markings=p.stripes().stream().map(s->new Stripe(s.offset()*ratio,s.pattern())).toList();
        replace(r.profile(new Profile(width,Math.max(0,left),Math.max(0,right),p.concrete(),markings),r.template()));
    }
    private void stripe(double offset,List<Integer> pattern){
        var route=active();
        Profile profile=route.profile();
        var stripes=new ArrayList<>(profile.stripes());
        if(!stripes.isEmpty()&&stripeIndex<stripes.size())stripes.remove(stripeIndex);
        if(pattern!=null){
            double x=Math.clamp(offset,.5-profile.half(),profile.half()-.5);
            if(stripes.stream().anyMatch(s->Math.abs(s.offset()-x)<.75))
                throw new IllegalArgumentException("标线至少间隔一格");
            Stripe marking=new Stripe(x,pattern);
            stripes.add(marking);
            stripes.sort(Comparator.comparingDouble(Stripe::offset));
            stripeIndex=stripes.indexOf(marking);
        }
        replace(route.profile(new Profile(profile.width(),profile.left(),profile.right(),profile.concrete(),stripes),route.template()));
    }
    private void addStripe(){
        var profile=active().profile();
        for(double x=.5-profile.half();x<profile.half();x++){
            double offset=x;
            if(profile.stripes().stream().allMatch(s->Math.abs(s.offset()-offset)>=1)){
                stripeIndex=profile.stripes().size();
                stripe(offset,List.of(125));
                return;
            }
        }
        status="没有空余标线位置";
    }
    private void stripeControls(GuiGraphics g,Profile profile){
        var stripes=profile.stripes();
        stripeIndex=stripes.isEmpty()?0:Math.floorMod(stripeIndex,stripes.size());
        pair(g,"加标线",ACTION,this::addStripe,"删标线",DELETE,stripes.isEmpty()?null:()->stripe(0,null));
        if(stripes.isEmpty())return;
        Stripe line=stripes.get(stripeIndex);
        int code=line.pattern().stream().filter(v->v!=0).findFirst().orElse(125);
        var names=List.of("白实线","白虚线","单黄线","双黄线","双白线");
        var patterns=List.of(List.of(125),List.of(125,125,125,0,0),List.of(126),List.of(113),List.of(112));
        int type=switch(code){case 126->2;case 113->3;case 112->4;default->line.pattern().contains(0)?1:0;};
        pair(g,"标线 "+(stripeIndex+1),CHOICE,stripes.size()==1?null:()->stripeIndex++,names.get(type),CHOICE,
            ()->stripe(line.offset(),patterns.get((type+1)%patterns.size())));
        number(g,"横距",Math.round(line.offset()*10)/10.0,
            ()->stripe(line.offset()-.5,line.pattern()),()->stripe(line.offset()+.5,line.pattern()));
    }
    private void setHeight(double y){
        if(active().existing()||client.point<0)return;
        V point=active().points().get(client.point);
        if(point.y()!=y)move(client.point,new V(point.x(),y,point.z()));
    }
    private void adjustHeight(int steps){
        if(active().existing()||client.point<0)return;
        double step=client.design.halves()?.5:1;
        double current=active().points().get(client.point).y()/step;
        setHeight((steps>0?Math.floor(current)+1:Math.ceil(current)-1)*step);
    }
    private boolean commitHeight(){
        if(heightInput==null)return true;
        if(!heightInput.isEmpty()){
            try{
                double y=Double.parseDouble(heightInput);
                double grid=client.design.halves()?y*2:y;
                if(grid!=Math.rint(grid))throw new NumberFormatException();
                setHeight(y);
            }catch(NumberFormatException ex){
                status=client.design.halves()?"顶高请输入整数或半格，例如 -59.5":"整格坡道请输入整数";
                return false;
            }
        }
        heightInput=null;
        return true;
    }
    private void pointControls(GuiGraphics g,Route route){
        var points=route.points();
        if(client.point<0)return;
        pair(g,"< 上一点",ACTION,client.point>0?()->client.point--:null,
            "下一点 >",ACTION,client.point+1<points.size()?()->client.point++:null);
        double y=points.get(client.point).y();
        String value=String.valueOf(Math.round(y*100)/100.0);
        String label="P"+(client.point+1)+" Y";
        g.drawString(font,label,4,row+3,0xffffbf73,false);
        control(g,"−",44,row,14,ACTION,route.existing()?null:()->adjustHeight(-1));
        if(heightInput!=null)value=heightInput+"|";
        control(g,value,60,row,39,heightInput==null?0xff263751:PRIMARY,route.existing()?null:()->heightInput="");
        control(g,"+",SIDEBAR-17,row,14,ACTION,route.existing()?null:()->adjustHeight(1));
        row+=ROW;
        if(!route.existing()&&points.size()>1){
            pair(g,"起点延伸",prepend()?PRIMARY:ACTION,()->client.point=0,
                "终点延伸",prepend()?ACTION:PRIMARY,()->client.point=points.size()-1);
        }
    }
    private void move(int index,V next){
        try{
            Design base=dragging?original:client.design;
            change(base.move(client.index,index,next));
        }catch(IllegalArgumentException ex){status=error(ex);}
    }
    private void deletePoint(){
        if(client.point<0||active().existing())return;
        var points=new ArrayList<>(active().points());
        points.remove(client.point);
        client.point=Math.min(client.point,points.size()-1);
        replace(active().points(points));
    }
    private void settings(Settings options){
        var d=client.design;
        // Pin measured axes when editing their junction. This keeps route and arm ids
        // stable across reordering, undo, saving and reopening the project.
        if(selected.second()>d.roads().size())d=calculated.measured();
        var map=new HashMap<>(d.options());
        map.put(selected,options);
        change(new Design(d.roads(),map,d.leftHand(),d.halves(),d.clearance()));
    }
    private void adjust(Settings s,int radius,int length,int taper,int lane){
        settings(new Settings(s.kind(),Math.clamp(s.radius()+radius,1,64),Math.max(2,s.parallel()+length),
            Math.max(2,s.taper()+taper),Math.clamp(s.lane()+lane,2,16),s.crossing(),s.turns()));
    }
    private void junction(GuiGraphics g,Node node){
        Settings s=node.settings();
        head(g,"路口  ·  "+KINDS[node.kind().ordinal()],0xffffc174);
        choice(g,"连接  "+KINDS[s.kind().ordinal()],()->settings(new Settings(
            Join.values()[(s.kind().ordinal()+1)%Join.values().length],s.radius(),s.parallel(),s.taper(),s.lane(),s.crossing(),s.turns())));
        if(!node.arms().isEmpty()){
            var arm=node.arms().get(armIndex%node.arms().size());
            choice(g,"进口  路 "+arm.road()+(arm.direction()<0?" 起点侧":" 终点侧"),()->armIndex++);
            choice(g,(client.design.leftHand()?"左转  ":"右转  ")+TURNS[s.turn(arm).ordinal()],()->{
                var turns=new HashMap<>(s.turns());
                turns.put(arm,Turn.values()[(s.turn(arm).ordinal()+1)%Turn.values().length]);
                settings(new Settings(s.kind(),s.radius(),s.parallel(),s.taper(),s.lane(),s.crossing(),turns));
            });
        }
        choice(g,"斑马线  "+(s.crossing()?"开":"关"),()->settings(new Settings(s.kind(),s.radius(),s.parallel(),s.taper(),s.lane(),!s.crossing(),s.turns())));
        number(g,"圆角",(int)s.radius(),s.radius()<=1?null:()->adjust(s,-1,0,0,0),s.radius()>=64?null:()->adjust(s,1,0,0,0));
        number(g,"车道宽",s.lane(),s.lane()<=2?null:()->adjust(s,0,0,0,-1),s.lane()>=16?null:()->adjust(s,0,0,0,1));
        number(g,"平行段",s.parallel(),s.parallel()<=2?null:()->adjust(s,0,-2,0,0),()->adjust(s,0,2,0,0));
        number(g,"渐变段",s.taper(),s.taper()<=2?null:()->adjust(s,0,0,-2,0),()->adjust(s,0,0,2,0));
        button(g,"返回道路",ACTION,()->{selected=null;scroll=0;});
    }
    private void sidebar(GuiGraphics g){
        var d=client.design;
        Route a=active();
        var p=a.profile();
        row=HEADER-scroll;
        var node=plan==null?null:plan.nodes().stream().filter(n->n.key().equals(selected)).findFirst().orElse(null);
        if(node!=null)junction(g,node);
        else if(selected==null||plan!=null){
            boolean multiple=d.roads().size()>1;
            boolean empty=a.points().isEmpty();
            head(g,(a.existing()?"既有路 ":"路线 ")+a.id()+"/"+d.roads().size()+" · "+a.points().size()+" 点",0xff79bcff);
            pair(g,"< 上一条",ACTION,multiple?()->select(client.index-1):null,
                "下一条 >",ACTION,multiple?()->select(client.index+1):null);
            pair(g,"+ 新建",ACTION,()->addRoad(null),"删除路线",DELETE,multiple||!empty?this::deleteRoad:null);
            pair(g,"定位",ACTION,empty?null:()->center(a.points().get(Math.max(0,client.point))),
                "删除点",DELETE,client.point<0||a.existing()?null:this::deletePoint);
            if(!empty)pointControls(g,a);
            choice(g,"车流  "+FLOWS[a.flow().ordinal()],()->replace(a.options(Flow.values()[(a.flow().ordinal()+1)%3],a.curve(),a.highway())));
            pair(g,a.curve()?"平滑曲线":"折线",CHOICE,()->replace(a.options(a.flow(),!a.curve(),a.highway())),
                a.highway()?"快速路":"普通路",CHOICE,()->replace(a.options(a.flow(),a.curve(),!a.highway())));
            button(g,a.existing()?"转为新建道路":"沿选点勘测既有路",ACTION,a.points().size()<2?null:()->{
                var result=a.existing()?new Route(a.id(),a.points(),p,a.flow(),false,a.highway(),false,0):RoadSurvey.scan(minecraft.level,a);
                client.point=0;
                replace(result);
            });
            choice(g,"自动识别既有路  "+(client.autoSurvey?"开":"关"),()->{
                client.autoSurvey=!client.autoSurvey;
                update();
            });
            head(g,"道路断面",0xff7bdbc0);
            pair(g,"读剪贴板",ACTION,this::importTemplate,"模板 "+a.template(),CHOICE,client.templates.isEmpty()?null:this::nextTemplate);
            if(!a.existing())choice(g,"翻转模板  "+(a.mirrored()?"已镜像":"原向"),()->{
                stripeIndex=Math.max(0,p.stripes().size()-1-stripeIndex);
                replace(active().flipTemplate());
            });
            number(g,"路面宽",p.width(),p.width()<=3?null:()->resize(p.width()-1,p.left(),p.right()),()->resize(p.width()+1,p.left(),p.right()));
            number(g,"-X路侧",p.left(),p.left()==0?null:()->resize(p.width(),p.left()-1,p.right()),()->resize(p.width(),p.left()+1,p.right()));
            number(g,"+X路侧",p.right(),p.right()==0?null:()->resize(p.width(),p.left(),p.right()-1),()->resize(p.width(),p.left(),p.right()+1));
            choice(g,"路面  "+(p.concrete()?"水泥":"沥青"),()->replace(a.profile(new Profile(p.width(),p.left(),p.right(),!p.concrete(),p.stripes()),a.template())));
            stripeControls(g,p);
        }
        head(g,"工程",0xffc6b1fa);
        pair(g,d.leftHand()?"左侧通行":"右侧通行",CHOICE,()->change(new Design(d.roads(),d.options(),!d.leftHand(),d.halves(),d.clearance())),
            d.halves()?"半高坡道":"整格坡道",CHOICE,()->change(new Design(d.roads(),d.options(),d.leftHand(),!d.halves(),d.clearance())));
        number(g,"净空",d.clearance(),d.clearance()<=2?null:()->change(new Design(d.roads(),d.options(),d.leftHand(),d.halves(),Math.max(2,d.clearance()-.5))),
            ()->change(new Design(d.roads(),d.options(),d.leftHand(),d.halves(),d.clearance()+.5)));
        number(g,"存档",client.slot,client.slot==1?null:()->client.slot--,()->client.slot++);
        pair(g,"保存工程",ACTION,this::save,"读取工程",ACTION,this::load);
        contentHeight=row+scroll;
    }

    private void control(GuiGraphics g,String text,int x,int y,int w,int color,Runnable action){
        if(y+BUTTON<=clipTop||y>=uiHeight)return;
        var control=new Control(x,Math.max(clipTop,y),w,y+BUTTON,action);
        boolean enabled=action!=null;
        boolean hover=enabled&&control.contains(pointerX,pointerY);
        int ink=enabled?0xfff2f6ff:0xff8c97a6;
        g.fill(x,y,x+w,y+BUTTON,enabled?color:0xff202631);
        if(hover){
            g.fill(x,y,x+w,y+BUTTON,0x304fafff);
            g.renderOutline(x,y,w,BUTTON,0xff8dc7ff);
        }
        if(color==CHOICE){
            g.drawString(font,font.plainSubstrByWidth(text,w-13),x+3,y+3,ink,false);
            g.fill(x+w-10,y,x+w,y+BUTTON,enabled?0xff315c8e:0xff29323f);
            for(int i=0;i<3;i++)g.fill(x+w-7+i,y+5+i,x+w-6+i,y+10-i,ink);
        }else{
            String label=font.plainSubstrByWidth(text,w-3);
            g.drawString(font,label,x+(w-font.width(label))/2,y+3,ink,false);
        }
        if(enabled)controls.add(control);
    }
    private void head(GuiGraphics g,String text,int color){
        g.drawString(font,text,4,row+3,color,false);
        int start=font.width(text)+8;
        if(start<SIDEBAR-4)g.fill(start,row+7,SIDEBAR-4,row+8,0xff37465a);
        row+=ROW;
    }
    private void button(GuiGraphics g,String label,int color,Runnable run){
        control(g,label,3,row,SIDEBAR-6,color,run);
        row+=ROW;
    }
    private void choice(GuiGraphics g,String label,Runnable run){
        button(g,label,CHOICE,run);
    }
    private void pair(GuiGraphics g,String first,int left,Runnable a,String second,int right,Runnable b){
        control(g,first,3,row,SIDEBAR/2-4,left,a);
        control(g,second,SIDEBAR/2+1,row,SIDEBAR/2-4,right,b);
        row+=ROW;
    }
    private void number(GuiGraphics g,String label,Number number,Runnable minus,Runnable plus){
        String value=number.toString();
        g.drawString(font,label,4,row+3,0xffc6cfdb,false);
        control(g,"−",44,row,14,ACTION,minus);
        g.drawString(font,value,79-font.width(value)/2,row+3,0xfff0f6ff,false);
        control(g,"+",SIDEBAR-17,row,14,ACTION,plus);
        row+=ROW;
    }
    private int sx(double x){return (int)Math.round((x-client.view.x())*client.view.scale()+(width+panel)*.5);}
    private int sz(double z){return (int)Math.round((z-client.view.z())*client.view.scale()+height*.5);}
    private void mapLabel(GuiGraphics g,String text,int x,int y,int color){
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(uiScale,uiScale,1);
        g.drawString(font,text,0,0,color);
        g.pose().popPose();
    }
    private boolean prepend(){return client.point==0&&active().points().size()>1;}
    private V endpoint(){return prepend()?active().points().getFirst():active().points().getLast();}
    private V world(double x,double y){
        var pos=client.view.world(x-panel,y,width-panel,height);
        int bx=(int)Math.floor(pos.x()),bz=(int)Math.floor(pos.z());
        double top;
        if(active().points().isEmpty()){
            short ground=tiles.exactGround(bx,bz);
            top=ground==RailMapGeometry.UNKNOWN?Math.floor(minecraft.player.getY()):ground;
        }else top=endpoint().y();
        return new V(bx+.5,top,bz+.5);
    }
    private void terrain(GuiGraphics g){
        var visible=client.view.visible(width-panel,height);
        var colors=client.view.colors(width-panel,height,minecraft.getWindow().getGuiScale());
        for(var key:visible){
            var tile=tiles.cache.get(key);
            if(tile==null)continue;
            int size=(int)Math.ceil(key.span()*client.view.scale())+1;
            g.blit(tile.texture,sx(key.originX()),sz(key.originZ()),size,size,0,0,32,32,32,32);
        }
        int side=RailMapSource.COLOR_SIDE;
        for(var key:colors){
            var overlay=tiles.overlay(key);
            if(overlay==null)continue;
            int size=(int)Math.ceil(key.span()*client.view.scale())+1;
            g.blit(overlay,sx(key.originX()),sz(key.originZ()),size,size,0,0,side,side,side,side);
        }
    }
    @Override public void tick(){
        if(!tiles.valid()){onClose();return;}
        tiles.tick(client.view.visible(width-panel,height),client.view.colors(width-panel,height,minecraft.getWindow().getGuiScale()));
    }
    private void drawMap(GuiGraphics g){
        if(plan!=null){
            int size=Math.max(1,(int)Math.ceil(client.view.scale()));
            for(Block b:plan.blocks()){
                int x=sx(b.x()),y=sz(b.z());
                if(x<panel-size||x>=width||y<0||y>=height)continue;
                int color=b.walk()?0xffc2b9a9:b.material()==0?0xff333840:
                    b.material()==113||b.material()==126||b.material()==117||b.material()==109?0xfff5c54b:0xffebebed;
                g.fill(x,y,x+size,y+size,color);
            }
        }
        for(RoadAxis axis:axes){
            var route=axis.route();
            int color=route.existing()?0xffb6b8bb:route==active()?0xff4bcfed:0xff69cf9d;
            for(double d=0;d<axis.length();d+=Math.max(.25,3/client.view.scale())){
                var pos=axis.at(d);
                int x=sx(pos.x()),y=sz(pos.z());
                if(x>=panel&&x<width&&y>=0&&y<height)g.fill(x,y,x+2,y+2,color);
            }
            double position=axis.length()*.35;
            var pos=axis.at(position);
            var dir=axis.at(position+.1).sub(pos);
            int step=Math.floorMod((int)Math.round(Math.atan2(dir.z(),dir.x())*4/Math.PI),8);
            if(route.flow()==Flow.REVERSE)step=(step+4)%8;
            String arrow=route.flow()==Flow.BOTH?"双向":String.valueOf("→↘↓↙←↖↑↗".charAt(step));
            String name=route.id()>client.design.roads().size()?"既有路 · "+route.profile().width()+" 格":"路"+route.id()+" "+arrow;
            mapLabel(g,name,sx(pos.x())+3,sz(pos.z())-(int)(12*uiScale),color);
        }
        for(Route route:client.design.roads()){
            for(int i=0;i<route.points().size();i++){
                V p=route.points().get(i);
                int x=sx(p.x()),y=sz(p.z());
                boolean picked=route==active()&&i==client.point;
                int radius=Math.max(1,Math.round(3*uiScale));
                g.fill(x-radius,y-radius,x+radius+1,y+radius+1,picked?0xffffaa44:0xff62c8e0);
                if(route==active()){
                    String label="P"+(i+1)+(picked?"  Y "+Math.round(p.y()*100)/100.0:"");
                    mapLabel(g,label,x+radius+2,y-(int)(4*uiScale),picked?0xffffbf73:0xfff0f0f0);
                }
            }
        }
        if(plan==null)return;
        for(Node n:plan.nodes()){
            int x=sx(n.center().x()),y=sz(n.center().z());
            int radius=Math.max(3,Math.round(6*uiScale));
            g.renderOutline(x-radius,y-radius,2*radius+1,2*radius+1,n.key().equals(selected)?0xffffad45:0xff90ef97);
            mapLabel(g,KINDS[n.kind().ordinal()],x+radius+2,y+radius,0xffd3fdba);
        }
        for(Issue issue:plan.issues())g.renderOutline(sx(issue.at().x())-8,sz(issue.at().z())-8,17,17,0xffff5252);
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){}
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){
        g.fill(0,0,width,height,0xff21252a);
        g.enableScissor(panel,0,width,height);
        terrain(g);
        drawMap(g);
        g.disableScissor();
        g.fill(0,0,panel,height,0xff101318);
        g.pose().pushPose();
        g.pose().scale(uiScale,uiScale,1);
        pointerX=mouseX/uiScale;
        pointerY=mouseY/uiScale;
        controls.clear();
        int mapHeader=(int)Math.ceil(HEADER*uiScale);
        clipTop=(int)Math.ceil(mapHeader/(double)uiScale);
        g.enableScissor(0,mapHeader,panel,height);
        sidebar(g);
        g.disableScissor();
        clipTop=0;
        scroll=Math.min(scroll,maxScroll());
        if(maxScroll()>0){
            int track=uiHeight-HEADER;
            int thumb=Math.max(8,track*track/(contentHeight-HEADER));
            int top=HEADER+(track-thumb)*scroll/maxScroll();
            g.fill(SIDEBAR-2,top,SIDEBAR,top+thumb,0xff6799c7);
        }
        row=3;
        boolean canPreview=calculated!=null&&(!plan.blocks().isEmpty()||!plan.issues().isEmpty());
        pair(g,"三维预览",PRIMARY,canPreview?this::preview:null,"暂存返回",ACTION,this::onClose);
        int left=(int)Math.ceil(panel/uiScale),right=(int)(width/uiScale);
        g.fill(left,0,right,15,0xe5141c25);
        g.drawString(font,font.plainSubstrByWidth(status,right-left-8),left+4,4,0xfff6da99,false);
        g.fill(left,uiHeight-16,right,uiHeight,0xe5141c25);
        String mode=active().existing()?"既有路 · 右键分支":prepend()?"从 P1 向前延伸":"从终点延伸";
        String hint=heightInput!=null?"输入路面顶高 Y   Enter 确认   Esc 取消":
            mode+"   左键绘制 / 选点   PgUp / PgDn 调高   右键分支 / 路口   Shift 右拖点   中键平移   Ctrl+Z 撤销";
        g.drawString(font,font.plainSubstrByWidth(hint,right-left-8),left+4,uiHeight-12,0xffc3d4e8,false);
        g.pose().popPose();
    }
    private int maxScroll(){return Math.max(0,contentHeight-uiHeight+2);}
    private Pick pick(double x,double y){
        double best=8;
        Pick hit=null;
        for(int i=0;i<client.design.roads().size();i++){
            var route=client.design.roads().get(i);
            for(int j=0;j<route.points().size();j++){
                V p=route.points().get(j);
                double d=Math.hypot(sx(p.x())-x,sz(p.z())-y);
                if(d<best||d==best&&i==client.index){
                    best=d;
                    hit=new Pick(i,j);
                }
            }
        }
        return hit;
    }
    private void drawPoint(V pos){
        if(active().existing())throw new IllegalArgumentException("请新建支路，或先转为新建道路");
        var points=active().points();
        double best=Double.POSITIVE_INFINITY;
        V snap=null;
        for(Route route:visibleRoads()){
            if(route==active()||route.points().size()<2)continue;
            var projected=new RoadAxis(route).nearest(pos);
            if(projected.distance()<best&&projected.distance()<=route.profile().half()+2){
                best=projected.distance();
                snap=projected.position();
            }
        }
        if(snap!=null&&!hasAltDown()){
            double range=active().flow()==Flow.BOTH?2:1;
            if(best<range)pos=snap;
            else pos=new V(pos.x(),snap.y(),pos.z());
        }
        if(!points.isEmpty()&&pos.sub(endpoint()).horizontal()<.1)return;
        if(hasShiftDown()&&!points.isEmpty()){
            var p=endpoint();
            double a=Math.rint(Math.atan2(pos.z()-p.z(),pos.x()-p.x())*16/Math.PI)*Math.PI/16;
            double d=p.sub(pos).horizontal();
            pos=new V(p.x()+Math.cos(a)*d,pos.y(),p.z()+Math.sin(a)*d);
        }
        boolean first=prepend();
        change(client.design.extend(client.index,pos,first));
        selected=null;
        client.point=first?0:points.size();
    }
    private boolean insideMap(double x,double y){
        return x>=panel&&x<width&&y>=Math.ceil(15*uiScale)&&y<(uiHeight-16)*uiScale;
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        // Ignore queued events until Axiom has returned the full window to this screen.
        if(EditorUI.isActive()||x<0||x>=width||y<0||y>=height||dragging||panning)return true;
        try{
            if(!commitHeight())return true;
            if(x<panel){
                double px=x/uiScale,py=y/uiScale;
                for(var c:controls.reversed()){
                    if(!c.contains(px,py))continue;
                    if(button==0)c.action.run();
                    break;
                }
                return true;
            }
            if(!insideMap(x,y))return true;
            if(button==2){panning=true;return true;}
            if(button!=0&&button!=1)return true;
            Pick hit=pick(x,y);
            if(button==1&&hasShiftDown()&&hit!=null){
                select(hit.index);
                client.point=hit.point;
                if(!active().existing()){dragging=true;original=client.design;}
                return true;
            }
            if(button==1&&plan!=null){
                for(Node n:plan.nodes())if(Math.hypot(sx(n.center().x())-x,sz(n.center().z())-y)<=10){
                    selected=n.key();
                    scroll=armIndex=0;
                    return true;
                }
            }
            V pos=world(x,y);
            if(button==1){
                for(Route r:visibleRoads())if(r.points().size()>=2){
                    var near=new RoadAxis(r).nearest(pos);
                    if(near.distance()<=Math.max(2,r.profile().half())){
                        addRoad(near.position());
                        return true;
                    }
                }
                selected=null;
                scroll=0;
            }else if(hit!=null&&!hasAltDown()&&(hasControlDown()||hit.index==client.index||
                client.point>0&&client.point<active().points().size()-1)){
                select(hit.index);
                client.point=hit.point;
            }else drawPoint(pos);
        }catch(RuntimeException ex){status=error(ex);}
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(EditorUI.isActive()||!insideMap(x,y))return true;
        if(panning&&button==2)client.view=client.view.pan(dx,dy);
        if(dragging&&button==1){
            V p=world(x,y);
            move(client.point,new V(p.x(),active().points().get(client.point).y(),p.z()));
        }
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(button==2)panning=false;
        if(dragging&&button==1){
            dragging=false;
            if(!original.equals(client.design))client.remember(original);
            update();
        }
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(EditorUI.isActive()||x<0||y<0||y>=height)return true;
        if(x<panel)scroll=Math.clamp(scroll-(int)(vertical*ROW*2),0,maxScroll());
        else if(insideMap(x,y))client.view=client.view.zoom(vertical,x-panel,y,width-panel,height);
        return true;
    }
    @Override public boolean charTyped(char ch,int mods){
        if(heightInput==null)return super.charTyped(ch,mods);
        if(heightInput.length()<7&&(ch>='0'&&ch<='9'||ch=='-'&&heightInput.isEmpty()||ch=='.'&&!heightInput.contains(".")))
            heightInput+=ch;
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(heightInput!=null){
            if(key==256)heightInput=null;
            else if(key==257||key==335)commitHeight();
            else if(key==259&&!heightInput.isEmpty())heightInput=heightInput.substring(0,heightInput.length()-1);
            else if(key==261||hasControlDown()&&key==65)heightInput="";
            return true;
        }
        if((key==266||key==267)&&selected==null&&!dragging){
            adjustHeight(key==266?1:-1);
            return true;
        }
        if(hasControlDown()&&key==90){history(hasShiftDown());return true;}
        if(hasControlDown()&&key==89){history(true);return true;}
        if(hasControlDown()&&key==83){save();return true;}
        if(key==261){deletePoint();return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public void removed(){
        revision++;
        worker.shutdownNow();
        tiles.close();
    }
    @Override public void onClose(){minecraft.setScreen(null);}
    @Override public boolean isPauseScreen(){return false;}
    private List<Route> visibleRoads(){
        return calculated==null?client.design.roads():calculated.measured().roads();
    }
}
