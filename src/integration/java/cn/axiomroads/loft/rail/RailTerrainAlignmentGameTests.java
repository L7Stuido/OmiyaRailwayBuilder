package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailTerrainAlignmentGameTests {
    static RailTemplate shifted(RailTemplate t,int x,int y,int extraWidth) {
        var seeds=t.seeds().stream().map(s->new RailRequest.Seed(s.x()+x,s.y()+y,s.z(),s.state(),s.offsetX(),s.offsetY())).toList();
        return new RailTemplate(t.name()+" shifted",seeds,t.width()+extraWidth,t.depth(),List.of(),Map.of(),t.height()+y);
    }
    static RailTerrain.Config shiftedConfig() {
        var c=RailTerrainGameTests.config();
        return new RailTerrain.Config(shifted(c.bridge(),3,7,4),shifted(c.tunnel(),2,4,5),c.clearance());
    }
    private static RailTemplate tracks(int count,double offsetX,double offsetY) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int i=0;i<count;i++)for(int z:new int[]{0,3})seeds.add(new RailRequest.Seed(2+4*i,2,z,AllBlocks.TRACK.getDefaultState(),offsetX,offsetY));
        return new RailTemplate("Markers",seeds,4*count+1,4,List.of());
    }
    private static RailTemplate changed(RailTemplate t,int index,int dx,int dy,double offsetY) {
        var seeds=new ArrayList<>(t.seeds());var s=seeds.get(index);
        seeds.set(index,new RailRequest.Seed(s.x()+dx,s.y()+dy,s.z(),s.state(),s.offsetX(),offsetY));
        return new RailTemplate(t.name(),seeds,t.width(),t.depth(),List.of(),Map.of(),t.height()+2);
    }
    private static void rejects(GameTestHelper h,RailTemplate base,RailTemplate other,String message) {
        boolean rejected=false;
        try {RailTerrain.alignment(base,other);}catch(IllegalArgumentException e){rejected=e.getMessage().contains(message);}
        h.assertTrue(rejected,"missing alignment feedback: "+message);
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void markersAlignAllLanesAndPreserveSavedClipboard(GameTestHelper h) {
        for(int lanes:new int[]{1,2,4}) {
            var base=tracks(lanes,.25,.375);var other=shifted(base,3,9,4);
            var shift=RailTerrain.alignment(base,other);
            h.assertTrue(shift.lateral()==-1&&shift.height()==-9,"wrong uniform track alignment");
            var reverse=RailTerrain.alignment(other,base);
            h.assertTrue(reverse.lateral()==1&&reverse.height()==9,"upward alignment lost sign");
            h.assertTrue(RailTemplate.load(other.save()).equals(other),"alignment changed saved bounds/offsets");
            var b=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try {var c=new RailTerrain.Config(other,other,8);c.write(b);h.assertTrue(c.equals(RailTerrain.Config.read(b)),"alignment changed packet template");}finally{b.release();}
        }
        var base=tracks(2,0,0);
        rejects(h,base,tracks(1,0,0),"股数");
        var singleSlice=new RailTemplate("Two lanes",base.seeds().stream().filter(s->s.z()==0).toList(),base.width(),4,List.of());
        rejects(h,singleSlice,changed(singleSlice,1,1,0,0),"线间距");
        rejects(h,singleSlice,changed(singleSlice,1,0,1,0),"相对高差");
        rejects(h,base,changed(base,1,0,0,.25),"同一轨道列");
        var otherTrack=net.minecraft.core.registries.BuiltInRegistries.BLOCK.stream().filter(b->b instanceof com.simibubi.create.content.trains.track.ITrackBlock&&b!=AllBlocks.TRACK.get()).findFirst().orElseThrow();
        var differentMaterial=new ArrayList<>(singleSlice.seeds());var first=differentMaterial.getFirst();
        differentMaterial.set(0,new RailRequest.Seed(first.x(),first.y(),first.z(),otherTrack.defaultBlockState()));
        rejects(h,singleSlice,new RailTemplate("Other material",differentMaterial,base.width(),4,List.of()),"材质");
        rejects(h,base,new RailTemplate("No marker",List.of(new RailRequest.Seed(0,0,0,Blocks.STONE.defaultBlockState())),1,1,List.of()),"直轨标记");
        h.succeed();
    }
    private static RailTemplate structure(boolean tunnel) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int z=0;z<4;z++)for(int x=0;x<9;x++)for(int y=0;y<2;y++)seeds.add(new RailRequest.Seed(x,y,z,Blocks.COBBLESTONE.defaultBlockState()));
        seeds.addAll(tracks(2,.25,.375).seeds());
        if(tunnel)for(int z=0;z<4;z++) {
            for(int x:new int[]{0,8})for(int y=2;y<=11;y++)seeds.add(new RailRequest.Seed(x,y,z,Blocks.STONE_BRICKS.defaultBlockState()));
            for(int x=1;x<8;x++)seeds.add(new RailRequest.Seed(x,11,z,Blocks.STONE_BRICKS.defaultBlockState()));
        }
        return new RailTemplate(tunnel?"Tunnel":"Bed",seeds,9,4,List.of());
    }
    private static Map<BlockPos,BlockState> solids(RailPlan p) {
        var result=new HashMap<BlockPos,BlockState>();p.blocks.forEach((pos,state)->{if(!state.isAir())result.put(pos,state);});return result;
    }
    @GameTest(template="empty",timeoutTicks=180)
    public static void shiftedStructuresKeepRailsAboveBedAcrossGradeAndTunnel(GameTestHelper h) {
        for(int grade:new int[]{-40,0,40,20}) {
            var start=RailPlan.point(h.absolutePos(new BlockPos(7000,150,2000)).getCenter());
            var controls=grade==20?List.of(start,start.add(new V(0,0,48)),start.add(new V(16,0,96))):List.of(start,start.add(new V(12,0,96)));
            var req=new RailRequest(controls,structure(false),null,16,0,false,true,grade,6,false,true,false);
            var c=new RailTerrain.Config(structure(false),structure(true),8);
            var shifted=new RailTerrain.Config(shifted(c.bridge(),3,7,4),shifted(c.tunnel(),2,4,5),8);
            double length=new cn.axiomroads.loft.core.RailPath(controls,true,grade).length();
            var sections=List.of(new RailTerrain.Segment(RailTerrain.Kind.BED,0,32),new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,32,64),new RailTerrain.Segment(RailTerrain.Kind.TUNNEL,64,length));
            var expected=new RailPlan(req,new RailTerrain.Selection(c,sections));
            var actual=new RailPlan(req,new RailTerrain.Selection(shifted,sections));actual.validatePlacement();
            if(!solids(expected).equals(solids(actual))) {
                var cells=new HashSet<>(expected.blocks.keySet());cells.addAll(actual.blocks.keySet());
                var expectedSolids=solids(expected);var actualSolids=solids(actual);
                System.out.println("ACL alignment geometry difference grade="+grade+" expected lift="+expected.trackLift+" actual lift="+actual.trackLift);
                cells.stream().filter(p->!Objects.equals(expectedSolids.get(p),actualSolids.get(p))).limit(24)
                    .forEach(p->System.out.println("ACL alignment cell "+p+": "+expected.blocks.get(p)+" -> "+actual.blocks.get(p)));
            }
            h.assertTrue(solids(expected).equals(solids(actual)),"shifted clipboard changed solid geometry at grade "+grade);
            h.assertTrue(actual.trackLift==expected.trackLift&&actual.trackLift<2,"shifted roof was treated as trackbed");
            h.assertTrue(actual.nodes.equals(expected.nodes),"template switch moved rail nodes");
            var hole=BlockPos.containing(RailPlan.vec(actual.path.offset(80,0,6)));
            h.assertTrue(actual.blocks.get(hole).isAir(),"shifted tunnel air volume missed track clearance");
            RailClearanceGameTests.assertClearance(h,actual);
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void fractionalRailHeightAndDeepFoundationUseSameDatum(GameTestHelper h) {
        var base=RailTerrainGameTests.template("Bed",false,false,false);
        var seeds=new ArrayList<RailRequest.Seed>();
        // Different rail micro-height requires an extra quarter-block translation.
        for(var s:base.seeds())seeds.add(new RailRequest.Seed(s.x(),s.y()+8,s.z(),s.state(),s.offsetX(),s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock?.25:0));
        for(int y=0;y<8;y++)seeds.add(new RailRequest.Seed(0,y,0,Blocks.BRICKS.defaultBlockState()));
        var bridge=new RailTemplate("Deep bridge",seeds,base.width(),base.depth(),List.of());
        h.assertTrue(RailTerrain.alignment(base,bridge).height()==-8.25,"micro-height ignored");
        var start=RailPlan.point(h.absolutePos(new BlockPos(7300,170,2000)).getCenter());
        var req=new RailRequest(List.of(start,start.add(new V(0,0,32))),base,null,16,0,false,false,0,0,false,true,false);
        var selection=new RailTerrain.Selection(new RailTerrain.Config(bridge,null,8),List.of(new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,0,32)));
        var plan=new RailPlan(req,selection);plan.validatePlacement();
        var foot=BlockPos.containing(RailPlan.vec(plan.path.offset(0,-3,-8.25)));
        h.assertTrue(plan.blocks.get(foot).is(Blocks.BRICKS),"foundation below reference bottom was cropped");
        h.assertTrue(plan.trackLift<1,"deep bridge changed reference rail height");
        h.assertTrue(RailFootprint.bounds(plan).bottom()<=-8,"footprint omitted translated foundation");
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void terrainSurveyIncludesTranslatedOuterColumns(GameTestHelper h) {
        var req=RailTerrainGameTests.request(h,1400);var plan=new RailPlan(req);var c=shiftedConfig();
        var scan=new RailTerrain.Scan(req,plan,c);
        h.assertTrue(scan.left==-6&&scan.right==6,"survey used unaligned clipboard center: "+scan.left+","+scan.right);
        var position=BlockPos.containing(RailPlan.vec(plan.path.offset(10,-6,3)));
        h.getLevel().setBlock(position,Blocks.CHEST.defaultBlockState(),2|16);
        while(!scan.done())scan.read(h.getLevel());
        h.assertTrue(scan.kinds.contains(RailTerrain.Kind.UNKNOWN)&&scan.selection().segments().stream().noneMatch(s->s.kind()==RailTerrain.Kind.UNKNOWN),"shifted outer-column special block missed or failed to inherit neighbours");
        h.succeed();
    }
}
