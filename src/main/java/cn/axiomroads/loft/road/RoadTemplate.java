package cn.axiomroads.loft.road;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import static cn.axiomroads.loft.road.RoadProject.*;

/** Capture a repeating road section. A source slice is selected by distance, not by block count. */
public final class RoadTemplate {
    public final Profile profile;
    private final int min,base,period;
    private final Map<Long,List<Map.Entry<BlockPos,BlockState>>> slices=new HashMap<>();
    private final Set<Long> wallLayers=new HashSet<>();
    private final Roadside roadside;
    private RoadTemplate reflected;
    public final Map<BlockPos,BlockState> source;

    public RoadTemplate(Map<BlockPos,BlockState> data,int width,int depth){
        source=Map.copyOf(data);
        if(depth<1||width<2||(long)depth*width>2_000_000)throw new IllegalArgumentException("模板尺寸无效");
        period=depth;
        var rows=new TreeMap<Integer,Set<Integer>>();
        for(var entry:data.entrySet()){
            BlockPos p=entry.getKey();
            if(code(entry.getValue(),true)>=0)
                rows.computeIfAbsent(p.getY(),ignored->new TreeSet<>()).add(p.getX());
        }
        base=rows.keySet().stream().max(Comparator.<Integer>comparingInt(y->rows.get(y).size())
            .thenComparingInt(y->y)).orElseThrow(()->new IllegalArgumentException("请沿 Z 轴复制 KRoads 道路或羊毛模板"));
        var row=rows.get(base);
        min=Collections.min(row);
        int end=Collections.max(row);
        if(end==min)throw new IllegalArgumentException("模板需要至少两格宽的路面");
        boolean concrete=false;
        List<Stripe> lines=new ArrayList<>();
        for(int x=min;x<=end;x++){
            var pattern=new ArrayList<Integer>();
            for(int z=0;z<depth;z++){
                var state=data.get(new BlockPos(x,base,z));
                int value=code(state,true);
                if(state!=null&&id(state).startsWith("k_roads:c"))concrete=true;
                pattern.add(stripeCode(value));
            }
            if(pattern.stream().anyMatch(v->v!=0))lines.add(new Stripe(x-(min+end)*.5,pattern));
        }
        profile=new Profile(end-min+1,min,width-end-1,concrete,lines);
        roadside=new Roadside(min,end,base,period);
        var counts=new HashMap<Long,Integer>();
        for(var entry:source.entrySet()){
            BlockPos p=entry.getKey();
            if(roadside.capture(p,entry.getValue(),source))continue;
            if(p.getY()>base&&(p.getX()<min||p.getX()>end)&&!entry.getValue().is(Blocks.STRUCTURE_VOID))
                counts.merge(key(p.getX(),p.getY()),1,Integer::sum);
            slices.computeIfAbsent(key(p.getX(),p.getZ()),ignored->new ArrayList<>()).add(entry);
        }
        // A parapet repeats along the full template. Do not repeat isolated
        // equipment or bridge a pedestrian opening when rebuilding a verge.
        counts.forEach((layer,count)->{if(count==period)wallLayers.add(layer);});
    }
    int depth(){return period;}
    // Reflect the whole slice before capturing fixtures so that an off-centre
    // lamp head still points at its own pole. Only the source is serialized.
    private RoadTemplate mirrored(){
        if(reflected!=null)return reflected;
        int width=profile.left()+profile.width()+profile.right();
        var blocks=new HashMap<BlockPos,BlockState>();
        source.forEach((pos,state)->{
            var target=new BlockPos(width-1-pos.getX(),pos.getY(),pos.getZ());
            var other=state.mirror(Mirror.FRONT_BACK);
            var facing=BlockStateProperties.HORIZONTAL_FACING;
            if(state.hasProperty(facing)&&other.hasProperty(facing))
                other=other.setValue(facing,Mirror.FRONT_BACK.mirror(state.getValue(facing)));
            blocks.put(target,other);
        });
        reflected=new RoadTemplate(blocks,width,period);
        return reflected;
    }
    static int stripeCode(int code){
        return switch(code){
            case 101,106,125 -> 125;
            case 102,109,126 -> 126;
            case 112,116 -> 112;
            case 113,117 -> 113;
            default -> 0;
        };
    }
    static String id(BlockState state){return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();}
    static int code(BlockState state,boolean wool){
        if(state==null||state.isAir())return -1;
        if(wool){
            if(state.is(Blocks.BLACK_WOOL))return 0;
            if(state.is(Blocks.WHITE_WOOL))return 125;
            if(state.is(Blocks.YELLOW_WOOL))return 126;
            if(state.is(Blocks.ORANGE_WOOL))return 113;
        }
        String name=id(state);
        if(!name.startsWith("k_roads:")||name.length()<13||name.charAt(10)!='_')return -1;
        try{return Integer.parseInt(name.substring(11));}
        catch(NumberFormatException ex){return -1;}
    }
    public static BlockState tile(boolean concrete,boolean half,int code,int rotation){
        // The SS43 CH106 and CH126 models are half-height but collide as full cubes.
        if(half&&(code==106||code==126))concrete=false;
        if(concrete){
            if(code==106)rotation+=2;
            if(code==122)code=134;
        }
        String name=(concrete?"c":"a")+(half?"h_":"f_")+(code==0?"00":code);
        var id=ResourceLocation.fromNamespaceAndPath("k_roads",name);
        if(!BuiltInRegistries.BLOCK.containsKey(id))throw new IllegalStateException("缺少道路方块 "+id);
        var state=BuiltInRegistries.BLOCK.get(id).defaultBlockState();
        if(state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
            state=state.setValue(BlockStateProperties.HORIZONTAL_FACING,
                Rotation.values()[Math.floorMod(rotation,4)].rotate(net.minecraft.core.Direction.NORTH));
        return state;
    }

    void decorate(Block b,Map<BlockPos,BlockState> output,boolean crossing,Profile current){
        double lateral=b.walk()?b.lateral()+Math.signum(b.lateral())*(profile.half()-current.half()):
            b.lateral()*profile.width()/current.width();
        int x=min+(int)Math.floor(lateral+profile.half());
        int z=Math.floorMod(Math.round(b.along()),period);
        List<Map.Entry<BlockPos,BlockState>> column=slices.getOrDefault(key(x,z),List.of());
        for(var part:column){
            int y=part.getKey().getY()-base;
            var state=part.getValue();
            if(y>0&&crossing)continue;
            if(y>0&&b.modified()&&(!b.throughVerge()||!wallLayers.contains(key(x,part.getKey().getY()))))continue;
            if(y==0&&(!b.walk()&&code(state,true)>=0||crossing))continue;
            if(b.modified()&&!b.walk()&&y>=0)continue;
            if(state.is(Blocks.STRUCTURE_VOID))state=Blocks.AIR.defaultBlockState();
            if(y<0&&code(state,true)>=0)state=tile(profile.concrete(),false,0,0);
            output.put(new BlockPos(b.x(),b.y()+y,b.z()),state.rotate(Rotation.values()[b.rotation()]));
        }
    }

    public static Map<BlockPos,BlockState> resolve(Plan plan,Design design,Map<Integer,RoadTemplate> templates){
        var routes=new HashMap<Integer,Route>();
        var sections=new HashMap<Integer,RoadTemplate>();
        for(Route r:design.roads()){
            routes.put(r.id(),r);
            var section=templates.get(r.template());
            if(section!=null)sections.put(r.id(),r.mirrored()?section.mirrored():section);
        }
        var states=new LinkedHashMap<BlockPos,BlockState>();
        var verges=new HashMap<Integer,Map<Long,Block>>();
        var crossings=new HashSet<Long>();
        for(Block b:plan.blocks())if(b.material()==105){
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)crossings.add(key(b.x()+dx,b.z()+dz));
        }
        for(Block b:plan.blocks()){
            Route r=routes.get(b.road());
            var pos=new BlockPos(b.x(),b.y(),b.z());
            var template=sections.get(r.id());
            boolean crossing=b.walk()&&crossings.contains(key(b.x(),b.z()));
            if(b.walk()){
                var slab=Blocks.SMOOTH_STONE_SLAB.defaultBlockState();
                states.put(pos,b.half()?slab:Blocks.SMOOTH_STONE.defaultBlockState());
                if(!crossing&&template==null&&!r.existing()){
                    if(b.half())states.put(pos,Blocks.SMOOTH_STONE.defaultBlockState());
                    else states.put(pos.above(),slab);
                }
            }else{
                states.put(pos,tile(r.profile().concrete(),b.half(),b.material(),b.rotation()));
            }
            if(template!=null){
                template.decorate(b,states,crossing,r.profile());
                if(b.walk()&&!b.modified()&&!crossing&&!template.roadside.isEmpty()){
                    verges.computeIfAbsent(b.road(),ignored->new HashMap<>()).put(pos.asLong(),b);
                }
            }
            if(states.size()>2_000_000)throw new IllegalArgumentException("超过 Axiom 放样容量，请分段施工");
        }
        for(var route:design.roads()){
            var verge=verges.get(route.id());
            if(verge!=null)sections.get(route.id()).roadside.place(new RoadAxis(route),verge,states);
        }
        Roadside.connectBars(states);
        if(states.size()>2_000_000)throw new IllegalArgumentException("超过 Axiom 放样容量，请分段施工");
        return states;
    }
}
