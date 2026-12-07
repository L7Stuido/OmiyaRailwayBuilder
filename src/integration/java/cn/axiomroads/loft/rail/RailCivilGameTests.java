package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.*;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import java.util.*;
import java.nio.file.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailCivilGameTests {
    static RailTemplate earth() {
        var seeds=new ArrayList<RailRequest.Seed>();seeds.add(new RailRequest.Seed(8,7,0,AllBlocks.TRACK.getDefaultState()));
        for(int y=0;y<=6;y++)for(int x=8;x<=Math.min(16,11+(6-y));x++)seeds.add(new RailRequest.Seed(x,y,0,Blocks.BLUE_CONCRETE.defaultBlockState()));
        for(int y=7;y<=14;y++)for(int x=0;x<=5-(y-7)/2;x++)seeds.add(new RailRequest.Seed(x,y,0,Blocks.ORANGE_CONCRETE.defaultBlockState()));
        return new RailTemplate("East fill west cut",seeds,17,1,List.of());
    }
    static RailTemplate pier() {
        var seeds=new ArrayList<RailRequest.Seed>();seeds.add(new RailRequest.Seed(3,6,1,AllBlocks.TRACK.getDefaultState()));
        for(int y=1;y<=4;y++)for(int x=2;x<=4;x++)seeds.add(new RailRequest.Seed(x,y,1,Blocks.POLISHED_ANDESITE.defaultBlockState()));
        return new RailTemplate("Pier",seeds,7,3,List.of());
    }
    static RailTemplate portal() {
        var seeds=new ArrayList<RailRequest.Seed>();seeds.add(new RailRequest.Seed(3,1,0,AllBlocks.TRACK.getDefaultState()));
        for(int z=0;z<3;z++)for(int y=1;y<=10;y++)for(int x=0;x<7;x++)if(x==0||x==6||y==10)seeds.add(new RailRequest.Seed(x,y,z,(x==0&&y==2&&z==0?Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH):Blocks.GOLD_BLOCK.defaultBlockState())));
        return new RailTemplate("Portal +Z inward",seeds,7,3,List.of());
    }
    static RailRequest request(GameTestHelper h,int offset,double length) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(14000+offset,170,5000)).getCenter());
        return new RailRequest(List.of(start,start.add(new V(0,0,length))),RailTerrainGameTests.template("Bed",false,false,false),null,16,0,false,false,0,0,false,true,false);
    }
    static RailTerrain.Config config(RailTemplate earth,RailTemplate portal,RailTemplate pier,int min,int max,int embed) {
        return new RailTerrain.Config(RailTerrainGameTests.template("Bridge",false,true,false),RailTerrainGameTests.template("Tunnel",true,false,false),8,earth,portal,pier,16,min,max,embed);
    }
    static RailTerrainSurface surface(RailPlan ref,int side,int height) {
        var result=new HashMap<Long,RailTerrainSurface.Column>();
        for(var p:RailTerrainSurface.probes(ref.path,-40,40,-40,40)) {
            int origin=(int)Math.floor(ref.path.at(0).y()),cx=(int)Math.floor(ref.path.at(0).x());
            int top=origin+(height==999?(p.x()<cx?-7:-5):height==998?((p.x()-cx)*side<0?4:-3):height);
            result.put(RailTerrainSurface.key(p.x(),p.z()),new RailTerrainSurface.Column(p.x(),p.z(),origin-40,origin+20,top));
        }
        return new RailTerrainSurface(result);
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void unlimitedDimensionsAndFullIntegerCoordinatesRoundTrip(GameTestHelper h) {
        var strut=net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse("electroenergetics:concrete_pole_strut")).defaultBlockState();
        var a=new BlockPos(300,4200,330);var b=a.east(4);
        var t=new RailTemplate("Wide tall deep",List.of(new RailRequest.Seed(150,70,0,AllBlocks.TRACK.getDefaultState()),new RailRequest.Seed(300,4200,330,strut),new RailRequest.Seed(304,4200,330,strut)),401,400,List.of(new RailTemplate.Strut(a,b)),Map.of(),5000);
        h.assertTrue(t.equals(RailTemplate.load(t.save())),"large NBT coordinates truncated");
        var buffer=new FriendlyByteBuf(Unpooled.buffer());try{t.write(buffer);h.assertTrue(t.equals(RailTemplate.read(buffer)),"large network coordinates truncated");}finally{buffer.release();}
        var low=new RailTemplate("Legacy",List.of(new RailRequest.Seed(0,0,0,strut),new RailRequest.Seed(4,0,0,strut)),5,1,List.of(new RailTemplate.Strut(BlockPos.ZERO,new BlockPos(4,0,0))));
        var old=low.save();var edge=old.getList("Struts",10).getCompound(0);edge.remove("FromXYZ");edge.remove("ToXYZ");edge.putLong("From",BlockPos.ZERO.asLong());edge.putLong("To",new BlockPos(4,0,0).asLong());
        h.assertTrue(low.equals(RailTemplate.load(old)),"legacy packed strut coordinates were not loaded");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void allPresetSlotsEditableAtomicAndMissingBlocksRejected(GameTestHelper h) throws Exception {
        var slots=new HashMap<String,RailTemplate>();for(var key:RailPresets.SLOTS)slots.put(key,earth());
        var settings=new net.minecraft.nbt.CompoundTag();settings.putInt("RailPierSpacing",32);var data=new RailPresets.Data(slots,settings);
        var dir=Files.createTempDirectory("acl-civil-preset-");
        try {
            RailPresets.save(dir,"复线土建",data);h.assertTrue(data.equals(RailPresets.load(dir,"复线土建")),"preset lost slots/settings");
            var file=RailPresets.file(dir,"复线土建");var text=Files.readString(file);Files.writeString(file,text.replace("RailPierSpacing: 32","RailPierSpacing: 48"));
            h.assertTrue(RailPresets.load(dir,"复线土建").settings().getInt("RailPierSpacing")==48,"text edit not read");
            RailPresets.save(dir,"复线土建",data);h.assertTrue(RailPresets.list(dir).equals(List.of("复线土建")),"preset replacement left duplicate files");
            Files.writeString(file,text.replace("minecraft:blue_concrete","missing:blue_concrete"));
            boolean rejected=false;try{RailPresets.load(dir,"复线土建");}catch(IllegalArgumentException e){rejected=e.getMessage().contains("缺少方块");}
            h.assertTrue(rejected,"missing mod silently became air");
            rejected=false;try{RailPresets.file(dir,"../escape");}catch(IllegalArgumentException e){rejected=true;}h.assertTrue(rejected,"preset escaped directory");
        }finally{try(var files=Files.list(dir)){for(var file:files.toList())Files.delete(file);}Files.delete(dir);}
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=160)
    public static void combinedEarthworksMirrorEachSideAndClipToTerrain(GameTestHelper h) {
        var req=request(h,0,32);var ref=new RailPlan(req);var origin=BlockPos.containing(RailPlan.vec(ref.path.at(0)));
        for(int side:new int[]{-1,1}) {
            var c=config(earth(),null,null,2,64,2);
            var selected=new RailTerrain.Selection(c,List.of(new RailTerrain.Segment(RailTerrain.Kind.CUT,0,32)),surface(ref,side,998));
            var plan=new RailPlan(req,selected);plan.validatePlacement();
            h.assertTrue(plan.blocks.get(origin.offset(2*side,-2,16)).is(Blocks.BLUE_CONCRETE),"fill half not mirrored to low side");
            h.assertTrue(plan.blocks.get(origin.offset(-4*side,2,16)).is(Blocks.ORANGE_CONCRETE),"cut half not mirrored to high side");
            h.assertTrue(plan.blocks.get(origin.offset(-1*side,3,16)).isAir(),"cut corridor was not excavated");
            h.assertTrue(plan.blocks.entrySet().stream().noneMatch(e->e.getValue().is(Blocks.BLUE_CONCRETE)&&e.getKey().getY()<origin.getY()-3),"fill extended below sampled surface");
            var b=new FriendlyByteBuf(Unpooled.buffer());try{var packet=new RailTerrainPackets.Result(8,UUID.randomUUID(),"ok",selected.segments(),selected.surface());RailTerrainPackets.Result.CODEC.encode(b,packet);h.assertTrue(packet.equals(RailTerrainPackets.Result.CODEC.decode(b)),"surface packet lost height data");}finally{b.release();}
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void earthworkShortUnitRepeatsDownToDeepGround(GameTestHelper h) {
        var req=request(h,200,24);var ref=new RailPlan(req);var c=config(earth(),null,null,2,64,2);
        var plan=new RailPlan(req,new RailTerrain.Selection(c,List.of(new RailTerrain.Segment(RailTerrain.Kind.FILL,0,24)),surface(ref,1,-14)));
        plan.validatePlacement();int y=(int)Math.floor(ref.path.at(0).y());
        h.assertTrue(plan.blocks.entrySet().stream().anyMatch(e->e.getValue().is(Blocks.BLUE_CONCRETE)&&e.getKey().getY()==y-14),"repeated fill did not reach deep ground");
        h.assertTrue(plan.blocks.entrySet().stream().noneMatch(e->e.getValue().is(Blocks.BLUE_CONCRETE)&&e.getKey().getY()<y-14),"fill continued below the surveyed ground");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void pierBottomLayerUnevenGroundEmbedAndHeightBounds(GameTestHelper h) {
        var req=request(h,400,48);var ref=new RailPlan(req);var origin=BlockPos.containing(RailPlan.vec(ref.path.at(0)));var sections=List.of(new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,0,48));var surface=surface(ref,1,999);
        var plan=new RailPlan(req,new RailTerrain.Selection(config(null,null,pier(),2,12,2),sections,surface));plan.validatePlacement();
        for(int z:new int[]{8,24,40})for(int dx:new int[]{-1,0,1}) {
            int ground=dx<0?-7:-5;var foot=origin.offset(dx,ground-1,z);
            h.assertTrue(plan.blocks.get(foot).is(Blocks.POLISHED_ANDESITE),"pier did not extend bottom layer into uneven ground");
            h.assertTrue(!plan.blocks.containsKey(foot.below()),"pier penetrated deeper than configured");
        }
        var skipped=new RailPlan(req,new RailTerrain.Selection(config(null,null,pier(),9,12,2),sections,surface));
        h.assertTrue(skipped.blocks.values().stream().noneMatch(s->s.is(Blocks.POLISHED_ANDESITE))&&skipped.notices.stream().anyMatch(s->s.contains("3 组")),"minimum height did not skip whole pier");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void tunnelPortalReversesBothPositionAndFacing(GameTestHelper h) {
        var req=request(h,600,48);var ref=new RailPlan(req);var origin=BlockPos.containing(RailPlan.vec(ref.path.at(0)));
        var plan=new RailPlan(req,new RailTerrain.Selection(config(null,portal(),null,2,64,2),List.of(new RailTerrain.Segment(RailTerrain.Kind.TUNNEL,0,48)),surface(ref,1,14)));plan.validatePlacement();
        h.assertTrue(plan.blocks.get(origin.offset(-3,2,0)).getValue(BlockStateProperties.HORIZONTAL_FACING)==Direction.NORTH,"entry portal orientation wrong");
        h.assertTrue(plan.blocks.get(origin.offset(3,2,48)).getValue(BlockStateProperties.HORIZONTAL_FACING)==Direction.SOUTH,"exit portal did not turn around");
        h.assertTrue(plan.blocks.get(origin.offset(0,4,0)).isAir(),"portal doorway was not opened");h.succeed();
    }
    @GameTest(template="empty",batch="civilQueued",timeoutTicks=1800)
    public static void surveyedEarthworksPortalPiersBuildUndoRedo(GameTestHelper h) {
        var req=request(h,1000,96);var ref=new RailPlan(req);var p=RailTemplateGameTests.prepare(h,ref,"ACL_Civil18");var origin=BlockPos.containing(RailPlan.vec(ref.path.at(0)));
        var c=config(earth(),portal(),pier(),2,24,2);
        for(int x=-12;x<=12;x++)for(int z=-2;z<=98;z++)for(int y=-30;y<=16;y++) {
            int top=z<24?-1:z<36?-3:z<64?-9:14;
            h.getLevel().setBlock(origin.offset(x,y,z),(y<=top?Blocks.STONE:Blocks.AIR).defaultBlockState(),2|16);
        }
        var overhead=origin.offset(2,24,29);var chest=origin.offset(-2,3,29);
        h.getLevel().setBlock(overhead,Blocks.DIAMOND_BLOCK.defaultBlockState(),2|16);
        h.getLevel().setBlock(chest,Blocks.CHEST.defaultBlockState(),2|16);
        ((net.minecraft.world.level.block.entity.ChestBlockEntity)h.getLevel().getBlockEntity(chest)).setItem(0,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND,3));
        RailTerrainQueue.survey(p,new RailTerrainPackets.Survey(1801,h.getLevel().dimension().location(),req,c),survey->{
            h.assertTrue(survey.token()!=null,"civil survey failed: "+survey.message());
            var selection=new RailTerrain.Selection(c,survey.segments(),survey.surface());var preview=new RailPlan(req,selection);preview.validatePlacement();
            h.assertTrue(selection.at(28.5)==RailTerrain.Kind.FILL&&preview.blocks.get(overhead).isAir()&&preview.blocks.get(chest).isAir(),"unknown fill segment or high overhead clearing not planned");
            var fill=preview.blocks.entrySet().stream().filter(e->e.getValue().is(Blocks.BLUE_CONCRETE)&&h.getLevel().getBlockState(e.getKey()).isAir()).findFirst().orElseThrow().getKey();
            var pier=preview.blocks.entrySet().stream().filter(e->e.getValue().is(Blocks.POLISHED_ANDESITE)&&e.getKey().getY()<origin.getY()-4).findFirst().orElseThrow().getKey();
            var doorway=origin.offset(0,4,64);
            h.runAfterDelay(1,()->RailTerrainQueue.build(p,new RailTerrainPackets.Build(1802,survey.token(),h.getLevel().dimension().location()),built->{
                h.assertTrue(built.success(),"civil construction failed: "+built.message());
                h.assertTrue(h.getLevel().getBlockState(fill).is(Blocks.BLUE_CONCRETE)&&h.getLevel().getBlockState(pier).is(Blocks.POLISHED_ANDESITE)&&h.getLevel().getBlockState(doorway).isAir(),"civil world differs from preview");
                h.assertTrue(h.getLevel().getBlockState(overhead).isAir()&&h.getLevel().getBlockState(chest).isAir(),"overhead world blocks were not cleared");
                h.runAfterDelay(30,()->RailConstructionQueue.submit(p,new RailPackets.Command(1803,1,h.getLevel().dimension().location(),null),undo->{
                    h.assertTrue(undo.success()&&h.getLevel().getBlockState(fill).isAir()&&h.getLevel().getBlockState(doorway).is(Blocks.STONE),"civil undo failed");
                    h.assertTrue(h.getLevel().getBlockState(overhead).is(Blocks.DIAMOND_BLOCK)&&h.getLevel().getBlockEntity(chest) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity restored&&restored.getItem(0).getCount()==3,"overhead or container contents were not restored");
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(p,new RailPackets.Command(1804,2,h.getLevel().dimension().location(),null),redo->{
                        h.assertTrue(redo.success()&&h.getLevel().getBlockState(pier).is(Blocks.POLISHED_ANDESITE)&&h.getLevel().getBlockState(doorway).isAir()&&h.getLevel().getBlockState(overhead).isAir()&&h.getLevel().getBlockState(chest).isAir(),"civil redo failed");h.runAfterDelay(100,h::succeed);
                    }));
                }));
            }));
        });
    }
}
