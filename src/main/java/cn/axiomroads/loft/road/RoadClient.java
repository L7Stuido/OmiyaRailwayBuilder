package cn.axiomroads.loft.road;

import cn.axiomroads.loft.AxiomMaskCompat;
import cn.axiomroads.loft.core.RailMapGeometry.View;
import cn.axiomroads.loft.rail.RoadMapScreen;
import com.moulberry.axiom.AsyncChunkProvider;
import com.moulberry.axiom.ClientEvents;
import com.moulberry.axiom.UserAction;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskManager;
import com.moulberry.axiom.packets.SupportedProtocol;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.RegionHelper;
import com.moulberry.axiom.world_modification.BlockBuffer;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiom.world_modification.HistoryEntry;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import static cn.axiomroads.loft.road.RoadProject.*;

public final class RoadClient {
    private final ClientLevel level=Minecraft.getInstance().level;
    public volatile Design design=Design.empty();
    public volatile boolean autoSurvey=true;
    public record Preview(Design measured,Plan plan,Map<BlockPos,BlockState> openings,boolean localOnly){}
    public final Map<Integer,RoadTemplate> templates=new TreeMap<>();
    public final Deque<Design> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    public View view;
    public int index,point=-1,slot=1;
    public String message="";
    private RoadPlacement placement;
    private Map<BlockPos,BlockState> draft=Map.of();
    private List<Issue> conflicts=List.of();
    private RoadPreviewEditor editor;
    private int requestId;
    private long pendingUntil;
    private BooleanSupplier keepExisting;
    private boolean keep;

