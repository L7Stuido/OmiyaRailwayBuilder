package cn.axiomroads.loft.rail;

import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Sparse template: states, rail offsets and local strut edges, never arbitrary BE NBT. */
public record RailTemplate(String name,List<RailRequest.Seed> seeds,int width,int depth,List<Strut> struts,Map<BlockPos,CompoundTag> pawData,int height,double pivot,Double referenceRailY) {
    public RailTemplate(String name,List<RailRequest.Seed> seeds,int width,int depth,List<Strut> struts,Map<BlockPos,CompoundTag> pawData,int height,double pivot){
        this(name,seeds,width,depth,struts,pawData,height,pivot,null);
    }
    public RailTemplate(String name,List<RailRequest.Seed> seeds,int width,int depth,List<Strut> struts,Map<BlockPos,CompoundTag> pawData,int height){
        this(name,seeds,width,depth,struts,pawData,height,(width-1)/2);
    }
    public RailTemplate(String name,List<RailRequest.Seed> seeds,int width,int depth,List<Strut> struts) {this(name,seeds,width,depth,struts,Map.of());}
    public RailTemplate(String name,List<RailRequest.Seed> seeds,int width,int depth,List<Strut> struts,Map<BlockPos,CompoundTag> pawData) {this(name,seeds,width,depth,struts,pawData,seeds.stream().mapToInt(RailRequest.Seed::y).max().orElse(0)+1);}
    public record Strut(BlockPos from,BlockPos to) {
        public Strut {
            from=from.immutable();to=to.immutable();
            require(!from.equals(to)&&from.distSqr(to)<=900,"pole strut 两端必须不同且距离不超过 30 格");
            if(from.compareTo(to)>0){var swap=from;from=to;to=swap;}
        }
    }
    public RailTemplate {
        require(Double.isFinite(pivot)&&pivot>=-1&&pivot<=width,"轨基基准轴超出模板");
        require(referenceRailY==null||Double.isFinite(referenceRailY)&&referenceRailY>=-1&&referenceRailY<=height,"参考轨面超出模板高度");
        require(name!=null&&name.length()<=128,"模板名称过长");
        seeds=List.copyOf(seeds);struts=List.copyOf(struts);
        require(!seeds.isEmpty(),"模板需要至少一个非空气方块");
        require(height>=1&&width>=1&&depth>=1,"模板尺寸必须为正整数");
        require(struts.size()<=128&&new HashSet<>(struts).size()==struts.size(),"pole strut 连接重复或超过 128 条");
        Map<BlockPos,RailRequest.Seed> positions=new HashMap<>();
        for(var s:seeds) {
            require(s.x()>=0&&s.x()<width&&s.z()>=0&&s.z()<depth&&s.y()>=0&&s.y()<height,"模板方块坐标超限");
            require(!s.state().isAir()&&positions.put(s.pos(),s)==null,"模板有空状态或重复坐标");
            require(Double.isFinite(s.offsetX())&&Math.abs(s.offsetX())<=1&&Double.isFinite(s.offsetY())&&Math.abs(s.offsetY())<=1,"轨道模板偏移必须在 ±1 格内");
        }
        Map<BlockPos,CompoundTag> configs=new LinkedHashMap<>();
        require(pawData.size()<=128,"P&W 腕臂参数最多 128 组");
        for(var entry:pawData.entrySet()) {
            require(positions.containsKey(entry.getKey())&&RailPWConfig.isCantilever(positions.get(entry.getKey()).state()),"P&W 参数没有对应腕臂方块");
            configs.put(entry.getKey(),RailPWConfig.sanitize(entry.getValue()));
        }
        pawData=Collections.unmodifiableMap(configs);
        Set<BlockPos> connected=new HashSet<>();
        for(var edge:struts)for(var p:List.of(edge.from,edge.to)) {
            require(positions.containsKey(p)&&isStrut(positions.get(p).state().getBlock()),"pole strut 的两端锚点必须完整包含在模板内");
            connected.add(p);
        }
        for(var s:seeds)if(isStrut(s.state().getBlock()))require(connected.contains(s.pos()),"pole strut 缺少连接数据，请连同两端锚点一起复制");
    }
    RailTemplate longitudinal(){
        Boolean alongX=null;
        for(var part:seeds){
            if(!(part.state().getBlock() instanceof ITrackBlock))continue;
            var state=part.state();
            if(!state.hasProperty(TrackBlock.SHAPE))continue;
            var shape=state.getValue(TrackBlock.SHAPE);
            require(shape==TrackShape.XO||shape==TrackShape.ZO,
                "请使用东西向或南北向直轨作为模板参考轨");
            boolean x=shape==TrackShape.XO;
            require(alongX==null||alongX==x,"模板参考轨的方向需一致");
            alongX=x;
        }
        if(!Boolean.TRUE.equals(alongX))return this;
        // Clockwise around Y: east becomes south, the longitudinal template axis.
        java.util.function.Function<BlockPos,BlockPos> rotate=at->new BlockPos(depth-1-at.getZ(),at.getY(),at.getX());
        var result=new ArrayList<RailRequest.Seed>();
        for(var part:seeds){
            var at=rotate.apply(part.pos());
            var state=RailPWConfig.isPW(part.state())?RailPW.rotate(part.state(),-Math.PI/2):part.state().rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
            if(part.state().getBlock() instanceof ITrackBlock && state.hasProperty(TrackBlock.SHAPE))
                state=state.setValue(TrackBlock.SHAPE,TrackShape.ZO);
            result.add(new RailRequest.Seed(at.getX(),at.getY(),at.getZ(),state,part.offsetX(),part.offsetY()));
        }
        var configs=new LinkedHashMap<BlockPos,CompoundTag>();pawData.forEach((pos,tag)->configs.put(rotate.apply(pos),tag));
        var edges=struts.stream().map(edge->new Strut(rotate.apply(edge.from()),rotate.apply(edge.to()))).toList();
        return new RailTemplate(name,result,depth,width,edges,configs,height,(depth-1)/2,referenceRailY);
    }
    RailTemplate overhead(){
        var normalized=longitudinal();
        var devices=normalized.seeds.stream().filter(part->!(part.state().getBlock() instanceof ITrackBlock)).toList();
        require(devices.stream().anyMatch(RailPortalSpan::contact),"模板缺少 CEE 接触网端子或 P&W 腕臂，请一并复制");
        // Multi-contact placement binds the first transverse rail and socket.
        var marker=normalized.seeds.stream().filter(s->s.state().getBlock() instanceof ITrackBlock)
            .min(Comparator.comparingDouble((RailRequest.Seed s)->s.x()+s.offsetX()).thenComparingDouble(s->s.y()+s.offsetY()));
        Double railY=marker.map(s->s.y()+s.offsetY()).orElse(referenceRailY);
        return new RailTemplate(name,devices,normalized.width,normalized.depth,normalized.struts,normalized.pawData,height,normalized.pivot,railY);
    }
    RailTemplate civil(){
        var bed=seeds.stream().filter(seed->{
            var state=seed.state();
            return !RailPWConfig.isPW(state)&&!RailStructures.isElectrical(state)&&!RailStructures.isPole(state)
                &&!isStrut(state.getBlock())&&!isStrutProxy(state.getBlock());
        }).toList();
        return new RailTemplate(name,bed,width,depth,List.of(),Map.of(),height,pivot);
    }
    boolean singleTrack(){
        return seeds.stream().filter(s->s.state().getBlock() instanceof ITrackBlock)
            .map(s->new BlockPos(s.x(),s.y(),0)).distinct().limit(2).count()==1;
    }
    RailTemplate onTrackAxis(){
        if(!singleTrack())return this;
        var rail=seeds.stream().filter(s->s.state().getBlock() instanceof ITrackBlock).findFirst().orElseThrow();
        double axis=rail.x()+rail.offsetX();
        return pivot==axis?this:new RailTemplate(name,seeds,width,depth,struts,pawData,height,axis,referenceRailY);
    }
    public static boolean isStrut(Block block) { return BuiltInRegistries.BLOCK.getKey(block).equals(ResourceLocation.parse("electroenergetics:concrete_pole_strut")); }
    public static boolean isStrutProxy(Block block) { return BuiltInRegistries.BLOCK.getKey(block).equals(ResourceLocation.parse("struts:girder_strut_structure")); }
    public void write(FriendlyByteBuf b) {
        b.writeUtf(name,128);b.writeVarInt(width);b.writeVarInt(depth);b.writeVarInt(height);b.writeDouble(pivot);
        b.writeBoolean(referenceRailY!=null);if(referenceRailY!=null)b.writeDouble(referenceRailY);
        b.writeVarInt(seeds.size());
        for(var s:seeds){b.writeVarInt(s.x());b.writeVarInt(s.y());b.writeVarInt(s.z());b.writeVarInt(Block.getId(s.state()));boolean offset=s.offsetX()!=0||s.offsetY()!=0;b.writeBoolean(offset);if(offset){b.writeDouble(s.offsetX());b.writeDouble(s.offsetY());}}
        b.writeVarInt(struts.size());for(var s:struts){writePos(b,s.from);writePos(b,s.to);}
        b.writeVarInt(pawData.size());for(var e:pawData.entrySet()){writePos(b,e.getKey());b.writeNbt(e.getValue());}
    }
    public static RailTemplate read(FriendlyByteBuf b) {
        String name=b.readUtf(128);int width=b.readVarInt(),depth=b.readVarInt(),height=b.readVarInt();double pivot=b.readDouble();
        Double railY=b.readBoolean()?b.readDouble():null;int count=b.readVarInt();
        require(width>=1&&height>=1&&depth>=1,"模板尺寸无效");
        require(count>=1&&count<=b.readableBytes()/5,"模板方块数量与数据长度不符");
        List<RailRequest.Seed> seeds=new ArrayList<>();
        for(int i=0;i<count;i++){int x=b.readVarInt(),y=b.readVarInt(),z=b.readVarInt();var state=Block.stateById(b.readVarInt());boolean offset=b.readBoolean();seeds.add(new RailRequest.Seed(x,y,z,state,offset?b.readDouble():0,offset?b.readDouble():0));}
        count=b.readVarInt();require(count>=0&&count<=128,"pole strut 连接数量超限");
        List<Strut> struts=new ArrayList<>();for(int i=0;i<count;i++)struts.add(new Strut(readPos(b),readPos(b)));
        count=b.readVarInt();require(count>=0&&count<=128,"P&W 腕臂参数数量超限");
        Map<BlockPos,CompoundTag> configs=new LinkedHashMap<>();
        for(int i=0;i<count;i++){var pos=readPos(b);var tag=b.readNbt();require(tag!=null&&configs.put(pos,tag)==null,"P&W 腕臂参数重复或缺失");}
        return new RailTemplate(name,seeds,width,depth,struts,configs,height,pivot,railY);
    }
    public CompoundTag save() {
        var t=new CompoundTag();t.putString("Name",name);t.putInt("Width",width);t.putInt("Depth",depth);t.putInt("Height",height);if(pivot!=(width-1)/2)t.putDouble("Pivot",pivot);
        if(referenceRailY!=null)t.putDouble("ReferenceRailY",referenceRailY);
        var list=new ListTag();
        for(var s:seeds){var v=new CompoundTag();v.putInt("X",s.x());v.putInt("Y",s.y());v.putInt("Z",s.z());v.put("State",NbtUtils.writeBlockState(s.state()));v.putDouble("OffsetX",s.offsetX());v.putDouble("OffsetY",s.offsetY());list.add(v);}
        t.put("Seeds",list);var edges=new ListTag();for(var s:struts){var v=new CompoundTag();v.putIntArray("FromXYZ",xyz(s.from));v.putIntArray("ToXYZ",xyz(s.to));edges.add(v);}t.put("Struts",edges);var configs=new ListTag();for(var e:pawData.entrySet()){var v=new CompoundTag();v.putIntArray("XYZ",xyz(e.getKey()));v.put("Settings",e.getValue().copy());configs.add(v);}t.put("PW",configs);return t;
    }
    public static RailTemplate load(CompoundTag t) {
        var list=t.getList("Seeds",10);
        List<RailRequest.Seed> seeds=new ArrayList<>();
        for(var entry:list){var v=(CompoundTag)entry;var id=ResourceLocation.tryParse(v.getCompound("State").getString("Name"));require(id!=null&&BuiltInRegistries.BLOCK.containsKey(id),"预设缺少方块模组："+v.getCompound("State").getString("Name"));seeds.add(new RailRequest.Seed(v.getInt("X"),v.getInt("Y"),v.getInt("Z"),NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),v.getCompound("State")),v.getDouble("OffsetX"),v.getDouble("OffsetY")));}
        var edges=t.getList("Struts",10);require(edges.size()<=128,"pole strut 连接数量超限");
        List<Strut> struts=new ArrayList<>();for(var entry:edges){var v=(CompoundTag)entry;struts.add(new Strut(loadPos(v,"FromXYZ","From"),loadPos(v,"ToXYZ","To")));}
        var data=t.getList("PW",10);require(data.size()<=128,"P&W 参数数量超限");Map<BlockPos,CompoundTag> configs=new LinkedHashMap<>();
        for(var value:data){var v=(CompoundTag)value;var pos=loadPos(v,"XYZ","Pos");require(configs.put(pos,v.getCompound("Settings"))==null,"P&W 参数重复");}
        return new RailTemplate(t.getString("Name"),seeds,t.getInt("Width"),t.getInt("Depth"),struts,configs,t.contains("Height")?t.getInt("Height"):seeds.stream().mapToInt(RailRequest.Seed::y).max().orElse(0)+1,t.contains("Pivot")?t.getDouble("Pivot"):(t.getInt("Width")-1)/2,t.contains("ReferenceRailY",Tag.TAG_ANY_NUMERIC)?t.getDouble("ReferenceRailY"):null);
    }
    private static int[] xyz(BlockPos p){return new int[]{p.getX(),p.getY(),p.getZ()};}
    private static BlockPos loadPos(CompoundTag t,String xyz,String legacy){if(!t.contains(xyz))return BlockPos.of(t.getLong(legacy));var a=t.getIntArray(xyz);require(a.length==3,"模板坐标数组格式错误");return new BlockPos(a[0],a[1],a[2]);}
    private static void writePos(FriendlyByteBuf b,BlockPos p){b.writeVarInt(p.getX());b.writeVarInt(p.getY());b.writeVarInt(p.getZ());}
    private static BlockPos readPos(FriendlyByteBuf b){return new BlockPos(b.readVarInt(),b.readVarInt(),b.readVarInt());}
}
