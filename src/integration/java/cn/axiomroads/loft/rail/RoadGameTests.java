package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.road.*;
import cn.axiomroads.loft.core.RailPath.V;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.neoforged.neoforge.gametest.*;
import java.nio.file.Files;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RoadGameTests {
    @GameTest(template="empty",timeoutTicks=500,batch="roads65")
    public static void autoSurveyRoadAndOpenVerge(GameTestHelper h){
        var world=h.getLevel();
        var origin=h.absolutePos(new BlockPos(6300,121,7400));
        var center=new V(origin.getX()+.5,origin.getY(),origin.getZ()+.5);
        var main=road(1,center,Profile.standard(11,2,false),new V(-80,0,0),new V(80,0,0));
        var previous=new Design(List.of(main),Map.of(),false,true,5);
        var old=RoadTemplate.resolve(RoadPlanner.plan(previous),previous,Map.of());
        var near=origin.offset(0,0,6);
        var far=near.east(38);
        var bar=Blocks.IRON_BARS.defaultBlockState();
        old.put(near,bar);
        old.put(far,bar);
        var registry=BuiltInRegistries.BLOCK;
        var pole=registry.get(ResourceLocation.parse("yuushya:utility_pole"));
        var lamp=registry.get(ResourceLocation.parse("yuushya:road_light"));
        var head=origin.offset(0,6,-5);
        if(lamp!=Blocks.AIR){
            for(int y=0;y<6;y++)old.put(origin.offset(0,y,-6),pole.defaultBlockState());
            old.put(head,lamp.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH));
        }
        old.forEach((pos,state)->world.setBlock(pos,state,2));
        var branch=road(1,center,Profile.standard(9,2,false),new V(0,0,-52),new V(0,0,52));
        var draft=new Design(List.of(branch),Map.of(),false,true,5);
        var measured=RoadDiscovery.discover(draft,world::getBlockState);
        h.assertTrue(measured.roads().size()==2,"old road count "+measured.roads().size());
        var found=measured.roads().getLast();
        h.assertTrue(found.existing()&&found.profile().width()==11&&found.profile().left()==2&&found.profile().right()==2,"profile "+found.profile());
        h.assertTrue(found.profile().stripes().size()==3,"lost markings "+found.profile());
        var plan=RoadPlanner.plan(measured);
        h.assertTrue(plan.issues().isEmpty()&&plan.nodes().size()==1&&plan.nodes().getFirst().arms().size()==4,"crossing "+plan.nodes()+plan.issues());
        h.assertTrue(plan.nodes().getFirst().center().distance(center)<.01,"shifted crossing "+plan.nodes());
        h.assertTrue(RoadDiscovery.discover(measured,world::getBlockState)==measured,"detected same road twice");
        var clear=Roadside.openings(measured,plan,world::getBlockState);
        h.assertTrue(clear.containsKey(near)&&!clear.containsKey(far),"verge "+clear);
        if(lamp!=Blocks.AIR)h.assertTrue(clear.containsKey(head)&&clear.containsKey(origin.offset(0,0,-6)),"lamp detached");
        var changes=RoadTemplate.resolve(plan,measured,Map.of());
        clear.keySet().forEach(pos->changes.putIfAbsent(pos,Blocks.AIR.defaultBlockState()));
        h.assertTrue(changes.keySet().stream().noneMatch(pos->Math.abs(pos.getX()-origin.getX())>22),"replaced distant road");
        changes.forEach((pos,state)->world.setBlock(pos,state,2));
        h.assertTrue(world.getBlockState(near).isAir()&&world.getBlockState(far)==bar,"wrong opening");
        h.assertTrue(world.getBlockState(origin.below())==RoadTemplate.tile(false,false,0,0),"old centre stripe");
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=500,batch="roads65")
    public static void autoSurveyAnglesAndLayers(GameTestHelper h){
        var center=new V(-310.5,76.5,-144.5);
        for(int angle:new int[]{0,30,45,90,120}){
            double radians=Math.toRadians(angle);
            V dir=new V(Math.cos(radians),0,Math.sin(radians));
            V across=new V(-dir.z(),0,dir.x());
            var main=road(1,center,Profile.standard(11,0,true),dir.mul(-90),dir.mul(90));
            var original=new Design(List.of(main),Map.of(),false,true,5);
            var old=RoadTemplate.resolve(RoadPlanner.plan(original),original,Map.of());
            java.util.function.Function<BlockPos,BlockState> read=pos->old.getOrDefault(pos,Blocks.AIR.defaultBlockState());
            h.assertTrue(RoadDiscovery.discover(original,read)==original,"self detection "+angle);
            for(int dy:new int[]{0,3,7}){
                var branch=road(1,center.add(new V(0,dy,0)),Profile.standard(7,0,false),across.mul(-55),across.mul(dy==0?-5:55));
                var draft=new Design(List.of(branch),Map.of(),false,true,5);
                var withOld=RoadDiscovery.discover(draft,read);
                var plan=RoadPlanner.plan(withOld);
                h.assertTrue(plan.nodes().size()==1,"missing or duplicate node "+angle+" "+dy+" "+plan.nodes());
                var node=plan.nodes().getFirst();
                h.assertTrue(node.kind()==(dy==0?Join.CROSS:Join.OVERPASS)&&node.arms().size()==(dy==0?3:4),"wrong join "+node);
                h.assertTrue((dy==3)==!plan.issues().isEmpty(),"clearance "+angle+plan.issues());
                h.assertTrue(node.center().distance(center)<1.25&&withOld.roads().getLast().profile().concrete(),"axis "+angle+" "+node+withOld.roads().getLast().profile());
                if(dy==7)h.assertTrue(plan.blocks().stream().noneMatch(b->b.road()!=1),"bridge changed lower road");
            }
        }
        var main=road(1,center,Profile.standard(11,0,false),new V(-86,0,0),new V(86,0,0));
        var previous=new Design(List.of(main),Map.of(),false,true,5);
        var old=RoadTemplate.resolve(RoadPlanner.plan(previous),previous,Map.of());
        var ramp=road(1,center,Profile.standard(5,0,false),new V(-60,-2,24),new V(0,0,6)).options(Flow.FORWARD,false,false);
        var merged=RoadDiscovery.discover(new Design(List.of(ramp),Map.of(),false,true,5),pos->old.getOrDefault(pos,Blocks.AIR.defaultBlockState()));
        var mergePlan=RoadPlanner.plan(merged);
        h.assertTrue(mergePlan.nodes().size()==1&&mergePlan.nodes().getFirst().kind()==Join.MERGE&&mergePlan.issues().isEmpty(),"merge "+mergePlan.nodes()+mergePlan.issues());
        var more=new HashMap<>(old);
        old.forEach((pos,state)->more.put(pos.south(58),state));
        var branch=road(1,center,Profile.standard(7,0,false),new V(0,0,-48),new V(0,0,110));
        var both=RoadDiscovery.discover(new Design(List.of(branch),Map.of(),false,true,5),pos->more.getOrDefault(pos,Blocks.AIR.defaultBlockState()));
        var bothPlan=RoadPlanner.plan(both);
        h.assertTrue(bothPlan.nodes().size()==2&&bothPlan.issues().isEmpty(),"two crossings "+bothPlan.nodes()+bothPlan.issues());
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=500,batch="roads59")
    public static void roadsideFixtures(GameTestHelper h) {
        var registry=BuiltInRegistries.BLOCK;
        var bars=registry.get(ResourceLocation.parse("create:andesite_bars"));
        var pole=registry.get(ResourceLocation.parse("yuushya:utility_pole"));
        var lamp=registry.get(ResourceLocation.parse("yuushya:road_light"));
        var facing=BlockStateProperties.HORIZONTAL_FACING;
        h.assertTrue(bars!=Blocks.AIR,"missing Create bars");
        boolean lights=lamp!=Blocks.AIR;
        var template=new HashMap<BlockPos,BlockState>();
        for(int z=0;z<12;z++){
            for(int x=0;x<27;x++){
                var surface=x<5||x>21?Blocks.SMOOTH_STONE.defaultBlockState():
                    RoadTemplate.tile(false,false,x==13?113:x==5||x==21?125:0,0);
                template.put(new BlockPos(x,0,z),surface);
            }
            for(int x:new int[]{4,22}){
                if(z!=11||!lights){
                    template.put(new BlockPos(x,1,z),bars.defaultBlockState());
                    continue;
                }
                for(int y=1;y<=8;y++)template.put(new BlockPos(x,y,z),pole.defaultBlockState());
                Direction support=x==4?Direction.WEST:Direction.EAST;
                template.put(new BlockPos(x,9,z).relative(support.getOpposite()),lamp.defaultBlockState().setValue(facing,support));
            }
        }
        var section=new RoadTemplate(template,27,12);
        var world=h.getLevel();
        var origin=h.absolutePos(new BlockPos(6200,128,8800));
        for(int i=0;i<9;i++){
            V start=new V(origin.getX()+i*220+.5,origin.getY(),origin.getZ()+.5);
            double angle=i*Math.PI/4;
            V end=start.add(new V(Math.cos(angle)*96,0,Math.sin(angle)*96));
            var points=i==8?List.of(start,start.add(new V(45,0,20)),end):List.of(start,end);
            var route=new Route(1,points,section.profile,Flow.BOTH,true,false,false,1);
            var design=new Design(List.of(route),Map.of(),false,true,5);
            var plan=RoadPlanner.plan(design);
            h.assertTrue(plan.issues().isEmpty(),plan.issues().toString());
            var result=RoadTemplate.resolve(plan,design,Map.of(1,section));
            int heads=0,rods=0,rails=0;
            var axis=new RoadAxis(route);
            for(var entry:result.entrySet()){
                var pos=entry.getKey();
                var state=entry.getValue();
                if(lights&&state.is(lamp)){
                    heads++;
                    var support=pos.relative(state.getValue(facing));
                    for(int n=1;n<=8;n++)
                        h.assertTrue(result.getOrDefault(support.below(n),Blocks.AIR.defaultBlockState()).is(pole),"detached lamp "+pos);
                    h.assertTrue(distance(axis,pos)<distance(axis,support),"outward lamp "+pos);
                }
                if(lights&&state.is(pole))rods++;
                if(!state.is(bars))continue;
                rails++;
                int links=0;
                for(Direction dir:Direction.Plane.HORIZONTAL){
                    boolean next=result.getOrDefault(pos.relative(dir),Blocks.AIR.defaultBlockState()).is(bars);
                    h.assertTrue(next==state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(dir)),"bar connection "+pos+" "+state);
                    if(next)links++;
                }
                h.assertTrue(links>0,"isolated bar "+pos);
            }
            int expected=lights?2*(int)((Math.round(axis.length())+1)/12):0;
            h.assertTrue(heads==expected&&rods==heads*8,"duplicate or missing lights "+i+" "+heads+"/"+expected+" rods="+rods);
            h.assertTrue(rails>=150,"missing rails "+rails);
            if(i==1||i==8){
                result.forEach((pos,state)->world.setBlock(pos,state,2));
                result.forEach((pos,state)->h.assertTrue(world.getBlockState(pos)==state,"world changed "+pos));
            }
        }
        h.succeed();
    }
    private static double distance(RoadAxis axis,BlockPos pos){
        return axis.nearest(new V(pos.getX()+.5,pos.getY(),pos.getZ()+.5)).distance();
    }
    @GameTest(template="empty",timeoutTicks=400,batch="roads61")
    public static void flipOneRoad(GameTestHelper h)throws Exception{
        var registry=BuiltInRegistries.BLOCK;
        var lamp=registry.get(ResourceLocation.parse("yuushya:road_light"));
        var pole=registry.get(ResourceLocation.parse("yuushya:utility_pole"));
        var facing=BlockStateProperties.HORIZONTAL_FACING;
        var data=new HashMap<BlockPos,BlockState>();
        for(int z=0;z<12;z++){
            for(int x=0;x<5;x++)data.put(new BlockPos(x,0,z),RoadTemplate.tile(false,false,x==1?125:0,0));
            data.put(new BlockPos(5,0,z),Blocks.SMOOTH_STONE.defaultBlockState());
        }
        if(lamp!=Blocks.AIR){
            for(int y=1;y<=6;y++)data.put(new BlockPos(5,y,3),pole.defaultBlockState());
            data.put(new BlockPos(4,7,3),lamp.defaultBlockState().setValue(facing,Direction.EAST));
        }
        var template=new RoadTemplate(data,6,12);
        var origin=h.absolutePos(new BlockPos(6820,130,8350));
        var center=new V(origin.getX()+.5,origin.getY(),origin.getZ()+.5);
        var normal=road(1,center,template.profile,new V(0,0,0),new V(0,0,32)).profile(template.profile,1);
        var flipped=road(2,center,template.profile,new V(20,0,0),new V(20,0,32)).profile(template.profile,1).flipTemplate();
        var design=new Design(List.of(normal,flipped),Map.of(),false,true,5);
        var file=Files.createTempFile("road-mirror",".nbt");
        try{
            RoadFile.save(file,"test",new RoadFile.Project(design,Map.of(1,template)));
            var project=RoadFile.load(file,"test");
            h.assertTrue(design.equals(project.design()),"lost template direction");
            var plan=RoadPlanner.plan(project.design());
            h.assertTrue(plan.issues().isEmpty(),plan.issues().toString());
            var blocks=RoadTemplate.resolve(plan,project.design(),project.templates());
            for(int side:new int[]{1,-1}){
                BlockPos base=origin.offset(side==1?0:20,-1,3);
                h.assertTrue(blocks.get(base.offset(side*3,0,0)).is(Blocks.SMOOTH_STONE),"wrong sidewalk");
                h.assertTrue(blocks.get(base.offset(-side,0,0))==RoadTemplate.tile(false,false,125,0),"wrong stripe");
                if(lamp==Blocks.AIR)continue;
                var head=blocks.get(base.offset(side*2,7,0));
                h.assertTrue(head.is(lamp)&&head.getValue(facing)==(side==1?Direction.EAST:Direction.WEST),"wrong lamp");
                h.assertTrue(blocks.get(base.offset(side*3,6,0)).is(pole),"wrong support");
            }
        }finally{Files.deleteIfExists(file);}
        h.succeed();
    }
    private static Route road(int id,V center,Profile profile,V a,V b){
        return new Route(id,List.of(a.add(center),b.add(center)),profile,Flow.BOTH,false,false,false,0);
    }
    @GameTest(template="empty",timeoutTicks=400,batch="roads62")
    public static void rampParapets(GameTestHelper h){
        var level=h.getLevel();
        var anchor=h.absolutePos(new BlockPos(6550,130,8450));
        V center=new V(anchor.getX()+.5,anchor.getY(),anchor.getZ()+.5);
        var data=new HashMap<BlockPos,BlockState>();
        for(int z=0;z<6;z++){
            for(int x=1;x<=5;x++)data.put(new BlockPos(x,0,z),RoadTemplate.tile(false,false,x==1||x==5?125:0,0));
            for(int x:new int[]{0,6}){
                data.put(new BlockPos(x,0,z),Blocks.SMOOTH_STONE.defaultBlockState());
                data.put(new BlockPos(x,1,z),Blocks.STONE_BRICKS.defaultBlockState());
            }
        }
        data.put(new BlockPos(6,2,2),Blocks.SEA_LANTERN.defaultBlockState());
        var template=new RoadTemplate(data,7,6);
        var main=road(1,center,template.profile,new V(-80,0,0),new V(80,0,0)).profile(Profile.standard(11,1,false),1);
        var branch=road(2,center,template.profile,new V(-60,-2,24),new V(0,0,6))
            .profile(template.profile,1).options(Flow.FORWARD,false,true);
        var design=new Design(List.of(main,branch),Map.of(),false,true,5);
        var plan=RoadPlanner.plan(design);
        h.assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        var blocks=RoadTemplate.resolve(plan,design,Map.of(1,template));
        blocks.forEach((pos,state)->level.setBlock(pos,state,2));
        int walls=0;
        for(var b:plan.blocks()){
            if(!b.modified())continue;
            var above=new BlockPos(b.x(),b.y()+1,b.z());
            boolean wall=level.getBlockState(above).is(Blocks.STONE_BRICKS);
            h.assertTrue(wall==b.walk(),"parapet mismatch "+above);
            if(wall)walls++;
            h.assertTrue(!blocks.containsKey(above.above()),"isolated fixture in ramp "+above);
        }
        h.assertTrue(walls>100,"missing ramp verges");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=400,batch="roads60")
    public static void slopedMerge(GameTestHelper h){
        var level=h.getLevel();
        var anchor=h.absolutePos(new BlockPos(6320,130,8450));
        V center=new V(anchor.getX()+.5,anchor.getY()+.5,anchor.getZ()+.5);
        double angle=Math.toRadians(-12);
        V along=new V(Math.cos(angle),0,Math.sin(angle));
        V outward=new V(-along.z(),0,along.x());
        var main=road(1,center,Profile.standard(17,1,false),along.mul(-80),along.mul(80));
        var ramp=road(2,center,Profile.standard(5,1,false),
            along.mul(-60).add(outward.mul(20)).add(new V(0,-2,0)),outward.mul(9))
            .options(Flow.FORWARD,false,true);
        var design=new Design(List.of(main,ramp),Map.of(),false,true,5);
        var plan=RoadPlanner.plan(design);
        h.assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        var blocks=RoadTemplate.resolve(plan,design,Map.of());
        blocks.forEach((pos,state)->level.setBlock(pos,state,2));
        var surface=new HashMap<BlockPos,Double>();
        for(var b:plan.blocks()){
            if(b.walk())continue;
            BlockPos pos=new BlockPos(b.x(),b.y(),b.z());
            var state=level.getBlockState(pos);
            double top=b.y()+state.getCollisionShape(level,pos).max(Direction.Axis.Y);
            h.assertTrue(top==b.top()*.5,"surface height "+pos);
            surface.put(new BlockPos(b.x(),0,b.z()),top);
        }
        for(int i=0;i<=20;i++)for(double d=7;d<=10;d+=.25){
            V p=center.sub(along.mul(i)).add(outward.mul(d));
            var pos=BlockPos.containing(p.x(),0,p.z());
            h.assertTrue(surface.containsKey(pos),"hole "+pos);
            for(var dir:Direction.Plane.HORIZONTAL){
                Double adjacent=surface.get(pos.relative(dir));
                if(adjacent!=null)h.assertTrue(Math.abs(surface.get(pos)-adjacent)<=.5,"step "+pos);
            }
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=400,batch="roads57")
    public static void roadNetwork(GameTestHelper h) throws Exception {
        var world=h.getLevel();
        var anchor=h.absolutePos(new BlockPos(5420,130,8730));
        V center=new V(anchor.getX()+.5,anchor.getY(),anchor.getZ()+.5);
        Map<BlockPos,BlockState> data=new HashMap<>();
        for(int x=0;x<15;x++){
            var state=x<2||x>12?Blocks.STONE.defaultBlockState():
                RoadTemplate.tile(false,false,x==7?113:x==2||x==12?125:0,0);
            data.put(new BlockPos(x,0,0),state);
        }
        var template=new RoadTemplate(data,15,1);
        h.assertTrue(template.profile.width()==11&&template.profile.stripes().size()==3,"template");
        var a=road(1,center,template.profile,new V(-64,0,0),new V(64,0,0)).profile(template.profile,1);
        var b=road(2,center,template.profile,new V(0,0,-54),new V(0,0,54));
        var settings=new Settings(Join.CROSS,4,24,20,4,true,Map.of(new ArmKey(2,1),Turn.WIDEN));
        var d=new Design(List.of(a,b),Map.of(new Key(1,2,0),settings),false,true,5);
        var file=Files.createTempFile("road-network",".nbt");
        try{
            RoadFile.save(file,"test",new RoadFile.Project(d,Map.of(1,template)));
            var project=RoadFile.load(file,"test");
            h.assertTrue(d.equals(project.design()),"lost layout or turns");
            var legacy=new Design(List.of(road(3,center,template.profile,new V(-64,0,0),new V(64,0,0)).profile(template.profile,1),
                road(5,center,template.profile,new V(0,0,-54),new V(0,0,54))),Map.of(new Key(3,5,0),
                new Settings(Join.CROSS,4,24,20,4,true,Map.of(new ArmKey(5,1),Turn.WIDEN))),false,true,5);
            RoadFile.save(file,"test",new RoadFile.Project(legacy,project.templates()));
            h.assertTrue(d.equals(RoadFile.load(file,"test").design()),"legacy route migration");
            var plan=RoadPlanner.plan(project.design());
            h.assertTrue(plan.issues().isEmpty(),plan.issues().toString());
            var blocks=RoadTemplate.resolve(plan,d,project.templates());
            blocks.forEach((pos,state)->world.setBlock(pos,state,2));
            for(var e:blocks.entrySet())h.assertTrue(world.getBlockState(e.getKey())==e.getValue(),"placement "+e.getKey());
            h.assertTrue(world.getBlockState(anchor.below())==RoadTemplate.tile(false,false,0,0),"centre");
            var measured=RoadSurvey.scan(world,a);
            h.assertTrue(measured.profile().width()==11,"existing width "+measured.profile().width());
            var patch=RoadPlanner.plan(new Design(List.of(measured,b),Map.of(),false,true,5));
            h.assertTrue(patch.blocks().stream().noneMatch(block->Math.abs(block.x()-anchor.getX())>28),"changed distant road");
        }finally{Files.deleteIfExists(file);}
        h.succeed();
    }
    private static void expectFailure(GameTestHelper h,String message,Runnable action){
        try{
            action.run();
        }catch(IllegalArgumentException|IllegalStateException ex){
            h.assertTrue(ex.getMessage().contains(message),ex.toString());
            return;
        }
        h.fail("expected "+message);
    }
    @GameTest(template="empty",timeoutTicks=400,batch="roads58")
    public static void outsideViewDistance(GameTestHelper h){
        var level=h.getLevel();
        var target=new BlockPos(848,-61,-1696);
        var center=new V(848.5,-60,-1695.5);
        var route=road(1,center,Profile.standard(5,0,false),new V(-19,0,0),new V(19,0,0));
        var design=new Design(List.of(route),Map.of(),false,true,5);
        var blocks=RoadTemplate.resolve(RoadPlanner.plan(design),design,Map.of());
        var preview=RoadPlacement.preview(level,blocks,false,pos->true);
        h.assertTrue(preview.targets().containsKey(target),"missing road at Y=-61");
        h.assertTrue(preview.expected().isEmpty()&&preview.needsRemoteRead(level),"preview loaded distant chunks");
        var keys=preview.sections();
        h.assertTrue(keys.size()>1&&keys.contains(BlockPos.asLong(53,-4,-106)),"wrong section coordinates");
        var sections=new Long2ObjectOpenHashMap<PalettedContainer<BlockState>>();
        expectFailure(h,"未返回",()->RoadPlacement.read(sections,target));
        sections.put(BlockPos.asLong(53,-4,-106),null);
        h.assertTrue(RoadPlacement.read(sections,target).isAir(),"explicit air section");
        for(long key:keys){
            var pos=BlockPos.of(key);
            var chunk=level.getChunk(pos.getX(),pos.getZ());
            sections.put(key,chunk.getSection(level.getSectionIndexFromSectionY(pos.getY())).getStates().copy());
        }
        var original=new HashMap<BlockPos,BlockState>();
        for(var pos:blocks.keySet()){
            BlockState before=RoadPlacement.read(sections,pos);
            h.assertTrue(before==level.getBlockState(pos),"section lookup "+pos);
            if(preview.needsChange(pos,before,false,p->true))original.put(pos,before);
        }
        var stone=Blocks.STONE.defaultBlockState();
        expectFailure(h,"保留已有方块",()->preview.needsChange(target,stone,true,p->true));
        expectFailure(h,"蒙版",()->preview.needsChange(target,stone,false,p->false));
        h.assertTrue(!preview.needsChange(target,blocks.get(target),true,p->false),"unchanged target");
        try{
            original.keySet().forEach(pos->level.setBlock(pos,blocks.get(pos),2));
            blocks.forEach((pos,state)->h.assertTrue(level.getBlockState(pos)==state,"placement "+pos));
            var local=RoadPlacement.preview(level,new HashMap<>(Map.of(target,stone)),false,p->true);
            h.assertTrue(!local.needsRemoteRead(level),"local road went remote");
            expectFailure(h,"预览后现场有变化",()->local.needsChange(target,Blocks.AIR.defaultBlockState(),false,p->true));
        }finally{
            original.forEach((pos,state)->level.setBlock(pos,state,2));
        }
        original.forEach((pos,state)->h.assertTrue(level.getBlockState(pos)==state,"restore "+pos));
        for(int y:new int[]{level.getMinBuildHeight()-1,level.getMaxBuildHeight()}){
            var outside=new BlockPos(848,y,-1696);
            expectFailure(h,"超出本维度 Y 范围",()->RoadPlacement.preview(level,Map.of(outside,stone),false,p->true));
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=400,batch="roads57")
    public static void rampAndHalf(GameTestHelper h){
        var level=h.getLevel();
        var anchor=h.absolutePos(new BlockPos(5650,130,8730));
        V center=new V(anchor.getX()+.5,anchor.getY(),anchor.getZ()+.5);
        var main=road(1,center,Profile.standard(11,0,false),new V(-72,0,0),new V(72,0,0));
        var ramp=road(2,center,Profile.standard(5,0,false),new V(-60,-2,24),new V(0,0,6)).options(Flow.FORWARD,false,false);
        var d=new Design(List.of(main,ramp),Map.of(),false,true,5);
        var plan=RoadPlanner.plan(d);
        h.assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        var blocks=RoadTemplate.resolve(plan,d,Map.of());
        blocks.forEach((pos,state)->level.setBlock(pos,state,2));
        int half=0;
        for(var block:plan.blocks()){
            var pos=new BlockPos(block.x(),block.y(),block.z());
            var state=level.getBlockState(pos);
            if(block.half())half++;
            double top=state.getCollisionShape(level,pos).max(net.minecraft.core.Direction.Axis.Y);
            h.assertTrue(top==(block.half()?.5:1),"collision "+state);
        }
        h.assertTrue(half>0,"no half tiles");
        for(int[] offset:new int[][]{{-10,11},{-10,10},{-6,10},{-6,9}}){
            var pos=anchor.offset(offset[0],-1,offset[1]);
            var state=level.getBlockState(pos);
            var expected=RoadTemplate.tile(false,false,106,offset[1]==11||offset[0]==-6&&offset[1]==10?1:3);
            h.assertTrue(state==expected,"ramp turn "+pos+" got "+state+" expected "+expected);
        }
        for(boolean concrete:new boolean[]{false,true})for(int code:new int[]{0,105,106,109,112,113,115,116,117,118,120,121,122,123,125,126,131,132})
            for(int angle=0;angle<4;angle++){
                var state=RoadTemplate.tile(concrete,true,code,angle);
                double top=state.getCollisionShape(level,anchor).max(net.minecraft.core.Direction.Axis.Y);
                h.assertTrue(top==.5,"half-block collision "+state);
            }
        h.succeed();
    }
}
