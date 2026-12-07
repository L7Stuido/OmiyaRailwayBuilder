package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailTerrainRecoveryGameTests {
    private static RailTemplate shallow() {
        var t=RailCivilGameTests.earth();
        return new RailTemplate("Shallow fill with empty padding",t.seeds().stream().filter(s->s.y()>=5).toList(),t.width(),t.depth(),t.struts(),t.pawData(),t.height());
    }
    private static RailTerrain.Selection selected(RailPlan ref,RailTemplate earth,RailTerrain.Kind kind,int ground) {
        return new RailTerrain.Selection(RailCivilGameTests.config(earth,null,null,2,64,2),List.of(new RailTerrain.Segment(kind,0,ref.path.length())),RailCivilGameTests.surface(ref,1,ground));
    }
    @GameTest(template="empty",timeoutTicks=160)
    public static void tallCutsClearAboveProfileOnBothSidesAndAfterMerging(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,3500,16);var reference=new RailPlan(request);var origin=BlockPos.containing(RailPlan.vec(reference.path.at(0)));
        for(var kind:List.of(RailTerrain.Kind.CUT,RailTerrain.Kind.FILL)) {
            var plan=new RailPlan(request,selected(reference,RailCivilGameTests.earth(),kind,20));plan.validatePlacement();
            for(int side:new int[]{-1,1}) {
                h.assertTrue(plan.blocks.get(origin.offset(side*4,20,8)).isAir(),"tall cut outside profile was not cleared");
                h.assertTrue(plan.blocks.get(origin.offset(side*4,2,8)).is(Blocks.ORANGE_CONCRETE),"cut slope was erased");
            }
            h.assertTrue(plan.blocks.get(origin.offset(0,20,8)).isAir(),"tall corridor was not cleared");
            h.assertTrue(plan.blocks.get(origin.offset(0,0,8)).is(Blocks.STONE),"bed erased by tall clearance");
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void shortFillRepeatsOnNeededSideIgnoringEmptyPadding(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,3600,16);var ref=new RailPlan(request);
        for(int mirror:new int[]{-1,1}) {
            var selection=new RailTerrain.Selection(RailCivilGameTests.config(shallow(),null,null,2,64,2),List.of(new RailTerrain.Segment(RailTerrain.Kind.CUT,0,16)),RailCivilGameTests.surface(ref,mirror,998));
            var plan=new RailPlan(request,selection);plan.validatePlacement();
            int y=(int)Math.floor(ref.path.at(0).y())-3;
            h.assertTrue(plan.blocks.entrySet().stream().anyMatch(e->e.getValue().is(Blocks.BLUE_CONCRETE)&&e.getKey().getY()==y),"short fill did not repeat through empty template padding");
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void failedPreviewKeepsSurveyInputButNotStalePlan(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,3700,16);var state=new RailPreviewState();state.accept(request);state.generate(null);var ref=state.plan();
        boolean failed=false;try{state.generate(selected(ref,null,RailTerrain.Kind.FILL,-3));}catch(IllegalArgumentException ex){failed=true;}
        h.assertTrue(failed&&state.plan()==null&&state.surveyRequest().equals(request),"failed terrain preview lost input or retained placeable plan");
        h.assertTrue(state.path()!=null&&RailFootprint.lines(state.path(),RailFootprint.templates(request,selected(ref,shallow(),RailTerrain.Kind.FILL,-3).config())).size()==4,"failed preview lost independently renderable guides");
        state.generate(selected(ref,RailCivilGameTests.earth(),RailTerrain.Kind.FILL,-3));state.plan().validatePlacement();
        state.discardPlan();h.assertTrue(state.surveyRequest().equals(request),"render failure lost survey input");
        var shifted=new RailRequest(request.controls().stream().map(p->p.add(new V(20,0,0))).toList(),request.base(),null,16,0,false,false,0,0,false,true,false);
        state.clear();state.accept(shifted);h.assertTrue(state.surveyRequest().equals(shifted)&&state.plan()==null,"changed controls reused old request");
        state.clear();boolean rejected=false;try{state.surveyRequest();}catch(IllegalArgumentException ex){rejected=true;}
        h.assertTrue(rejected&&state.plan()==null&&state.path()==null,"cleared path retained stale survey input or guides");h.succeed();
    }
    @GameTest(template="empty",batch="terrainRetryQueued",timeoutTicks=1200)
    public static void surveyAgainAfterFailedPreviewWithoutRedrawing(GameTestHelper h) {
        var request=RailCivilGameTests.request(h,4100,16);var state=new RailPreviewState();state.accept(request);state.generate(null);
        var player=RailTemplateGameTests.prepare(h,state.plan(),"ACL_Retry20");var origin=BlockPos.containing(RailPlan.vec(state.plan().path.at(0)));
        for(int x=-11;x<=11;x++)for(int z=-1;z<=17;z++)for(int y=-17;y<=25;y++)h.getLevel().setBlock(origin.offset(x,y,z),(y<=-3?Blocks.STONE:Blocks.AIR).defaultBlockState(),2|16);
        var shallowConfig=RailCivilGameTests.config(shallow(),null,null,2,64,2);
        RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2001,h.getLevel().dimension().location(),state.surveyRequest(),shallowConfig),first->{
            h.assertTrue(first.token()!=null,"first survey failed: "+first.message());
            state.generate(new RailTerrain.Selection(shallowConfig,first.segments(),first.surface()));state.plan().validatePlacement();
            state.discardPlan(); // A client render failure must still allow a second survey.
            h.assertTrue(state.plan()==null&&state.surveyRequest().equals(request),"discarded preview lost saved request");
            var repaired=RailCivilGameTests.config(RailCivilGameTests.earth(),null,null,2,64,2);
            h.runAfterDelay(1,()->RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2002,h.getLevel().dimension().location(),state.surveyRequest(),repaired),second->{
                h.assertTrue(second.token()!=null&&!second.token().equals(first.token()),"retry did not produce a fresh survey");
                state.generate(new RailTerrain.Selection(repaired,second.segments(),second.surface()));state.plan().validatePlacement();
                h.runAfterDelay(1,()->RailTerrainQueue.survey(player,new RailTerrainPackets.Survey(2003,h.getLevel().dimension().location(),state.surveyRequest(),repaired),third->{
                    h.assertTrue(third.token()!=null&&!third.token().equals(second.token()),"repeated successful survey was rejected");
                    state.generate(new RailTerrain.Selection(repaired,third.segments(),third.surface()));state.plan().validatePlacement();
                    h.assertTrue(state.request().controls().equals(request.controls()),"retry required redrawing controls");h.runAfterDelay(100,h::succeed);
                }));
            }));
        });
    }
}
