package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import cn.axiomroads.loft.core.RailMapGeometry.View;
import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.road.*;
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
    private String status="";
    private int panel,scroll,contentHeight,row,armIndex;
    private int stripeIndex;
    private List<RoadAxis> axes=List.of();
    private Key selected;
    private boolean dragging;
    private Design original;
    private int revision;
    private final List<Control> controls=new ArrayList<>();
    private record Control(int x,int y,int w,Runnable action){}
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
        panel=Math.min(178,width/2);
        if(client.view==null)client.view=new View(minecraft.player.getX(),minecraft.player.getZ(),3);
        if(client.design.roads().isEmpty())addRoad(null);
        else update();
    }
    private Route active(){return client.design.roads().get(client.index);}
    private void addRoad(V start){
        var list=new ArrayList<>(client.design.roads());
        int id=list.stream().mapToInt(Route::id).max().orElse(0)+1;
        Route prev=list.isEmpty()?null:active();
        var profile=prev==null?Profile.standard(11,2,false):prev.profile();
        list.add(new Route(id,start==null?List.of():List.of(start),profile,Flow.BOTH,true,false,false,prev==null?0:prev.template()));
        client.index=list.size()-1;
        client.point=start==null?-1:0;
        selected=null;
        if(prev==null)client.design=new Design(list,Map.of(),false,true,5);
        else edit(list);
        if(prev==null)update();
    }
    private void remember(Design design){
        if(design.roads().isEmpty())return;
        client.undo.push(design);
        while(client.undo.size()>96)client.undo.removeLast();
        client.redo.clear();
    }
    private void edit(List<Route> list){
        var d=client.design;
        change(new Design(list,d.options(),d.leftHand(),d.halves(),d.clearance()));
    }
    private void change(Design design){
        if(!dragging)remember(client.design);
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
        var list=new ArrayList<>(client.design.roads());
        int id=active().id();
        if(list.size()==1)list.set(0,new Route(id,List.of(),active().profile(),Flow.BOTH,true,false,false,active().template()));
        else list.remove(client.index);
        var d=client.design;
        var settings=new HashMap<>(d.options());
        settings.keySet().removeIf(k->k.first()==id||k.second()==id);
        change(new Design(list,settings,d.leftHand(),d.halves(),d.clearance()));
        select(0);
    }
    private void update(){
        if(job!=null)job.cancel(true);
        int ticket=++revision;
        var snapshot=client.design;
        plan=null;
        status="计算路网…";
        axes=List.of();
        job=worker.submit(()->{
            try{
                var sampled=snapshot.roads().stream().filter(r->r.points().size()>1).map(RoadAxis::new).toList();
                minecraft.execute(()->{if(ticket==revision)axes=sampled;});
                Plan next=RoadPlanner.plan(snapshot);
                minecraft.execute(()->{
                    if(revision!=ticket)return;
                    plan=next;
                    status=next.issues().isEmpty()?next.nodes().size()+" 处接点 · "+next.blocks().size()+" 格":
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
        if(!plan.issues().isEmpty()){
            var issue=plan.issues().getFirst();
            status=issue.reason();
            center(issue.at());
            return;
        }
        client.preview(plan,region);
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
        pair(g,"增加标线",this::addStripe,"删除标线",()->stripe(0,null));
        if(stripes.isEmpty())return;
        Stripe line=stripes.get(stripeIndex);
        int code=line.pattern().stream().filter(v->v!=0).findFirst().orElse(125);
        var names=List.of("白实线","白虚线","单黄线","双黄线","双白线");
        var patterns=List.of(List.of(125),List.of(125,125,125,0,0),List.of(126),List.of(113),List.of(112));
        int type=switch(code){case 126->2;case 113->3;case 112->4;default->line.pattern().contains(0)?1:0;};
        pair(g,"标线 "+(stripeIndex+1),()->stripeIndex++,names.get(type),
            ()->stripe(line.offset(),patterns.get((type+1)%patterns.size())));
        number(g,"横距 "+String.format(Locale.ROOT,"%.1f",line.offset()),()->stripe(line.offset()-.5,line.pattern()),
            ()->stripe(line.offset()+.5,line.pattern()));
    }
    private void adjustHeight(double amount){
        var points=new ArrayList<>(active().points());
        if(points.isEmpty())return;
        int i=client.point<0?points.size()-1:client.point;
        move(i,points.get(i).add(new V(0,amount,0)));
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
        head(g,"路口  ·  "+KINDS[node.kind().ordinal()],0xff493a2b);
        button(g,"连接方式  "+KINDS[s.kind().ordinal()],()->settings(new Settings(
            Join.values()[(s.kind().ordinal()+1)%Join.values().length],s.radius(),s.parallel(),s.taper(),s.lane(),s.crossing(),s.turns())));
        if(!node.arms().isEmpty()){
            var arm=node.arms().get(armIndex%node.arms().size());
            button(g,"进口  路 "+arm.road()+(arm.direction()<0?" 起点侧":" 终点侧"),()->armIndex++);
            button(g,(client.design.leftHand()?"左转  ":"右转  ")+TURNS[s.turn(arm).ordinal()],()->{
                var turns=new HashMap<>(s.turns());
                turns.put(arm,Turn.values()[(s.turn(arm).ordinal()+1)%Turn.values().length]);
                settings(new Settings(s.kind(),s.radius(),s.parallel(),s.taper(),s.lane(),s.crossing(),turns));
            });
        }
        button(g,"斑马线  "+(s.crossing()?"开":"关"),()->settings(new Settings(s.kind(),s.radius(),s.parallel(),s.taper(),s.lane(),!s.crossing(),s.turns())));
        number(g,"圆角 "+(int)s.radius(),()->adjust(s,-1,0,0,0),()->adjust(s,1,0,0,0));
        number(g,"车道宽 "+s.lane(),()->adjust(s,0,0,0,-1),()->adjust(s,0,0,0,1));
        number(g,"平行段 "+s.parallel(),()->adjust(s,0,-2,0,0),()->adjust(s,0,2,0,0));
        number(g,"渐变段 "+s.taper(),()->adjust(s,0,0,-2,0),()->adjust(s,0,0,2,0));
        button(g,"返回道路",()->{selected=null;scroll=0;});
    }
    private void sidebar(GuiGraphics g){
        var d=client.design;
        Route a=active();
        var p=a.profile();
        row=32-scroll;
        var node=plan==null?null:plan.nodes().stream().filter(n->n.key().equals(selected)).findFirst().orElse(null);
        if(node!=null)junction(g,node);
        else if(selected==null||plan!=null){
            head(g,"路线 "+a.id()+"  ·  "+a.points().size()+" 点"+(a.existing()?"  既有路":""),0xff2c4356);
            pair(g,"上一条",()->select(client.index-1),"下一条",()->select(client.index+1));
            pair(g,"＋ 新建",()->addRoad(null),"删除路线",this::deleteRoad);
            pair(g,"删除点",this::deletePoint,"定位",()->{
                if(!a.points().isEmpty())center(a.points().get(Math.max(0,client.point)));
            });
            if(!a.points().isEmpty()){
                var v=a.points().get(Math.max(0,client.point));
                number(g,"顶高 "+v.y(),()->adjustHeight(-.5),()->adjustHeight(.5));
            }
            button(g,"车流  "+FLOWS[a.flow().ordinal()],()->replace(a.options(Flow.values()[(a.flow().ordinal()+1)%3],a.curve(),a.highway())));
            pair(g,a.curve()?"平滑曲线":"折线",()->replace(a.options(a.flow(),!a.curve(),a.highway())),
                a.highway()?"快速路":"普通路",()->replace(a.options(a.flow(),a.curve(),!a.highway())));
            button(g,a.existing()?"转为新建道路":"沿选点勘测既有路",()->{
                var result=a.existing()?new Route(a.id(),a.points(),p,a.flow(),false,a.highway(),false,0):RoadSurvey.scan(minecraft.level,a);
                client.point=-1;
                replace(result);
            });
            head(g,"道路断面  ·  "+(p.concrete()?"水泥":"沥青"),0xff25483e);
            pair(g,"读剪贴板",this::importTemplate,"模板 "+a.template(),this::nextTemplate);
            number(g,"路面宽 "+p.width(),()->resize(p.width()-1,p.left(),p.right()),()->resize(p.width()+1,p.left(),p.right()));
            number(g,"−X 路侧 "+p.left(),()->resize(p.width(),p.left()-1,p.right()),()->resize(p.width(),p.left()+1,p.right()));
            number(g,"＋X 路侧 "+p.right(),()->resize(p.width(),p.left(),p.right()-1),()->resize(p.width(),p.left(),p.right()+1));
            button(g,"切换沥青 / 水泥",()->replace(a.profile(new Profile(p.width(),p.left(),p.right(),!p.concrete(),p.stripes()),a.template())));
            stripeControls(g,p);
        }
        head(g,"工程",0xff41394d);
        pair(g,d.leftHand()?"左侧通行":"右侧通行",()->change(new Design(d.roads(),d.options(),!d.leftHand(),d.halves(),d.clearance())),
            d.halves()?"半高坡道":"整格坡道",()->change(new Design(d.roads(),d.options(),d.leftHand(),!d.halves(),d.clearance())));
        number(g,"净空 "+d.clearance(),()->change(new Design(d.roads(),d.options(),d.leftHand(),d.halves(),Math.max(2,d.clearance()-.5))),
            ()->change(new Design(d.roads(),d.options(),d.leftHand(),d.halves(),d.clearance()+.5)));
        number(g,"存档 "+client.slot,()->client.slot=Math.max(1,client.slot-1),()->client.slot++);
        pair(g,"保存工程",this::save,"读取工程",this::load);
        contentHeight=row+scroll;
    }

    private void control(GuiGraphics g,String text,int x,int y,int w,int color,Runnable action){
        if(y+18<0||y>=height)return;
        g.fill(x,y,x+w,y+18,color);
        g.drawCenteredString(font,font.plainSubstrByWidth(text,w-4),x+w/2,y+5,0xfff1f4f6);
        if(action!=null&&y>=30)controls.add(new Control(x,y,w,action));
    }
    private void head(GuiGraphics g,String text,int color){control(g,text,4,row,panel-8,color,null);row+=21;}
    private void button(GuiGraphics g,String label,Runnable run){
        control(g,label,4,row,panel-8,0xff39434e,run);
        row+=20;
    }
    private void pair(GuiGraphics g,String first,Runnable a,String second,Runnable b){
        control(g,first,4,row,panel/2-5,0xff39434e,a);
        control(g,second,panel/2+1,row,panel/2-5,0xff39434e,b);
        row+=20;
    }
    private void number(GuiGraphics g,String label,Runnable minus,Runnable plus){
        control(g,"−",4,row,22,0xff39434e,minus);
        control(g,label,28,row,panel-56,0xff303840,null);
        control(g,"+",panel-26,row,22,0xff39434e,plus);
        row+=20;
    }
    private int sx(double x){return (int)Math.round((x-client.view.x())*client.view.scale()+(width+panel)*.5);}
    private int sz(double z){return (int)Math.round((z-client.view.z())*client.view.scale()+height*.5);}
    private V world(double x,double y){
        var pos=client.view.world(x-panel,y,width-panel,height);
        int bx=(int)Math.floor(pos.x()),bz=(int)Math.floor(pos.z());
        double top;
        if(active().points().isEmpty()){
            short ground=tiles.exactGround(bx,bz);
            top=ground==RailMapGeometry.UNKNOWN?Math.floor(minecraft.player.getY()):ground;
        }else top=active().points().getLast().y();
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
            g.drawString(font,"路"+route.id()+" "+arrow,sx(pos.x())+4,sz(pos.z())-12,color);
        }
        for(Route route:client.design.roads()){
            for(int i=0;i<route.points().size();i++){
                V p=route.points().get(i);
                int x=sx(p.x()),y=sz(p.z());
                boolean picked=route==active()&&i==client.point;
                g.fill(x-3,y-3,x+4,y+4,picked?0xffffaa44:0xff62c8e0);
                if(route==active())g.drawString(font,"P"+(i+1),x+5,y-4,0xfff0f0f0);
            }
        }
        if(plan==null)return;
        for(Node n:plan.nodes()){
            int x=sx(n.center().x()),y=sz(n.center().z());
            g.renderOutline(x-6,y-6,13,13,n.key().equals(selected)?0xffffad45:0xff90ef97);
            g.drawString(font,KINDS[n.kind().ordinal()],x+8,y+6,0xffd3fdba);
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
        controls.clear();
        g.enableScissor(0,30,panel,height-2);
        sidebar(g);
        g.disableScissor();
        control(g,"三维预览",4,6,panel/2-5,0xff236457,null);
        control(g,"存草稿返回",panel/2+1,6,panel/2-5,0xff354755,null);
        controls.add(new Control(4,6,panel/2-5,this::preview));
        controls.add(new Control(panel/2+1,6,panel/2-5,this::onClose));
        g.fill(panel,0,width,18,0xe522272c);
        g.drawString(font,font.plainSubstrByWidth(status,width-panel-6),panel+4,5,0xfff6da99);
        g.fill(panel,height-28,width,height,0xe522272c);
        g.drawString(font,"左键绘制 · 右键分支 / 路口",panel+4,height-24,0xffeeeef2);
        g.drawString(font,"Shift 右拖点 · 中键平移 · Ctrl+Z",panel+4,height-12,0xffabc6d8);
    }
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
        var points=new ArrayList<>(active().points());
        double best=Double.POSITIVE_INFINITY;
        V snap=null;
        for(Route route:client.design.roads()){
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
        if(!points.isEmpty()&&pos.sub(points.getLast()).horizontal()<.1)return;
        if(hasShiftDown()&&!points.isEmpty()){
            var p=points.getLast();
            double a=Math.rint(Math.atan2(pos.z()-p.z(),pos.x()-p.x())*16/Math.PI)*Math.PI/16;
            double d=p.sub(pos).horizontal();
            pos=new V(p.x()+Math.cos(a)*d,pos.y(),p.z()+Math.sin(a)*d);
        }
        points.add(pos);
        selected=null;
        client.point=points.size()-1;
        replace(active().points(points));
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        try{
            if(x<panel){
                for(var c:controls.reversed())if(x>=c.x&&x<c.x+c.w&&y>=c.y&&y<c.y+18){
                    if(button==0)c.action.run();
                    break;
                }
                return true;
            }
            if(button==2)return true;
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
                for(Route r:client.design.roads())if(r.points().size()>=2){
                    var near=new RoadAxis(r).nearest(pos);
                    if(near.distance()<=Math.max(2,r.profile().half())){
                        addRoad(near.position());
                        return true;
                    }
                }
                selected=null;
                scroll=0;
            }else if(hit!=null&&!hasAltDown()&&(hit.index==client.index||!active().points().isEmpty()&&client.point!=active().points().size()-1)){
                select(hit.index);
                client.point=hit.point;
            }else drawPoint(pos);
        }catch(RuntimeException ex){status=error(ex);}
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button==2)client.view=client.view.pan(dx,dy);
        if(dragging&&button==1&&x>=panel){
            V p=world(x,y);
            move(client.point,new V(p.x(),active().points().get(client.point).y(),p.z()));
        }
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(dragging){dragging=false;remember(original);}
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){
        if(x<panel)scroll=Math.clamp(scroll-(int)(vertical*28),0,Math.max(0,contentHeight-height+5));
        else client.view=client.view.zoom(vertical,x-panel,y,width-panel,height);
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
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
}
