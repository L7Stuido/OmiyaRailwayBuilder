package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath.V;
import com.copycatsplus.copycats.foundation.copycat.ICopycatBlockEntity;
import com.simibubi.create.AllBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailPaverGameTests {
    @GameTest(template="empty",batch="existingBed66",timeoutTicks=400)
    public static void existingCantedTrackBedIsIndependentOfTheGraph(GameTestHelper h){
        var level=h.getLevel();
        var start=RailPlan.point(h.absolutePos(new BlockPos(24200,158,9500)).getCenter());
        var rail=new RailTemplate("Bare",List.of(new RailRequest.Seed(0,0,0,AllBlocks.TRACK.getDefaultState())),1,1,List.of());
        var controls=List.of(start,start.add(new V(0,0,64)),start.add(new V(24,0,128)));
        var original=new RailRequest(controls,rail,null,16,0,false,true,25,5,false);
        var tracks=new RailPlan(original);
        var player=RailTemplateGameTests.prepare(h,tracks,"ACL_Bed66");
        var pinned=RailAlignmentGameTests.pin(h,tracks,new HashSet<>());
        var dimension=level.dimension().location();
        RailServer.handle(player,0,dimension,original);
        h.runAfterDelay(30,()->{
            var ends=List.of(tracks.curves.getFirst().bePositions.getFirst(),tracks.curves.getLast().bePositions.getSecond());
            var route=RailEndpointSurvey.routes(level,ends).getFirst();
            var settings=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.RED_SANDSTONE.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
            var request=RailRequest.existingBed(route,RailSpanGroup.EMPTY,settings);
            var data=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try{request.write(data);h.assertTrue(request.equals(RailRequest.read(data)),"bed packet");}
            finally{data.release();}
            var bed=new RailPlan(request);
            h.assertTrue(bed.nodes.isEmpty()&&bed.curves.isEmpty()&&bed.poleCount==0,"recreated rail or poles");
            h.assertTrue(bed.pavingMaterials.size()>500&&bed.blocks.values().stream().anyMatch(b->b.getValue(BlockStateProperties.LAYERS)<8),"missing layers");
            var protectedCell=bed.blocks.keySet().stream().filter(level::isEmptyBlock).findFirst().orElseThrow();
            level.setBlock(protectedCell,Blocks.GOLD_BLOCK.defaultBlockState(),2);
            RailPaver.keepOpenCells(level,bed);
            h.assertTrue(!bed.blocks.containsKey(protectedCell)&&new HashSet<>(bed.pavingMaterials.values()).size()==3,"occupied cells or materials");
            RailConstructionQueue.submit(player,new RailPackets.Command(661,0,dimension,request),reply->{
                h.assertTrue(reply.success(),reply.message());
                h.runAfterDelay(35,()->{
                    route.verify(level);
                    RailPaver.check(level,bed);
                    RailAlignmentGameTests.graph(h,tracks.curves,1);
                    h.assertTrue(level.getBlockState(protectedCell).is(Blocks.GOLD_BLOCK),"changed solid");
                    RailServer.handle(player,1,dimension,null);
                    route.verify(level);
                    for(var pos:bed.blocks.keySet())h.assertTrue(!(level.getBlockEntity(pos) instanceof ICopycatBlockEntity),"bed survived undo");
                    h.runAfterDelay(25,()->{
                        RailServer.handle(player,2,dimension,null);
                        RailPaver.check(level,bed);
                        route.verify(level);
                        System.out.println("ACL BED66 canted curve layers="+bed.blocks.size()+" undo/redo OK");
                        RailAlignmentGameTests.unpin(h,pinned);
                        h.succeed();
                    });
                });
            });
        });
    }

    @GameTest(template="empty",timeoutTicks=160)
    public static void pairedFlatBedsFollowOnlySelectedTracks(GameTestHelper h){
        var level=h.getLevel();
        var start=h.absolutePos(new BlockPos(25660,142,8800));
        var routes=new ArrayList<RailExistingRoute>();
        for(int offset:new int[]{0,8}){
            var from=start.east(offset);
            for(int i=0;i<=20;i++)level.setBlock(from.south(i),AllBlocks.TRACK.getDefaultState().setValue(
                com.simibubi.create.content.trains.track.TrackBlock.SHAPE,com.simibubi.create.content.trains.track.TrackShape.ZO),2);
            routes.add(RailExistingRoute.between(level,from,from.south(20)));
        }
        var settings=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),1);
        var request=RailRequest.existingBed(routes.getFirst(),new RailSpanGroup(List.of(routes.getLast()),false,-1),settings);
        var plan=new RailPlan(request);
        h.assertTrue(plan.blocks.size()==126,"two 21x3 beds "+plan.blocks.size());
        for(int offset:new int[]{0,8})for(int i=0;i<=20;i++){
            var base=start.east(offset).south(i).below();
            h.assertTrue(plan.pavingMaterials.get(base)==settings.center()&&plan.pavingMaterials.get(base.west())==settings.left()
                &&plan.pavingMaterials.get(base.east())==settings.right(),"flat bed "+i);
        }
        var draft=RailProject.bedDraft(new net.minecraft.nbt.CompoundTag(),routes);
        h.assertTrue(draft.getBoolean("RailExistingBed")&&!RailProject.slot(draft,0,true).contains("RailExistingBed"),"bed mode leaked");
        var single=RailProject.bedDraft(new net.minecraft.nbt.CompoundTag(),List.of(routes.getFirst()));
        h.assertTrue(!single.contains("RailSpanGroup"),"single bed must match the Axiom settings round trip");
        h.succeed();
    }

    private static RailTemplate shallowBed() {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=0;x<5;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
        seeds.add(new RailRequest.Seed(2,1,0,AllBlocks.TRACK.getDefaultState()));
        return new RailTemplate("Shallow grade bed",seeds,5,1,List.of());
    }
    @GameTest(template="empty",timeoutTicks=200)
    public static void subPerMillePavedRailsKeepDesignedElevation(GameTestHelper h) {
        var paving=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        for(double grade:new double[]{.1,-.1,1,-1}) {
            var start=new V(15613.5,140.5,16694.5);
            var req=new RailRequest(List.of(start,start.add(new V(0,0,1200))),shallowBed(),null,32,0,false,true,grade,0,false,true,false,paving);
            var plan=new RailPlan(req);plan.validatePlacement();
            h.assertTrue(plan.trackLift<=.0625,"tiny grade "+grade+" globally raised rails by "+plan.trackLift);
            for(var n:plan.nodes.values()) {
                double expected=start.y()+.5+(n.center().z()-start.z())*grade/1000;
                h.assertTrue(Math.abs(n.center().y()-expected)<=.062501,"rail no longer follows the requested grade");
            }
        }
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=200)
    public static void longMixedGradeRouteFillsRaisedHorizontalSpans(GameTestHelper h) {
        var start=new V(15613.5,140.5,16694.5);
        var spec=RailAlignmentGameTests.spec(0,List.of(RailAlignmentGameTests.straight(3800)),List.of(
            new cn.axiomroads.loft.core.RailAlignment.Grade(0,1,0),
            new cn.axiomroads.loft.core.RailAlignment.Grade(600,0,100),
            new cn.axiomroads.loft.core.RailAlignment.Grade(2600,-1,100)));
        var paving=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        var req=new RailRequest(List.of(start,start.add(new V(0,0,20))),shallowBed(),null,32,0,false,true,0,0,false,true,false,paving).aligned(spec);
        var plan=new RailPlan(req);plan.validatePlacement();int checked=0;
        for(int station=680;station<2500;station++) {
            var point=plan.path.offset(station,0,.5+plan.trackLift);
            int x=(int)Math.floor(point.x()),z=(int)Math.floor(point.z());
            double top=Double.NEGATIVE_INFINITY;
            for(int y=(int)Math.floor(point.y())-3;y<=Math.floor(point.y());y++) {
                var pos=new BlockPos(x,y,z);var state=plan.blocks.get(pos);
                if(state==null||state.isAir()||plan.nodes.containsKey(pos))continue;
                double height=plan.pavingMaterials.containsKey(pos)?state.getValue(BlockStateProperties.LAYERS)/8d:1;
                top=Math.max(top,y+height);
            }
            h.assertTrue(point.y()-top<=.16,"long flat-span infill hole at station "+station+", gap="+(point.y()-top));checked++;
        }
        h.assertTrue(checked>1800,"long-span coverage not exercised");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=160)
    public static void farWorldPavingMatchesOriginAtPositiveAndNegativeCoordinates(GameTestHelper h) {
        var material=((com.simibubi.create.content.trains.track.ITrackBlock)AllBlocks.TRACK.get()).getMaterial();
        for(int heading:new int[]{0,13,32,57,96,171,240}) {
            double angle=heading*Math.PI/128;
            var tangent=new net.minecraft.world.phys.Vec3(Math.sin(angle),-.0001,Math.cos(angle)).normalize();
            var normal=new net.minecraft.world.phys.Vec3(-tangent.y*tangent.x,1-tangent.y*tangent.y,-tangent.y*tangent.z).normalize();
            for(int far:new int[]{0,16000,-120000,20000000,-20000000}) {
                var origin=new BlockPos(far,140,-far);
                var start=net.minecraft.world.phys.Vec3.atLowerCornerOf(origin).add(.5,.375,.5);
                var curve=new com.simibubi.create.content.trains.track.BezierConnection(net.createmod.catnip.data.Couple.create(origin,origin.south(96)),
                    net.createmod.catnip.data.Couple.create(start,start.add(tangent.scale(96))),
                    net.createmod.catnip.data.Couple.create(tangent,tangent.scale(-1)),net.createmod.catnip.data.Couple.create(normal,normal),true,false,material);
                var localStart=new net.minecraft.world.phys.Vec3(.5,.375,.5);
                var reference=new com.simibubi.create.content.trains.track.BezierConnection(net.createmod.catnip.data.Couple.create(BlockPos.ZERO,new BlockPos(0,0,96)),
                    net.createmod.catnip.data.Couple.create(localStart,localStart.add(tangent.scale(96))),curve.axes,curve.normals,true,false,material);
                for(int offset=-2;offset<=2;offset++) {
                    var expected=RailPaver.surface(reference,offset);var actual=RailPaver.surface(curve,offset);
                    h.assertTrue(actual.size()==expected.size(),"world translation changed paving coverage at "+far+" heading "+heading);
                    for(var e:expected.entrySet()) {
                        long key=net.minecraft.world.level.ChunkPos.asLong(net.minecraft.world.level.ChunkPos.getX(e.getKey())+far,net.minecraft.world.level.ChunkPos.getZ(e.getKey())-far);
                        var height=actual.get(key);
                        h.assertTrue(height!=null&&Math.abs(height-140-e.getValue())<1e-6,"far-coordinate paver hole/height error at "+far+" heading "+heading);
                    }
                }
            }
        }
        h.succeed();
    }
    @GameTest(template="empty",batch="shallowPavingQueued",timeoutTicks=2400)
    public static void longShallowPavedQueuePreservesInfillHeightAndUndoRedo(GameTestHelper h) {
        var start=RailPlan.point(h.absolutePos(new BlockPos(20000,200,-6000)).getCenter());
        var settings=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        var req=new RailRequest(List.of(start,start.add(new V(0,0,1200))),shallowBed(),null,32,0,false,true,-.1,0,false,true,false,settings);
        var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(plan.trackLift<=.0625&&!plan.pavingMaterials.isEmpty(),"shallow queue did not exercise trimmed ballast");
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_Shallow30");
        var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());
        RailConstructionQueue.submit(player,new RailPackets.Command(301,0,h.getLevel().dimension().location(),req),reply->{
            h.assertTrue(reply.success(),"shallow queued construction: "+reply.message());
            h.runAfterDelay(30,()->{
                assertShallowPlaced(h,plan);
                RailConstructionQueue.submit(player,new RailPackets.Command(302,1,h.getLevel().dimension().location(),null),undo->{
                    h.assertTrue(undo.success(),"shallow queued undo: "+undo.message());
                    for(var pos:plan.pavingMaterials.keySet())h.assertTrue(h.getLevel().getBlockState(pos).isAir(),"undo left trimmed/fill layer");
                    h.runAfterDelay(30,()->RailConstructionQueue.submit(player,new RailPackets.Command(303,2,h.getLevel().dimension().location(),null),redo->{
                        h.assertTrue(redo.success(),"shallow queued redo: "+redo.message());
                        h.runAfterDelay(30,()->{assertShallowPlaced(h,plan);RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
                    }));
                });
            });
        });
    }
    private static void assertShallowPlaced(GameTestHelper h,RailPlan plan) {
        RailServer.checkConnections(h.getLevel(),plan);RailPaver.check(h.getLevel(),plan);
        for(var pos:plan.pavingMaterials.keySet())h.assertTrue(h.getLevel().getBlockState(pos).equals(plan.blocks.get(pos)),"native update changed paving layer height");
        for(var node:plan.nodes.values()) {
            var access=(com.omiyaplus.railx.height.FlexiTrackHeightAccess)h.getLevel().getBlockEntity(node.pos());
            h.assertTrue(Math.abs(node.pos().getY()+access.railxOmiyaPlus$getHeight()-node.center().y())<1e-6,"ceil anchor changed physical rail elevation");
        }
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void flatUncantedRoutesSkipPavingButSlopesAndCantRetainInfill(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();for(int x=0;x<5;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));seeds.add(new RailRequest.Seed(2,1,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("Flat paver regression",seeds,5,1,List.of());var settings=new RailPaving(true,Blocks.STONE.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),2);
        for(int heading=0;heading<16;heading++)for(double y:new double[]{180.5,180.75}) {
            double angle=heading*Math.PI/8;var start=new V(-17000.5,y,-18000.5);var tangent=new V(Math.sin(angle),0,Math.cos(angle));var side=new V(tangent.z(),0,-tangent.x());
            var controls=List.of(start,start.add(tangent.mul(32)).add(side.mul(8)),start.add(tangent.mul(64)));
            var plan=new RailPlan(new RailRequest(controls,base,null,16,0,false,true,0,0,false,true,false,settings));h.assertTrue(plan.pavingMaterials.isEmpty(),"horizontal route generated paver layers at heading "+heading+" Y"+y);
        }
        for(double[] profile:new double[][]{{35,0},{0,6},{-35,0}}){var controls=List.of(new V(200.5,150.5,200.5),new V(200.5,150.5,280.5));var plan=new RailPlan(new RailRequest(controls,base,null,16,0,false,true,profile[0],profile[1],false,true,false,settings));h.assertTrue(!plan.pavingMaterials.isEmpty(),"slope or cant lost its required paver support");}
        h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=160)
    public static void gradedCantedCopycatLayersMaterialPersistenceAndUndo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();
        for(int x=0;x<5;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
        seeds.add(new RailRequest.Seed(2,1,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("Paver",seeds,5,1,List.of());
        var start=RailPlan.point(h.absolutePos(new BlockPos(32,130,32)).getCenter());
        var controls=List.of(start,start.add(new V(0,0,80)));
        var settings=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.RED_SANDSTONE.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        var req=new RailRequest(controls,base,null,16,0,false,true,35,6,false,false,false,settings);
        var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(!plan.pavingMaterials.isEmpty(),"paver produced no slope infill");
        h.assertTrue(new HashSet<>(plan.pavingMaterials.values()).size()==3,"center/left/right materials were not kept separate");
        h.assertTrue(plan.pavingMaterials.keySet().stream().anyMatch(p->plan.blocks.get(p).getValue(BlockStateProperties.LAYERS)<8),"slope was filled only with full blocks");
        h.assertTrue(plan.pavingMaterials.keySet().stream().noneMatch(plan.nodes::containsKey),"paver overwrote actual track anchors");
        h.assertTrue(plan.nodes.values().stream().anyMatch(n->n.pos().getY()-n.center().y()>1e-3),"paving fixture did not exercise negative anchor height compensation");
        var off=new RailRequest(controls,base,null,16,0,false,true,35,6,false);
        h.assertTrue(new RailPlan(off).pavingMaterials.isEmpty(),"paving disabled but still generated layers");
        var buffer=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());try{req.write(buffer);h.assertTrue(req.equals(RailRequest.read(buffer)),"paving packet changed materials");}finally{buffer.release();}
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_Paver6");var level=h.getLevel();
        RailServer.handle(player,0,level.dimension().location(),req);
        for(var entry:plan.pavingMaterials.entrySet()) {
            var be=level.getBlockEntity(entry.getKey());h.assertTrue(be instanceof ICopycatBlockEntity copy&&copy.getMaterial().equals(entry.getValue()),"copycat material missing");
            var restored=BlockEntity.loadStatic(entry.getKey(),be.getBlockState(),be.saveWithFullMetadata(level.registryAccess()),level.registryAccess());
            h.assertTrue(restored instanceof ICopycatBlockEntity copy&&copy.getMaterial().equals(entry.getValue()),"copycat material did not survive serialization");
        }
        System.out.println("ACL OmiyaPlus canted paver: "+plan.pavingMaterials.size()+" copycat layer blocks, three materials");
        h.runAfterDelay(25,()->{
            RailServer.handle(player,1,level.dimension().location(),null);
            for(var pos:plan.pavingMaterials.keySet())h.assertTrue(level.getBlockState(pos).isAir(),"undo left copycat layers");
            h.runAfterDelay(25,()->{RailServer.handle(player,2,level.dimension().location(),null);for(var entry:plan.pavingMaterials.entrySet())h.assertTrue(((ICopycatBlockEntity)level.getBlockEntity(entry.getKey())).getMaterial().equals(entry.getValue()),"redo lost material");h.succeed();});
        });
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void cantedRibbonHasNoMissingCellsAtAll256Headings(GameTestHelper h) {
        var origin=new BlockPos(-120001,90,-81003);var start=net.minecraft.world.phys.Vec3.atLowerCornerOf(origin).add(.27,.36,.41);
        for(int heading=0;heading<256;heading++) {
            double angle=heading*Math.PI/128;var tangent=new net.minecraft.world.phys.Vec3(Math.sin(angle),.07,Math.cos(angle)).normalize();
            var side=new net.minecraft.world.phys.Vec3(0,1,0).cross(tangent).normalize();
            var normal=tangent.cross(side).scale(Math.cos(Math.toRadians(6))).add(side.scale(Math.sin(Math.toRadians(6))));
            var lateral=normal.cross(tangent).normalize();
            var curve=new com.simibubi.create.content.trains.track.BezierConnection(net.createmod.catnip.data.Couple.create(origin,origin.south(20)),net.createmod.catnip.data.Couple.create(start,start.add(tangent.scale(20))),net.createmod.catnip.data.Couple.create(tangent,tangent.scale(-1)),net.createmod.catnip.data.Couple.create(normal,normal),true,false,((com.simibubi.create.content.trains.track.ITrackBlock)AllBlocks.TRACK.get()).getMaterial());
            var floor=start.add(0,.1875,0).add(normal.scale(-1.175));double det=tangent.x*lateral.z-tangent.z*lateral.x;
            for(int offset=-2;offset<=2;offset++) {
                var actual=RailPaver.surface(curve,offset);
                // Independent analytic plane/ribbon test, including negative coordinates,
                // both triangle windings and all quarter/half-metre beam headings.
                for(int dx=-24;dx<=24;dx++)for(int dz=-24;dz<=24;dz++) {
                    int x=origin.getX()+dx,z=origin.getZ()+dz;double px=x+.5-floor.x,pz=z+.5-floor.z;
                    double along=(px*lateral.z-pz*lateral.x)/det,cross=(tangent.x*pz-tangent.z*px)/det;
                    if(along<.001||along>19.999||Math.abs(cross-offset)>.574)continue;
                    var height=actual.get(net.minecraft.world.level.ChunkPos.asLong(x,z));
                    h.assertTrue(height!=null,"missing ribbon cell at heading "+heading+", offset "+offset+", cell "+x+","+z);
                    double expected=Math.floor((floor.y+along*tangent.y+cross*lateral.y+1e-9)*16)/16;
                    h.assertTrue(Math.abs(height-expected)<1e-6,"paving height differs from analytic canted plane");
                }
            }
        }
        h.succeed();
    }

    @GameTest(template="empty",timeoutTicks=120)
    public static void raisedSlopePavingReachesBedWithoutAnchorOrHelperHoles(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();for(int x=0;x<13;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));
        // An intentional template gap, independent of the removed global stair lift.
        for(int x:new int[]{2,10})seeds.add(new RailRequest.Seed(x,2,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("Raised two-track bed",seeds,13,1,List.of());var start=RailPlan.point(h.absolutePos(new BlockPos(4096+190*64,180,8192)).getCenter());
        var settings=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.RED_SANDSTONE.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        var req=new RailRequest(List.of(start,start.add(new V(0,0,96))),base,null,32,0,false,true,70,6,false,true,false,settings);var plan=new RailPlan(req);plan.validatePlacement();
        var bed=new RailPlan(new RailRequest(req.controls(),base,null,32,0,false,true,70,6,false,true,false));int checked=0;
        for(var curve:plan.curves)for(int i=1;i<curve.getLength()*8;i++) {
            var point=curve.getPosition(i/(curve.getLength()*8));var cell=BlockPos.containing(point);
            var top=bed.blocks.entrySet().stream().filter(e->e.getKey().getX()==cell.getX()&&e.getKey().getZ()==cell.getZ()&&e.getKey().getY()<point.y&&!e.getValue().isAir()&&!bed.nodes.containsKey(e.getKey())).mapToInt(e->e.getKey().getY()).max();
            if(top.isEmpty())continue;
            for(int y=top.getAsInt()+1;y<Math.floor(point.y);y++) {
                var p=new BlockPos(cell.getX(),y,cell.getZ());h.assertTrue(plan.blocks.containsKey(p)&&!plan.blocks.get(p).isAir(),"unfilled gap between rails and bed: "+p);checked++;
            }
        }
        h.assertTrue(checked>40,"raised-bed gap fixture did not exercise infill");
        int coveredAnchors=0;
        // Only demand a layer in this voxel when the physical surface reaches it.
        // At a nearly integral rail height the native profile ends in the lower
        // voxel; the quantized 1/8-layer surface intentionally stops there.
        for(var node:plan.nodes.values()) {
            double gap=node.pos().getY()-node.center().y();
            if(gap>.125&&gap<.75) {
                h.assertTrue(plan.blocks.containsKey(node.pos().below())&&!plan.blocks.get(node.pos().below()).isAir(),"raised anchor still has an empty surface cell below it: "+node.pos()+", center "+node.center());
                coveredAnchors++;
            }
        }
        h.assertTrue(coveredAnchors>1,"fixture did not cover displaced anchors above partial layers");
        var player=RailTemplateGameTests.prepare(h,plan,"ACL_Paver12");var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());RailServer.handle(player,0,h.getLevel().dimension().location(),req);
        h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),plan);RailPaver.check(h.getLevel(),plan);for(var p:plan.pavingMaterials.keySet())h.assertTrue(h.getLevel().getBlockState(p).getBlock()==plan.blocks.get(p).getBlock(),"native helper maintenance removed infill");RailServer.handle(player,1,h.getLevel().dimension().location(),null);for(var p:plan.pavingMaterials.keySet())h.assertTrue(h.getLevel().getBlockState(p).isAir(),"undo left gap infill");RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
    }
    @GameTest(template="empty",timeoutTicks=120)
    public static void fixedCurveProfilePavingKeepsMaterialsAndUndo(GameTestHelper h) {
        var seeds=new ArrayList<RailRequest.Seed>();for(int x=0;x<5;x++)seeds.add(new RailRequest.Seed(x,0,0,Blocks.STONE.defaultBlockState()));seeds.add(new RailRequest.Seed(2,1,0,AllBlocks.TRACK.getDefaultState()));
        var base=new RailTemplate("Aligned paver",seeds,5,1,List.of());var start=RailPlan.point(h.absolutePos(new BlockPos(4096+180*64,180,8192)).getCenter());
        var s=RailAlignmentGameTests.spec(27,List.of(RailAlignmentGameTests.straight(40),RailAlignmentGameTests.arc(150,-60,30),RailAlignmentGameTests.straight(80)),List.of(new cn.axiomroads.loft.core.RailAlignment.Grade(0,30,0),new cn.axiomroads.loft.core.RailAlignment.Grade(200,-15,60)));
        var settings=new RailPaving(true,Blocks.STONE_BRICKS.defaultBlockState(),Blocks.RED_SANDSTONE.defaultBlockState(),Blocks.ANDESITE.defaultBlockState(),2);
        var req=new RailRequest(List.of(start,start.add(new V(0,0,20))),base,null,32,0,false,true,30,6,false,true,false,settings).aligned(s);var plan=new RailPlan(req);plan.validatePlacement();
        h.assertTrue(new HashSet<>(plan.pavingMaterials.values()).size()==3,"fixed curve lost paving materials");
        var p=RailTemplateGameTests.prepare(h,plan,"ACL_AlignPaver11");var pinned=RailAlignmentGameTests.pin(h,plan,new HashSet<>());RailServer.handle(p,0,h.getLevel().dimension().location(),req);
        h.runAfterDelay(25,()->{RailServer.checkConnections(h.getLevel(),plan);for(var e:plan.pavingMaterials.entrySet())h.assertTrue(h.getLevel().getBlockEntity(e.getKey()) instanceof ICopycatBlockEntity b&&b.getMaterial().equals(e.getValue()),"fixed curve lost copycat material");RailServer.handle(p,1,h.getLevel().dimension().location(),null);RailAlignmentGameTests.unpin(h,pinned);h.succeed();});
    }

}
