package cn.axiomroads.loft.road;

import cn.axiomroads.loft.AxiomMaskCompat;
import cn.axiomroads.loft.core.RailMapGeometry.View;
import cn.axiomroads.loft.rail.RoadMapScreen;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskManager;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.RegionHelper;
import com.moulberry.axiom.world_modification.HistoryEntry;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import static cn.axiomroads.loft.road.RoadProject.*;

public final class RoadClient {
    private final ClientLevel level=Minecraft.getInstance().level;
    public Design design=Design.empty();
    public final Map<Integer,RoadTemplate> templates=new TreeMap<>();
    public final Deque<Design> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    public View view;
    public int index,point=-1,slot=1;
    public String message="";
    private Map<BlockPos,BlockState> expected=Map.of(),changes=Map.of();
    private boolean keep;

    public boolean valid(){return level!=null&&level==Minecraft.getInstance().level;}
    public boolean ready(){return valid()&&!changes.isEmpty();}
    public void open(ChunkedBlockRegion region,boolean keepExisting){
        if(!valid())return;
        keep=keepExisting;
        clear(region);
        Minecraft.getInstance().setScreen(new RoadMapScreen(this,region));
    }
    public void clear(ChunkedBlockRegion region){
        expected=Map.of();
        changes=Map.of();
        region.clear();
        region.dirtyAll();
    }
    public RoadTemplate capture(){
        if(Clipboard.INSTANCE.isEmpty())throw new IllegalArgumentException("先用 Axiom 沿 Z 轴复制一段道路");
        var region=Clipboard.INSTANCE.getClipboard().blockRegion();
        var min=region.min();
        var states=new HashMap<BlockPos,BlockState>();
        region.forEachEntry((x,y,z,state)->{
            if(!state.isAir())states.put(new BlockPos(x,y,z).subtract(min),state);
        });
        return new RoadTemplate(states,region.max().getX()-min.getX()+1,region.max().getZ()-min.getZ()+1);
    }
    public Path file(){
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/axiom-connected-loft/roads/road-"+slot+".nbt");
    }
    public void save() throws java.io.IOException {
        RoadFile.save(file(),level.dimension().location().toString(),new RoadFile.Project(design,templates));
    }
    public void load() throws java.io.IOException {
        var project=RoadFile.load(file(),level.dimension().location().toString());
        design=project.design();
        templates.clear();
        templates.putAll(project.templates());
        undo.clear();
        redo.clear();
        point=-1;
        index=0;
    }
    private BlockState read(BlockPos pos){
        if(level.isOutsideBuildHeight(pos)||level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null)
            throw new IllegalStateException("请加载施工区块并检查高度 "+pos.toShortString());
        return level.getBlockState(pos);
    }
    public void preview(Plan plan,ChunkedBlockRegion region){
        if(!valid()||!plan.issues().isEmpty())throw new IllegalArgumentException("请先处理地图中的冲突");
        var blocks=RoadTemplate.resolve(plan,design,templates);
        var previous=new HashMap<BlockPos,BlockState>();
        var mask=MaskManager.getDestMask();
        var context=new MaskContext(level);
        var iterator=blocks.entrySet().iterator();
        while(iterator.hasNext()){
            var entry=iterator.next();
            var pos=entry.getKey();
            var state=read(pos);
            if(state.equals(entry.getValue())){iterator.remove();continue;}
            if(!AxiomMaskCompat.test(mask,context,pos.getX(),pos.getY(),pos.getZ()))
                throw new IllegalArgumentException("目标蒙版截断道路 "+pos.toShortString());
            if(keep&&!state.isAir())throw new IllegalArgumentException("保留已有方块限制施工 "+pos.toShortString());
            previous.put(pos,state);
        }
        if(blocks.isEmpty())throw new IllegalArgumentException("无待铺方块，请绘制道路或连接既有路");
        changes=blocks;
        expected=previous;
        render(region);
        message="待铺 "+changes.size()+" 格，Enter 施工";
    }
    public void render(ChunkedBlockRegion region){
        region.clear();
        if(ready())changes.forEach((pos,state)->region.addBlockWithoutDirty(pos.getX(),pos.getY(),pos.getZ(),state));
        region.dirtyAll();
    }
    public void paste(ChunkedBlockRegion region,boolean keepExisting){
        try{
            if(!ready()||keep!=keepExisting)throw new IllegalStateException("请重新生成公路预览");
            var mask=MaskManager.getDestMask();
            var context=new MaskContext(level);
            for(var entry:expected.entrySet()){
                var pos=entry.getKey();
                if(!entry.getValue().equals(read(pos))||!AxiomMaskCompat.test(mask,context,pos.getX(),pos.getY(),pos.getZ()))
                    throw new IllegalStateException("预览后现场或蒙版有变化，请复核 "+pos.toShortString());
            }
            render(region);
            RegionHelper.pushBlockRegionChange(region,null,"公路路网 · "+changes.size()+" 格",
                keep?HistoryEntry.MODIFIER_KEEP_EXISTING:0,null);
            message="公路路网已提交至 Axiom";
            clear(region);
        }catch(RuntimeException ex){message=ex.getMessage();}
    }
}
