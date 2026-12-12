package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.nbt.*;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** A map draft stays detached from the Axiom tool and its saved survey until applied. */
public final class RailMapDocument {
    public record State(List<V> points,RailAlignment.Spec alignment,double grade,double cant,boolean overrideGrade,boolean snap) {
        public State {points=List.copyOf(points);require(points.size()<=16,"最多 16 个钢笔点");for(var p:points)require(p.finite()&&Math.abs(p.x())<=30_000_000&&Math.abs(p.z())<=30_000_000&&Math.abs(p.y())<32767,"路径坐标无效");require(Double.isFinite(grade)&&Math.abs(grade)<=70&&Double.isFinite(cant)&&Math.abs(cant)<=15,"坡度／超高超出范围");}
        public RailPath path(){return new RailPath(points,overrideGrade,grade,alignment);}
        public State points(List<V> p){
            var spec=alignment;
            if(p.size()!=points.size()&&!spec.spans().isEmpty()){
                var spans=new HashMap<Integer,cn.axiomroads.loft.core.RailCurveSpan>();
                for(int i=0;i+1<p.size();i++){
                    int old=points.indexOf(p.get(i));
                    if(spec.spans().containsKey(old)&&old+1<points.size()&&points.get(old+1).equals(p.get(i+1)))spans.put(i,spec.spans().get(old));
                }
                spec=spec.withSpans(spans);
            }
            return new State(p,spec,grade,cant,overrideGrade,snap);
        }
        public State alignment(RailAlignment.Spec s){return new State(points,s,grade,cant,overrideGrade,snap);}
    }
    private CompoundTag settings;
    private State state;
    // Settings are copy-on-write. Point drags can share all inactive NBT records.
    private record Snapshot(State state,CompoundTag settings){}
    private final ArrayDeque<Snapshot> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    private int revision;
    private Snapshot gesture;
    private java.util.function.BiFunction<CompoundTag,CompoundTag,CompoundTag> reconnect;
    void onGeometryChange(java.util.function.BiFunction<CompoundTag,CompoundTag,CompoundTag> listener){reconnect=listener;}
    public RailMapDocument(CompoundTag settings){this.settings=settings.copy();state=decode(settings);}
    RailMapDocument forPreviewReturn(){
        endGesture();
        var result=new RailMapDocument(settings);result.state=state;
        result.undo.addAll(undo);result.redo.addAll(redo);
        return result;
    }
    public RailPlacement.Bridge bridge(){return RailPlacement.editorSettings(settings.getCompound("RailBridgeFine")).bridge();}
    public RailPlacement.Side side(){return RailPlacement.load(settings.getCompound("RailBridgeFine")).side();}
    public void side(RailPlacement.Side value){placement(new RailPlacement(RailExistingRoute.EMPTY,bridge(),value));}
    public void bridge(RailPlacement.Bridge value){placement(new RailPlacement(RailExistingRoute.EMPTY,value,side()));}
    private void placement(RailPlacement options){
        var tag=options.save();
        if(!settings.getCompound("RailBridgeFine").equals(tag)){checkpoint();settings=settings.copy();settings.put("RailBridgeFine",tag);revision++;}
    }
    boolean junction(){return settings.getCompound("RailAnchors").getCompound("Start").contains("Through");}
    void extendToward(RailPath path,double x,double z){
        require(path!=null&&state.alignment.mode()==2,"请先确定道岔入口圆弧");
        boolean first=state.points().size()==1;
        double station=first?0:path.length();
        var end=path.at(station);
        var tangent=path.frame(station,0,0,false,0).tangent();
        double dx=x-end.x(),dz=z-end.z(),h=tangent.horizontal();
        double forward=(dx*tangent.x()+dz*tangent.z())/h;
        double side=(dx*tangent.z()-dz*tangent.x())/h;
        require(forward>=1,"请点击岔后端点前方");
        var spec=state.alignment();var legs=new ArrayList<>(spec.legs());
        if(first){
            require(side*legs.getFirst().angle()>0,"请在所选分岔侧、沿主线前方点击第一个点");
            legs.clear();
        }
        double radius=spec.radius(),length=forward;
        if(Math.abs(side)>.01){
            double circle=(forward*forward+side*side)/(2*Math.abs(side));
            require(circle>=100-1e-8,"该点需要小于 100 米的半径，请向前延伸或靠近主线");
            radius=Math.min(radius,Math.max(100,circle));
            double across=radius-Math.abs(side),distance=Math.max(radius,Math.hypot(forward,across));
            if(distance*distance-radius*radius<4&&circle<=3000){radius=Math.max(100,circle);distance=radius;across=radius-Math.abs(side);}
            double angle=Math.atan2(forward,across)-Math.acos(radius/distance);
            length=Math.sqrt((distance-radius)*(distance+radius));
            if(Math.toDegrees(angle)<.1){require(Math.abs(side)<.1,"目标偏角小于 0.1°，请沿切线或增大横移");length=forward;}
            else{
                require(radius*angle>=2,"圆弧不足 2 米，请增大横移");
                legs.add(new RailAlignment.Leg(true,0,radius,Math.copySign(Math.toDegrees(angle),side),0));
            }
        }
        require(length<.01||length>=2,"相切直线不足 2 米，请向前延伸");
        if(length>=2)legs.add(new RailAlignment.Leg(false,length,radius,0,0));
        if(first)require(!legs.isEmpty()&&legs.getFirst().arc(),"请增加首点向分岔侧的偏移");
        var next=new RailAlignment.Spec(2,spec.radii(),spec.radius(),spec.transition(),spec.headingStep(),false,legs,spec.grades(),spec.autoCant(),spec.cantRamp());
        var points=new ArrayList<>(state.points());points.add(grid(x,end.y()+forward*tangent.y()/h,z));
        change(state.points(points).alignment(next));
    }
    public int activeId(){return RailProject.active(settings);}
    public State state(){return state;} public int revision(){return revision;}
    public double radius(int selected){var s=state.alignment;return s.mode()==1&&selected>0&&selected<state.points.size()-1&&selected-1<s.radii().size()?s.radii().get(selected-1):s.radius();}
    public void radius(int selected,double value,boolean all) {
        RailAlignment.radius(value);var s=state.alignment;var radii=new ArrayList<>(s.radii());
        if(s.mode()==1||all){int count=Math.max(0,state.points.size()-2);while(radii.size()<count)radii.add(s.radius());if(all)Collections.fill(radii,value);else if(selected>0&&selected<=count)radii.set(selected-1,value);}
        change(state.alignment(new RailAlignment.Spec(s.mode(),radii,value,s.transition(),s.headingStep(),s.quantize(),s.legs(),s.grades(),s.autoCant(),s.cantRamp())));
    }
    /** Compare the values Axiom actually loaded, allowing its float-backed controls. */
    public static boolean matchesApplied(CompoundTag wanted,CompoundTag actual) {
        if(!decode(wanted).points.equals(decode(actual).points)||!actual.getBoolean("ConnectedLoftRail"))return false;
        for(String key:wanted.getAllKeys())if(key.startsWith("Rail")&&!key.equals("RailMapVersion")&&!key.equals("RailDimension")&&!sameTag(wanted.get(key),actual.get(key)))return false;
        return actual.getInt("CurveType")==4&&!actual.getBoolean("Looped");
    }
    private static boolean sameTag(Tag a,Tag b) {
        if(a instanceof NumericTag left&&b instanceof NumericTag right&&a.getId()<=Tag.TAG_LONG&&b.getId()<=Tag.TAG_LONG)return left.getAsLong()==right.getAsLong();
        if(a instanceof NumericTag x&&b instanceof NumericTag y)return Math.abs(x.getAsDouble()-y.getAsDouble())<=1e-5*Math.max(1,Math.abs(x.getAsDouble()));
        if(a instanceof CompoundTag x&&b instanceof CompoundTag y){if(!x.getAllKeys().equals(y.getAllKeys()))return false;for(var k:x.getAllKeys())if(!sameTag(x.get(k),y.get(k)))return false;return true;}
        if(a instanceof ListTag x&&b instanceof ListTag y){if(x.size()!=y.size())return false;for(int i=0;i<x.size();i++)if(!sameTag(x.get(i),y.get(i)))return false;return true;}
        return Objects.equals(a,b);
    }
    private Snapshot snapshot(){return new Snapshot(state,settings);}
    private void pushUndo(Snapshot previous){
        undo.addLast(previous);
        while(undo.size()>64)undo.removeFirst();
        redo.clear();
    }
    private void checkpoint(){if(gesture==null)pushUndo(snapshot());}
    public void beginGesture(){if(gesture==null)gesture=snapshot();}
    void cancelGesture(){
        if(gesture!=null){state=gesture.state();settings=gesture.settings();gesture=null;revision++;}
    }
    public void endGesture(){
        if(gesture!=null&&!gesture.equals(snapshot()))pushUndo(gesture);
        gesture=null;
    }
    public boolean change(State next){
        if(state.equals(next))return false;
        var project=settings.getCompound(RailProject.KEY);
        var updated=settings;
        if(reconnect!=null&&(!project.getCompound("Parents").isEmpty()||!project.getCompound("EndParents").isEmpty())){
            String dim=settings.getString("RailDimension");
            updated=reconnect.apply(encode(dim,state),encode(dim,next));
        }
        checkpoint();settings=updated;state=next;revision++;return true;
    }
    private void restore(ArrayDeque<Snapshot> from,ArrayDeque<Snapshot> to){
        endGesture();
        if(from.isEmpty())return;
        to.addLast(snapshot());
        var target=from.removeLast();
        state=target.state();settings=target.settings();revision++;
    }
    public void undo(){restore(undo,redo);}
    public void redo(){restore(redo,undo);}
    public void switchRoute(CompoundTag tag){var next=decode(tag);checkpoint();state=next;settings=tag.copy();revision++;}
    void navigate(CompoundTag tag){var next=decode(tag);state=next;settings=tag.copy();revision++;}
    public void load(CompoundTag tag){switchRoute(tag);}
    public CompoundTag encode(String dimension){return encode(dimension,state);}
    private CompoundTag encode(String dimension,State state){
        var tag=settings.copy();tag.remove("PlayerPosX");tag.remove("PlayerPosY");tag.remove("PlayerPosZ");
        tag.putInt("RailMapVersion",1);tag.putString("RailDimension",dimension);tag.putBoolean("ConnectedLoftRail",true);tag.putInt("ConnectedLoftShape",2);tag.putInt("CurveType",4);tag.putBoolean("Looped",false);
        var alignment=RailAlignmentIO.save(state.alignment);if(state.alignment.grades().size()==1&&Math.abs(state.alignment.grades().getFirst().perMille()-state.grade)<1e-7)alignment.put("Grades",new ListTag());
        tag.put("RailAlignment",alignment);tag.putFloat("RailGrade",(float)state.grade);tag.putFloat("RailCant",(float)state.cant);tag.putBoolean("RailOverrideGrade",state.overrideGrade);tag.putBoolean("RailSnap",state.snap);
        // Axiom path points are voxel-centred. Use the same grid in the map, file and tool.
        var list=new ListTag();for(var p:state.points){var n=new CompoundTag();n.putInt("X",(int)Math.floor(p.x()));n.putInt("Y",(int)Math.floor(p.y()));n.putInt("Z",(int)Math.floor(p.z()));list.add(n);}tag.put("PathPoints",list);
        return tag;
    }
    static State decode(CompoundTag tag) {
        require(!tag.contains("RailMapVersion")||tag.getInt("RailMapVersion")==1,"二维线路文件版本不支持");
        var list=tag.getList("PathPoints",Tag.TAG_COMPOUND);require(list.size()<=16,"线路控制点数量超限");
        var points=new ArrayList<V>();for(var v:list){var n=(CompoundTag)v;points.add(new V(n.getInt("X")+.5,n.getInt("Y")+.5,n.getInt("Z")+.5));}
        var spec=tag.contains("RailAlignment")?RailAlignmentIO.load(tag.getCompound("RailAlignment")):RailAlignment.Spec.LEGACY;
        return new State(points,spec,tag.getFloat("RailGrade"),tag.getFloat("RailCant"),tag.getBoolean("RailOverrideGrade"),tag.getBoolean("RailSnap"));
    }
    public static V grid(double x,double y,double z){return new V(Math.floor(x)+.5,Math.floor(y)+.5,Math.floor(z)+.5);}
}
