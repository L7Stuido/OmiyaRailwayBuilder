package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailTerrainCatenaryGameTests {
    static BlockState cee(String id){return BuiltInRegistries.BLOCK.get(ResourceLocation.parse("electroenergetics:"+id)).defaultBlockState();}
    static RailTemplate shift(RailTemplate t,int x,int y,int width) {
        var seeds=t.seeds().stream().map(s->new RailRequest.Seed(s.x()+x,s.y()+y,s.z(),s.state(),s.offsetX(),s.offsetY())).toList();
        var struts=t.struts().stream().map(s->new RailTemplate.Strut(s.from().offset(x,y,0),s.to().offset(x,y,0))).toList();
        var data=new HashMap<BlockPos,CompoundTag>();t.pawData().forEach((p,v)->data.put(p.offset(x,y,0),v.copy()));
        return new RailTemplate(t.name()+" shifted",seeds,t.width()+width,t.depth(),struts,data,t.height()+y);
    }
    static RailTerrain.Selection selection(RailTemplate bridge,RailTemplate tunnel) {
        return new RailTerrain.Selection(new RailTerrain.Config(bridge,tunnel,8),List.of(
            new RailTerrain.Segment(RailTerrain.Kind.BED,0,32),new RailTerrain.Segment(RailTerrain.Kind.BRIDGE,32,64),new RailTerrain.Segment(RailTerrain.Kind.TUNNEL,64,96)));
    }
    static RailRequest request(GameTestHelper h,RailTemplate base,int offset) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(10000+offset,170,12000)).getCenter());
        return new RailRequest(List.of(start,start.add(new V(0,0,96))),base,null,16,0,false,false,0,0,true,true,false);
    }
    static RailTemplate ceeTemplate(String name,int height,int period,boolean electrical,boolean struts) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x:new int[]{3,7})seeds.add(new RailRequest.Seed(x,1,0,AllBlocks.TRACK.getDefaultState()));
        if(electrical) {
            for(int x:new int[]{3,7})seeds.add(new RailRequest.Seed(x,height,0,cee("catenary_holder")));
            seeds.add(new RailRequest.Seed(0,height+2,0,cee("connector")));
        }
        var edges=new ArrayList<RailTemplate.Strut>();
        if(struts) {
            var a=new BlockPos(0,height+3,0);var b=new BlockPos(10,height+3,0);
            seeds.add(new RailRequest.Seed(a.getX(),a.getY(),0,cee("concrete_pole_strut").setValue(com.cake.struts.content.block.StrutBlock.FACING,Direction.EAST)));
            seeds.add(new RailRequest.Seed(b.getX(),b.getY(),0,cee("concrete_pole_strut").setValue(com.cake.struts.content.block.StrutBlock.FACING,Direction.WEST)));
            edges.add(new RailTemplate.Strut(a,b));
        }
        return new RailTemplate(name,seeds,11,period,edges);
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void distinctCEEFramesAlignAndJoinAtTerrainSeams(GameTestHelper h) {
        var base=ceeTemplate("Bed",7,16,true,false);
        var bridge=shift(ceeTemplate("Bridge",8,12,true,true),3,7,4);
        var tunnel=shift(ceeTemplate("Tunnel",6,16,true,false),2,4,5);
        var req=request(h,base,0);var selected=selection(bridge,tunnel);selected.config().validate(req);
        var plan=new RailPlan(req,selected);plan.validatePlacement();
        // Bed: 0,16; bridge: 36,48,60; tunnel: 64,80,96. Two contact runs + one feeder.
        h.assertTrue(plan.holders.size()==16&&plan.wires.size()==14&&plan.terminalWires.size()==7,"own period or seam edges missing");
        h.assertTrue(plan.struts.size()==3,"bridge struts missing or leaked into another section");
        int originY=(int)Math.floor(plan.path.at(0).y()),originZ=(int)Math.floor(plan.path.at(0).z());
        for(var pos:plan.holders) {
            int z=pos.getZ()-originZ;int height=z<32?7:z<64?8:6;
            h.assertTrue(pos.getY()==originY+height,"wrong segment's frame or missing vertical alignment");
        }
        h.assertTrue(plan.notices.isEmpty(),"matching CEE frame reported a missing seam");
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_TerrainCEE17");var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());var before=RailServer.preflight(player,plan);
        for(var e:plan.blocks.entrySet())RailServer.placeBlock(h.getLevel(),plan,e.getKey(),e.getValue());
        RailServer.finishApply(h.getLevel(),plan);
        h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),plan);RailStruts.check(h.getLevel(),plan);RailServer.remove(h.getLevel(),plan,before);RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=100)
    public static void unelectrifiedTerrainNeverInheritsOrBridgesPublicFrames(GameTestHelper h) {
        var base=ceeTemplate("Bed",7,16,true,false);var bridge=ceeTemplate("No wires",7,12,false,false);var tunnel=ceeTemplate("Tunnel",6,16,true,false);
        var req=request(h,base,300);var selected=selection(bridge,tunnel);var plan=new RailPlan(req,selected);plan.validatePlacement();
        h.assertTrue(plan.holders.size()==10&&plan.wires.size()==6&&plan.terminalWires.size()==3,"frames crossed unelectrified bridge");
        double z=plan.path.at(0).z();h.assertTrue(plan.wires.stream().noneMatch(w->w.from().getZ()-z<32&&w.to().getZ()-z>=64),"wire skipped empty section");
        var pole=new RailTemplate("Unused common frame",List.of(new RailRequest.Seed(0,12,0,cee("catenary_holder"))),1,1,List.of());
        var withPole=new RailRequest(req.controls(),base,pole,16,0,false,false,0,0,true,true,false);
        var ignored=new RailPlan(withPole,selected);h.assertTrue(ignored.blocks.equals(plan.blocks)&&ignored.wires.equals(plan.wires),"common independent frame overrode per-terrain frames");
        var off=new RailRequest(req.controls(),base,null,16,0,false,false,0,0,false,true,false);
        var unconnected=new RailPlan(off,selected);h.assertTrue(unconnected.holders.size()==10&&unconnected.wires.isEmpty()&&unconnected.terminalWires.isEmpty(),"wires-off still connected section boundary");
        h.succeed();
    }
}
