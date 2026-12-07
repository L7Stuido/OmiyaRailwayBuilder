package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.gametest.framework.*;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailSurveyCoverageGameTests {
    @GameTest(template="empty",timeoutTicks=600)
    public static void diagonalCivilRasterHasEverySurveyColumn(GameTestHelper h) {
        var base=RailTerrainGameTests.template("Bed",false,false,false);
        var config=RailCivilGameTests.config(RailCivilGameTests.earth(),null,null,2,64,2);
        for(int direction=0;direction<256;direction++) {
            double yaw=direction*Math.PI/128;
            var start=new V(-257.5,100.5,-631.5);
            var end=start.add(new V(Math.sin(yaw)*12.37,0,Math.cos(yaw)*12.37));
            var request=new RailRequest(List.of(start,end),base,null,16,0,false,false,0,0,false,true,false);
            var reference=new RailPlan(request);var scan=new RailTerrain.Scan(request,reference,config);
            var columns=new HashMap<Long,RailTerrainSurface.Column>();
            for(var p:scan.extras)columns.put(RailTerrainSurface.key(p.x(),p.z()),new RailTerrainSurface.Column(p.x(),p.z(),p.low(),p.high(),97));
            var selection=new RailTerrain.Selection(config,List.of(new RailTerrain.Segment(RailTerrain.Kind.FILL,0,reference.path.length())),new RailTerrainSurface(columns));
            try{new RailPlan(request,selection);}catch(IllegalArgumentException e){throw new IllegalArgumentException("direction="+direction+": "+e.getMessage(),e);}
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=600)
    public static void curvedGradedShiftedMirroredEarthworksAndSingleSlicePiers(GameTestHelper h) {
        var base=RailTerrainGameTests.template("Bed",false,false,false);
        var profile=RailCivilGameTests.earth();var repeated=new ArrayList<RailRequest.Seed>();
        for(int z=0;z<30;z++)for(var seed:profile.seeds())repeated.add(new RailRequest.Seed(seed.x(),seed.y(),z,seed.state()));
        var earth=RailTerrainAlignmentGameTests.shifted(new RailTemplate("Thirty metre earthworks",repeated,profile.width(),30,List.of()),3,3,8);
        var p=RailCivilGameTests.pier();
        var pier=new RailTemplate("One slice pier",p.seeds().stream().map(s->new RailRequest.Seed(s.x(),s.y(),0,s.state())).toList(),p.width(),1,List.of());
        var config=RailCivilGameTests.config(earth,null,pier,0,64,2);
        for(int side:new int[]{-1,1})for(int grade:new int[]{-35,35}) {
            var start=new V(-193.27,100.37,-167.19);
            var request=new RailRequest(List.of(start,start.add(new V(side*11,0,40)),start.add(new V(side*70,0,95))),base,null,16,0,false,true,grade,0,false,true,false);
            var ref=new RailPlan(request);var scan=new RailTerrain.Scan(request,ref,config);var columns=new HashMap<Long,RailTerrainSurface.Column>();
            for(var probe:scan.extras)columns.put(RailTerrainSurface.key(probe.x(),probe.z()),new RailTerrainSurface.Column(probe.x(),probe.z(),probe.low(),probe.high(),(int)Math.floor(ref.path.at(probe.station()).y())-3));
            var parts=List.of(new RailTerrain.Segment(RailTerrain.Kind.FILL,0,17.37),new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,17.37,48.91),new RailTerrain.Segment(RailTerrain.Kind.CUT,48.91,ref.path.length()));
            var plan=new RailPlan(request,new RailTerrain.Selection(config,parts,new RailTerrainSurface(columns)));
            h.assertTrue(plan.notices.stream().anyMatch(s->s.startsWith("桥柱：")),"single-slice pier pass not exercised");
        }
        h.succeed();
    }
    @GameTest(template="empty",batch="diagonalTerrainQueued",timeoutTicks=1600)
    public static void diagonalSurveyPreviewBuildAndUndoUsesActualSampledHeights(GameTestHelper h) {
        var original=RailCivilGameTests.request(h,4500,32);var start=original.controls().getFirst();
        var req=new RailRequest(List.of(start,start.add(new V(-17,0,22.37))),original.base(),null,16,0,false,false,0,0,false,true,false).clearing(new RailVegetation.Options(true,0,0));
        var reference=new RailPlan(req);var player=RailTemplateGameTests.prepare(h,reference,"ACL_Diagonal21");
        var origin=net.minecraft.core.BlockPos.containing(RailPlan.vec(start));
        for(int x=-31;x<=14;x++)for(int z=-15;z<=37;z++)for(int y=-18;y<=18;y++)RailVegetationGameTests.set(h,origin.offset(x,y,z),(y<=-3?net.minecraft.world.level.block.Blocks.STONE:net.minecraft.world.level.block.Blocks.AIR).defaultBlockState());
        var config=RailCivilGameTests.config(RailCivilGameTests.earth(),null,null,2,64,2);
        RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2120,h.getLevel().dimension().location(),req,config),survey->{
            h.assertTrue(survey.token()!=null,"diagonal server survey failed: "+survey.message());
            var plan=new RailPlan(req,new RailTerrain.Selection(config,survey.segments(),survey.surface()));plan.validatePlacement();
            var fill=plan.blocks.entrySet().stream().filter(e->e.getValue().is(net.minecraft.world.level.block.Blocks.BLUE_CONCRETE)).findFirst().orElseThrow().getKey();
            var before=h.getLevel().getBlockState(fill);
            h.runAfterDelay(1,()->RailTerrainQueue.build(player,new RailTerrainPackets.Build(2121,survey.token(),h.getLevel().dimension().location()),built->{
                h.assertTrue(built.success()&&h.getLevel().getBlockState(fill).is(net.minecraft.world.level.block.Blocks.BLUE_CONCRETE),"diagonal construction failed: "+built.message());
                h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(2122,1,h.getLevel().dimension().location(),null),undo->{
                    h.assertTrue(undo.success()&&h.getLevel().getBlockState(fill).equals(before),"diagonal undo failed: "+undo.message());h.runAfterDelay(100,h::succeed);
                }));
            }));
        });
    }
}
