package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailAlignment;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** The optional pole template has independent spacing; the base repeats at its full depth. */
public record RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,
                          double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires,boolean repair,boolean tunnel,RailPaving paving,RailAlignment.Spec alignment,RailAnchors anchors,RailVegetation.Options vegetation,RailPlacement placement) {
    public RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires,boolean repair,boolean tunnel,RailPaving paving,RailAlignment.Spec alignment,RailAnchors anchors,RailVegetation.Options vegetation){this(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,alignment,anchors,vegetation,RailPlacement.DEFAULT);}
    public RailRequest placement(RailPlacement settings){return new RailRequest(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,alignment,anchors,vegetation,settings);}
    public RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires,boolean repair,boolean tunnel,RailPaving paving,RailAlignment.Spec alignment,RailAnchors anchors) {this(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,alignment,anchors,RailVegetation.Options.OFF);}
    public RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires,boolean repair,boolean tunnel,RailPaving paving,RailAlignment.Spec alignment) {this(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,alignment,RailAnchors.NONE);}
    public RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires,boolean repair,boolean tunnel,RailPaving paving) {this(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,RailAlignment.Spec.LEGACY);}
    public RailRequest aligned(RailAlignment.Spec spec){return new RailRequest(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,spec,anchors,vegetation,placement);}
    public RailRequest anchored(RailAnchors a){return new RailRequest(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,alignment,a,vegetation,placement);}
    public RailRequest clearing(RailVegetation.Options v){return new RailRequest(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,paving,alignment,anchors,v,placement);}
    public RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires,boolean repair,boolean tunnel) {this(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,repair,tunnel,RailPaving.OFF);}
    public RailRequest(List<RailPath.V> controls,RailTemplate base,RailTemplate pole,double span,int poleHeight,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires) {this(controls,base,pole,span,poleHeight,snap,overrideGrade,grade,cant,wires,false,false);}
    public record Seed(int x,int y,int z,BlockState state,double offsetX,double offsetY) {
        public Seed(int x,int y,int z,BlockState state) { this(x,y,z,state,0,0); }
        public BlockPos pos() { return new BlockPos(x,y,z); }
    }
    public RailRequest(List<RailPath.V> controls,List<Seed> seeds,int width,int depth,double span,boolean snap,boolean overrideGrade,double grade,double cant,boolean wires) {
        this(controls,new RailTemplate("模板",seeds,width,depth,List.of()),null,span,0,snap,overrideGrade,grade,cant,wires);
    }
    public RailRequest {
        controls=List.copyOf(controls);
        require(controls.size()>=2&&controls.size()<=16,"铁路模式需要 2～16 个控制点");
        require(paving!=null,"缺少填隙设置");
        require(alignment!=null,"缺少定线设置");
        require(anchors!=null,"缺少接线约束");
        require(base!=null,"缺少轨基模板");
        if(anchors.group()!=null)base=RailTransition.centered(base,anchors.group().starts().size());
        require(placement!=null,"缺少施工设置");
        require(vegetation!=null,"缺少植被清理设置");
        if(placement.route().active()){
            require(!anchors.any()&&!tunnel&&!vegetation.enabled(),"既有线施工不能同时续建、开挖或清理植被");
            if(paving.enabled())require(pole==null&&!wires&&!placement.bridge().enabled(),"既有线路基须单独补铺");
            else require(pole!=null,"既有线补网需要独立网架模板");
        }
        require(Double.isFinite(span)&&span>=4&&span<=48,"独立网架杆距必须在 4～48 格内");
        require(poleHeight>=-32&&poleHeight<=32,"网架高度偏移必须在 ±32 格内");
        require(Double.isFinite(cant)&&Math.abs(cant)<=15,"超高角度必须在 ±15° 内");
        require(Double.isFinite(grade)&&Math.abs(grade)<=70,"坡度必须在 ±70‰ 内");
    }
    boolean pavingExisting(){return placement.route().active()&&paving.enabled();}
    static RailRequest existingBed(RailExistingRoute route,RailSpanGroup group,RailPaving settings){
        require(route.active()&&settings.enabled(),"请先选择实轨区间并启用伪装猫路基");
        var controls=List.of(route.edges().getFirst().entry(),route.edges().getLast().exit());
        var reference=new RailTemplate("既有股道",List.of(new Seed(0,0,0,com.simibubi.create.AllBlocks.TRACK.getDefaultState())),1,1,List.of());
        return new RailRequest(controls,reference,null,16,0,false,false,0,0,false,false,false,settings)
            .placement(new RailPlacement(route,RailPlacement.Bridge.OFF,RailPlacement.Side.TEMPLATE,group));
    }
    public List<Seed> seeds(){return base.seeds();}
    public int width(){return base.width();}
    public int depth(){return base.depth();}
    public boolean separatePoles(){return pole!=null;}
    public void write(FriendlyByteBuf b) {
        write(b,t->t.write(b));
    }
    void write(FriendlyByteBuf b,java.util.function.Consumer<RailTemplate> template) {
        b.writeVarInt(controls.size());
        for(var p:controls) { b.writeDouble(p.x());b.writeDouble(p.y());b.writeDouble(p.z()); }
        template.accept(base);b.writeBoolean(pole!=null);if(pole!=null)template.accept(pole);
        b.writeDouble(span);b.writeInt(poleHeight);b.writeBoolean(snap);
        b.writeBoolean(overrideGrade);b.writeDouble(grade);b.writeDouble(cant);b.writeBoolean(wires);b.writeBoolean(repair);b.writeBoolean(tunnel);paving.write(b);b.writeNbt(RailAlignmentIO.save(alignment));b.writeNbt(anchors.save());vegetation.write(b);b.writeNbt(placement.save());
    }
    public static RailRequest read(FriendlyByteBuf b) {
        return read(b,()->RailTemplate.read(b));
    }
    static RailRequest read(FriendlyByteBuf b,java.util.function.Supplier<RailTemplate> template) {
        int n=b.readVarInt(); require(n>=2&&n<=16,"控制点数量超限");
        List<RailPath.V> c=new ArrayList<>();
        for(int i=0;i<n;i++) c.add(new RailPath.V(b.readDouble(),b.readDouble(),b.readDouble()));
        var base=template.get();var pole=b.readBoolean()?template.get():null;
        return new RailRequest(c,base,pole,b.readDouble(),b.readInt(),b.readBoolean(),b.readBoolean(),b.readDouble(),b.readDouble(),b.readBoolean(),b.readBoolean(),b.readBoolean(),RailPaving.read(b),RailAlignmentIO.load(b.readNbt()),RailAnchors.load(b.readNbt()),RailVegetation.Options.read(b),RailPlacement.load(b.readNbt()));
    }
}
