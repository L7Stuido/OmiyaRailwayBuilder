package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** An existing single-curve RailX endpoint. tangent points out of the old railway. */
public record RailAnchors(RailAnchors.Anchor start,RailAnchors.Anchor end,RailSeam seam,Group group) {
    public RailAnchors(Anchor start,Anchor end,RailSeam seam){this(start,end,seam,null);}
    record Group(List<Anchor> starts,List<Anchor> ends){
        Group{
            require(!starts.isEmpty()&&starts.size()<=4,"请选择 1～4 个实轨末端");
            require(ends.isEmpty()||ends.size()==starts.size(),"两端所选股数必须相同");
            starts=ordered(starts,true);
            ends=ends.isEmpty()?List.of():ordered(ends,false);
            var positions=new HashSet<BlockPos>();
            for(var line:List.of(starts,ends))for(var a:line)
                require(!a.junction()&&positions.add(a.pos()),"续建需要互不重复的实轨末端");
        }
        static V direction(List<Anchor> row){
            var sum=row.stream().map(Anchor::tangent).reduce(V::add).orElseThrow();
            require(sum.horizontal()>1e-6,"请选择同一端、朝向一致的轨道");
            return sum.unit();
        }
        static V center(List<Anchor> row){
            return row.stream().map(Anchor::center).reduce(V::add).orElseThrow().mul(1d/row.size());
        }
        private static List<Anchor> ordered(List<Anchor> row,boolean start){
            var t=direction(row);
            var side=new V(t.z(),0,-t.x()).unit().mul(start?1:-1);
            var sorted=row.stream().sorted(Comparator.comparingDouble(a->a.center().dot(side))).toList();
            for(int i=0;i<sorted.size();i++){
                var a=sorted.get(i);
                require(t.dot(a.tangent())>0,"请选择朝向一致的轨道末端");
                if(i>0)require(a.center().sub(sorted.get(i-1).center()).dot(side)>.001,"所选端点无法按横向区分股道");
            }
            return sorted;
        }
    }
    static RailAnchors grouped(List<Anchor> starts,List<Anchor> ends,RailSeam seam){
        var g=new Group(starts,ends);
        return new RailAnchors(g.starts.getFirst(),ends.isEmpty()?null:g.ends.getFirst(),seam,g);
    }
    List<Anchor> all(){
        if(group==null)return java.util.stream.Stream.of(start,end).filter(Objects::nonNull).toList();
        return java.util.stream.Stream.concat(group.starts.stream(),group.ends.stream()).toList();
    }
    public RailAnchors(Anchor start,Anchor end){this(start,end,null);}
    public RailAnchors {require(seam==null||start!=null&&!start.junction(),"续建回执需要线路末端");}
    public static final RailAnchors NONE=new RailAnchors(null,null);
    public record Anchor(BlockPos pos,BlockState state,V center,V tangent,V normal,BlockPos incoming,BlockPos through) {
        public Anchor(BlockPos pos,BlockState state,V center,V tangent,V normal){this(pos,state,center,tangent,normal,null,null);}
        public boolean junction(){return through!=null;}
        Anchor facing(V direction){
            return junction()&&tangent.dot(direction)<0?new Anchor(pos,state,center,tangent.mul(-1),normal,through,incoming):this;
        }
        boolean sameFrame(Anchor other){
            return pos.equals(other.pos)&&state.equals(other.state)&&center.distance(other.center)<1e-6
                &&tangent.distance(other.tangent)<1e-6&&normal.distance(other.normal)<1e-6;
        }
        boolean matches(Anchor saved){
            var oriented=facing(saved.tangent);
            return oriented.sameFrame(saved)&&Objects.equals(oriented.incoming,saved.incoming)&&Objects.equals(oriented.through,saved.through);
        }
        public Anchor {
            require(pos!=null&&state!=null&&center.finite()&&tangent.finite()&&normal.finite(),"既有轨道约束参数无效");
            require(Math.abs(tangent.length()-1)<1e-6&&Math.abs(normal.length()-1)<1e-6&&Math.abs(tangent.dot(normal))<1e-6,"既有轨道方向／法线无效");
            require(Math.abs(center.x()-pos.getX()-.5)<=1&&Math.abs(center.z()-pos.getZ()-.5)<=1&&Math.abs(center.y()-pos.getY())<=1,"既有轨道偏移超出原生范围");
        }
    }
    public boolean any(){return start!=null||end!=null;}
    public static Anchor capture(Level level,BlockPos pos) {
        require(level.getBlockEntity(pos) instanceof FlexiTrackBlockEntity,"请选择 RailX 曲线的末端轨道节点");
        var be=(TrackBlockEntity)level.getBlockEntity(pos);
        require(be.getConnections().size()==1,"请选择仅连接一条曲线的末端节点，不能接入交叉或中间节点");
        return fromCurve(level,pos,be.getConnections().values().iterator().next(),null);
    }
    static Anchor capture(RailTrackView tracks,BlockPos pos){
        var links=tracks.connections(pos);
        var state=tracks.getBlockState(pos);
        require(state.getBlock() instanceof com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlock&&links.size()==1,
            "请选择只有一条连接的 RailX 末端："+pos.toShortString());
        return fromCurve(state,pos,links.values().iterator().next(),null);
    }
    public static Anchor junction(Level level, BlockPos pos, V forward) {
        require(level.getBlockEntity(pos) instanceof FlexiTrackBlockEntity, "请选择已铺设的 RailX 中间节点");
        var edges=((TrackBlockEntity)level.getBlockEntity(pos)).getConnections();
        require(edges.size()>=2,"道岔需选择有贯通连接的轨道节点");
        var ordered=edges.values().stream().sorted(Comparator.comparing(c->c.bePositions.getSecond())).toList();
        com.simibubi.create.content.trains.track.BezierConnection incoming=null,through=null;
        double best=-Double.MAX_VALUE;
        for(var a:ordered)for(var b:ordered){
            if(!compatible(a,b))continue;
            // Where branch tangents coincide, prefer the straightest continuation between the far endpoints.
            var chordA=net.minecraft.world.phys.Vec3.atLowerCornerOf(a.bePositions.getSecond().subtract(pos)).normalize();
            var chordB=net.minecraft.world.phys.Vec3.atLowerCornerOf(b.bePositions.getSecond().subtract(pos)).normalize();
            double score=-2*RailPlan.point(a.axes.getFirst().normalize()).dot(forward)-chordA.dot(chordB);
            if(score>best){best=score;incoming=a;through=b;}
        }
        require(incoming!=null,"道岔入口需要共切线、同法线且无超高的正线节点");
        return fromCurve(level,pos,incoming,through.bePositions.getSecond());
    }
    private static boolean compatible(com.simibubi.create.content.trains.track.BezierConnection a,com.simibubi.create.content.trains.track.BezierConnection b){
        var axis=a.axes.getFirst().normalize();
        var center=a.starts.getFirst().subtract(axis.scale(.5));
        return axis.dot(b.axes.getFirst().normalize()) < -.999999
            && center.distanceTo(b.starts.getFirst().subtract(b.axes.getFirst().normalize().scale(.5)))<1e-5
            && a.normals.getFirst().distanceTo(b.normals.getFirst())<1e-5
            && Math.abs(a.normals.getFirst().dot(new net.minecraft.world.phys.Vec3(axis.z,0,-axis.x).normalize()))<1e-4;
    }
    private static Anchor fromCurve(Level level,BlockPos pos,com.simibubi.create.content.trains.track.BezierConnection c,BlockPos through){
        return fromCurve(level.getBlockState(pos),pos,c,through);
    }
    private static Anchor fromCurve(BlockState state,BlockPos pos,com.simibubi.create.content.trains.track.BezierConnection c,BlockPos through){
        var outward=c.axes.getFirst().scale(-1).normalize();
        var center=c.starts.getFirst().add(outward.scale(.5));
        return new Anchor(pos.immutable(),state,RailPlan.point(center),RailPlan.point(outward),RailPlan.point(c.normals.getFirst()),through==null?null:c.bePositions.getSecond(),through);
    }
    public static void verify(Level level,Anchor expected) {
        if(expected==null)return;
        Anchor actual;
        if(expected.junction()){
            require(level.getBlockEntity(expected.pos()) instanceof FlexiTrackBlockEntity,"道岔节点已被移除");
            var edges=((TrackBlockEntity)level.getBlockEntity(expected.pos())).getConnections();
            var a=edges.get(expected.incoming());var b=edges.get(expected.through());
            require(a!=null&&b!=null&&compatible(a,b),"道岔原有连接已变化");
            actual=fromCurve(level,expected.pos(),a,expected.through());
        }else actual=capture(level,expected.pos());
        require(Objects.equals(actual.incoming(),expected.incoming())&&Objects.equals(actual.through(),expected.through()),"道岔原有连接已变化");
        require(actual.state().equals(expected.state())&&actual.center().distance(expected.center())<1e-7&&actual.tangent().distance(expected.tangent())<1e-7&&actual.normal().distance(expected.normal())<1e-7,"既有轨道已变化，请重新读取端点约束");
    }
    private static CompoundTag vector(V v){var t=new CompoundTag();t.putDouble("X",v.x());t.putDouble("Y",v.y());t.putDouble("Z",v.z());return t;}
    private static V vector(CompoundTag t){return new V(t.getDouble("X"),t.getDouble("Y"),t.getDouble("Z"));}
    private static CompoundTag save(Anchor a){var t=new CompoundTag();if(a.junction()){t.putLong("Incoming",a.incoming().asLong());t.putLong("Through",a.through().asLong());}t.putLong("Pos",a.pos().asLong());t.put("State",NbtUtils.writeBlockState(a.state()));t.put("Center",vector(a.center()));t.put("Tangent",vector(a.tangent()));t.put("Normal",vector(a.normal()));return t;}
    private static Anchor loadAnchor(CompoundTag t){return new Anchor(BlockPos.of(t.getLong("Pos")),NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),t.getCompound("State")),vector(t.getCompound("Center")),vector(t.getCompound("Tangent")),vector(t.getCompound("Normal")),t.contains("Through")?BlockPos.of(t.getLong("Incoming")):null,t.contains("Through")?BlockPos.of(t.getLong("Through")):null);}
    private static ListTag row(List<Anchor> anchors){
        var list=new ListTag();for(var a:anchors)list.add(save(a));return list;
    }
    private static List<Anchor> row(ListTag list){
        require(list.size()<=4,"续建最多 4 股");
        return list.stream().map(t->loadAnchor((CompoundTag)t)).toList();
    }
    public CompoundTag save(){
        var t=new CompoundTag();
        if(seam!=null)t.put("Seam",seam.save());
        if(start!=null)t.put("Start",save(start));
        if(end!=null)t.put("End",save(end));
        if(group!=null){t.put("Starts",row(group.starts));t.put("Ends",row(group.ends));}
        return t;
    }
    public static RailAnchors load(CompoundTag t){
        require(t!=null,"缺少接线约束");
        var seam=t.contains("Seam")?RailSeam.load(t.getCompound("Seam")):null;
        if(t.contains("Starts"))return grouped(row(t.getList("Starts",10)),row(t.getList("Ends",10)),seam);
        return new RailAnchors(t.contains("Start")?loadAnchor(t.getCompound("Start")):null,t.contains("End")?loadAnchor(t.getCompound("End")):null,seam);
    }
}