    public boolean valid(){return level!=null&&level==Minecraft.getInstance().level;}
    public void remember(Design previous){
        if(previous.roads().isEmpty())return;
        undo.push(previous);
        while(undo.size()>96)undo.removeLast();
        redo.clear();
    }
    public boolean editing(){return editor!=null&&valid();}
    public void drawEditor(AxiomWorldRenderContext context){
        editor.render(context,pendingUntil==0);
    }
    public UserAction.ActionResult editorAction(UserAction action){
        return editor.action(action,pendingUntil==0);
    }
    public String editorLabel(){return editor.label();}
    public boolean ready(){
        if(pendingUntil!=0 && System.nanoTime()>=pendingUntil){
            cancelRequest();
            message="远处区块读取超时，可按 Enter 重试";
        }
        return valid() && placement!=null && pendingUntil==0 && (editor==null||editor.canSubmit());
    }
    private void cancelRequest(){
        requestId++;
        pendingUntil=0;
    }
    public void open(ChunkedBlockRegion region,BooleanSupplier keepExisting){
        if(!valid())return;
        this.keepExisting=keepExisting;
        keep=keepExisting.getAsBoolean();
        message="";
        Minecraft.getInstance().setScreen(new RoadMapScreen(this,region));
    }
    public void clear(ChunkedBlockRegion region){
        cancelRequest();
        if(editor!=null)editor.close();
        editor=null;
        invalidate(region);
    }
    void invalidate(ChunkedBlockRegion region){
        placement=null;
        draft=Map.of();
        conflicts=List.of();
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
    private static Predicate<BlockPos> allowed(MaskContext context){
        var mask=MaskManager.getDestMask();
        return pos->AxiomMaskCompat.test(mask,context,pos.getX(),pos.getY(),pos.getZ());
    }
    public Preview calculate(Design snapshot){
        return new RoadScan(level,this,snapshot).calculate(autoSurvey);
    }
    public void preview(Preview preview,ChunkedBlockRegion region){
        if(!valid())throw new IllegalStateException("世界已切换，请重新打开地图");
        applyPreview(preview,region);
        editor=new RoadPreviewEditor(this,region);
    }
    void applyPreview(Preview preview,ChunkedBlockRegion region){
        placement=null;
        Plan plan=preview.plan();
        conflicts=plan.issues();
        draft=Map.of();
        var blocks=RoadTemplate.resolve(plan,preview.measured(),templates);
        var air=net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for(var pos:preview.openings().keySet())blocks.putIfAbsent(pos,air);
        if(!conflicts.isEmpty()){
            draft=blocks;
            render(region);
            message="仅可调整 · "+conflicts.size()+" 处冲突 · "+conflicts.getFirst().reason();
            return;
        }
        placement=RoadPlacement.preview(level,blocks,keep,allowed(new MaskContext(level)),preview.openings());
        render(region);
        int detected=preview.measured().roads().size()-design.roads().size();
        message="预览 "+blocks.size()+" 格"+(detected>0?" · 识别既有路 "+detected+" 条":"")
            +(preview.localOnly()?" · 仅勘测已加载区块":"")
            +(preview.openings().isEmpty()?"":" · 清理路侧 "+preview.openings().size()+" 格")
            +(placement.needsRemoteRead(level)?" · 施工时远程核对":"")+"，Enter 施工";
    }
    public void render(ChunkedBlockRegion region){
        region.clear();
        var blocks=placement==null?draft:placement.targets();
        if(valid())blocks.forEach((pos,state)->region.addBlockWithoutDirty(pos.getX(),pos.getY(),pos.getZ(),state));
        region.dirtyAll();
    }
    List<Issue> conflicts(){return conflicts;}
    private void verifyKeepSetting(){
        if(keep!=keepExisting.getAsBoolean())
            throw new IllegalStateException("保留已有内容设置已变化，请重新预览");
    }
    public void paste(ChunkedBlockRegion region){
        try{
            if(!ready()){
                if(pendingUntil==0&&editor==null)message="请重新生成公路预览";
                return;
            }
            verifyKeepSetting();
            if(placement.needsRemoteRead(level)){
                requestRemote(region);
                return;
            }
            var mask=allowed(new MaskContext(level));
            for(var pos:placement.targets().keySet())placement.needsChange(pos,level.getBlockState(pos),keep,mask);
            render(region);
            RegionHelper.pushBlockRegionChange(region,null,"公路路网 · "+placement.targets().size()+" 格",
                keep?HistoryEntry.MODIFIER_KEEP_EXISTING:0,null);
            message="公路路网已提交至 Axiom";
            clear(region);
        }catch(RuntimeException ex){cancelRequest();message=ex.getMessage();}
    }

    // Read every affected section in one Axiom request. A missing response must
    // never produce a partial history entry for just the nearby portion.
    private void requestRemote(ChunkedBlockRegion region){
        if(!ClientEvents.serverSupportsProtocol(SupportedProtocol.REQUEST_CHUNK))
            throw new IllegalStateException("当前服务端未开放 Axiom 远程区块读取");
        var sections=placement.sections();
        int ticket=++requestId;
        pendingUntil=System.nanoTime()+60_000_000_000L;
        message="正在核对 "+sections.size()+" 个区块段…";
        Dispatcher.requestChunkData(LongSet.of(),sections,true,(entities,states)->{
            if(ticket!=requestId||!valid())return;
            cancelRequest();
            try{
                verifyKeepSetting();
                submitRemote(region,entities,states);
            }catch(RuntimeException ex){
                message=Objects.toString(ex.getMessage(),"远处道路核对失败，可按 Enter 重试");
            }
        });
    }

    private void submitRemote(ChunkedBlockRegion region,Long2ObjectMap<CompressedBlockEntity> entities,
                              Long2ObjectMap<PalettedContainer<BlockState>> states){
        var mask=allowed(new MaskContext(new AsyncChunkProvider(level){
            @Override public PalettedContainer<BlockState> getSection(int x,int y,int z){
                long key=BlockPos.asLong(x,y,z);
                if(states.containsKey(key))return states.get(key);
                return super.getSection(x,y,z);
            }
            @Override public BlockState getBlockState(BlockPos pos){
                if(states.containsKey(BlockPos.asLong(pos.getX()>>4,pos.getY()>>4,pos.getZ()>>4)))
                    return RoadPlacement.read(states,pos);
                return super.getBlockState(pos);
            }
        }));
        BlockBuffer forwards=new BlockBuffer();
        BlockBuffer backwards=new BlockBuffer();
        int count=0;
        for(var entry:placement.targets().entrySet()){
            BlockPos pos=entry.getKey();
            BlockState old=RoadPlacement.read(states,pos);
            if(!placement.needsChange(pos,old,keep,mask))continue;
            int x=pos.getX(),y=pos.getY(),z=pos.getZ();
            forwards.set(x,y,z,entry.getValue());
            backwards.set(x,y,z,old);
            if(old.hasBlockEntity()){
                var data=entities.get(pos.asLong());
                if(data==null)throw new IllegalStateException("无法保存方块实体以供撤销 "+pos.toShortString());
                backwards.putBlockEntity(x,y,z,data);
            }
            count++;
        }
        if(count>0){
            Dispatcher.push(new HistoryEntry<>(forwards,backwards,region.getCenter(),"公路路网 · "+count+" 格",0));
            message="已提交 "+count+" 格至 Axiom";
        }else message="现场与预览一致，无需铺设";
        clear(region);
    }
}
