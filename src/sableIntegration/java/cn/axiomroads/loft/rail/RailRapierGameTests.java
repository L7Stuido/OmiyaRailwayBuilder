package cn.axiomroads.loft.rail;

import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.*;
import org.joml.Vector3d;
import java.util.*;

@GameTestHolder("axiom_connected_loft")
@PrefixGameTestTemplate(false)
public class RailRapierGameTests {
    private record Drop(Vec3 surface,boolean solid){
        Drop(BlockPos pos,boolean solid){this(pos.getCenter().add(0,.5,0),solid);}
    }

    private static void drop(GameTestHelper test,List<Drop> sites,Runnable next){
        var system=SubLevelPhysicsSystem.require(test.getLevel());
        var boxes=new LinkedHashMap<Drop,BoxPhysicsObject>();
        for(var site:sites){
            var pos=site.surface();
            var pose=new Pose3d();
            pose.position().set(pos.x,pos.y+2,pos.z);
            var box=new BoxPhysicsObject(pose,new Vector3d(.09),1);
            system.addObject(box);boxes.put(site,box);
        }
        test.runAfterDelay(40,()->{
            try{
                boxes.forEach((site,box)->{
                    box.updatePose();
                    double height=box.getPose().position().y()-site.surface().y;
                    test.assertTrue(site.solid()?height>-.15&&height<.25:height< -3,
                        "Unexpected rigid body height "+height+" at "+site);
                });
            }finally{boxes.values().forEach(system::removeObject);}
            next.run();
        });
    }

    @GameTest(template="empty",timeoutTicks=180)
    public static void rotatedThreeArmPortalClearsOldBeamAndPostColliders(GameTestHelper test) throws Exception {
        RailTemplate portal;
        try(var input=RailRapierGameTests.class.getResourceAsStream("/fixtures/three-arm-portal.nbt")){
            portal=RailTemplate.load(NbtIo.readCompressed(Objects.requireNonNull(input),NbtAccounter.unlimitedHeap()));
        }
        var level=test.getLevel();
        var origin=new BlockPos(1970,150,2430);
        var seeds=portal.seeds().stream().filter(s->RailPW.bracket(s.state())||RailPW.isMast(s.state())).toList();
        var order=Comparator.comparingInt(RailRequest.Seed::y).thenComparingInt(RailRequest.Seed::x);
        var probes=new ArrayList<Drop>();
        var chunks=new HashSet<ChunkPos>();
        for(var seed:seeds){
            var host=origin.offset(seed.pos());
            var pose=RailPose.at(host,origin,Math.PI/32,0,4);
            for(var pos:List.of(host,BlockPos.containing(host.getCenter().add(pose.dx(),pose.dy(),pose.dz())))){
                var chunk=new ChunkPos(pos);
                if(chunks.add(chunk))level.setChunkForced(chunk.x,chunk.z,true);
            }
            level.setBlock(host,seed.state(),2|16);
            RailPoseStore.set(level,host,pose);
        }
        for(String id:List.of("lattice_mast_galvanized","concrete_post_oxidized","power_line_bracket_galvanized")){
            var part=seeds.stream().filter(s->BuiltInRegistries.BLOCK.getKey(s.state().getBlock()).getPath().equals(id)).max(order).orElseThrow();
            var host=origin.offset(part.pos());
            var bounds=part.state().getCollisionShape(EmptyBlockGetter.INSTANCE,host).toAabbs().stream()
                .max(Comparator.comparingDouble(b->b.getXsize()*b.getYsize()*b.getZsize())).orElseThrow();
            var top=new Vec3(bounds.getCenter().x,bounds.maxY,bounds.getCenter().z);
            var corner=Vec3.atLowerCornerOf(host);
            probes.add(new Drop(corner.add(top),false));
            probes.add(new Drop(corner.add(Objects.requireNonNull(RailPoseStore.get(level,host)).point(top)),true));
        }
        drop(test,probes,()->{
            for(var seed:seeds)level.removeBlock(origin.offset(seed.pos()),false);
            drop(test,probes.stream().map(p->new Drop(p.surface(),false)).toList(),()->{
                for(var chunk:chunks)level.setChunkForced(chunk.x,chunk.z,false);
                test.succeed();
            });
        });
    }

    @GameTest(template="empty",timeoutTicks=350)
    public static void posedCollidersSurviveEditsAndEmptySectionUpload(GameTestHelper test){
        var level=test.getLevel();
        var pipeline=SubLevelPhysicsSystem.require(level).getPipeline();
        test.assertTrue(pipeline.getClass().getSimpleName().equals("RapierPhysicsPipeline"),"Missing native Rapier");
        var host=new BlockPos(1903,150,2410);
        var first=host.east(3);
        var second=host.east(6);
        var post=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("pantographsandwires:concrete_post_oxidized")).defaultBlockState();
        var firstPose=new RailPose(3,0,0);
        level.setChunkForced(host.getX()>>4,host.getZ()>>4,true);
        level.setChunkForced(first.getX()>>4,first.getZ()>>4,true);
        level.setBlock(host,post,2|16);
        RailPoseStore.set(level,host,firstPose);
        drop(test,List.of(new Drop(host,false),new Drop(first,true)),()->{
            // Re-upload even an air-only destination section through Sable's normal chunk entry point.
            var chunk=level.getChunkAt(first);
            var sec=SectionPos.of(first);
            var section=chunk.getSection(chunk.getSectionIndex(first.getY()));
            test.assertTrue(section.hasOnlyAir(),"Expected an empty destination section");
            pipeline.handleChunkSectionRemoval(sec.x(),sec.y(),sec.z());
            pipeline.handleChunkSectionAddition(section,sec.x(),sec.y(),sec.z(),true);
            drop(test,List.of(new Drop(host,false),new Drop(first,true)),()->{
                // The adjacent solid occupies the same voxel as the moved part and must survive its removal.
                level.setBlock(first,Blocks.STONE.defaultBlockState(),2|16);
                RailPoseStore.set(level,host,new RailPose(6,0,0));
                drop(test,List.of(new Drop(first,true),new Drop(second,true),new Drop(host,false)),()->{
                    level.removeBlock(first,false);
                    level.removeBlock(host,false);
                    drop(test,List.of(new Drop(first,false),new Drop(second,false),new Drop(host,false)),()->{
                        level.setBlock(host,post,2|16);
                        RailPoseStore.set(level,host,firstPose);
                        drop(test,List.of(new Drop(first,true),new Drop(host,false)),()->{
                            level.removeBlock(host,false);
                            level.setChunkForced(host.getX()>>4,host.getZ()>>4,false);
                            level.setChunkForced(first.getX()>>4,first.getZ()>>4,false);
                            test.succeed();
                        });
                    });
                });
            });
        });
    }
}
