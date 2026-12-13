package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.road.*;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.*;
import java.nio.file.Files;
import java.util.*;
import static cn.axiomroads.loft.road.RoadProject.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RoadGameTests {
    private static Route road(int id,V center,Profile profile,V a,V b){
        return new Route(id,List.of(a.add(center),b.add(center)),profile,Flow.BOTH,false,false,false,0);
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
