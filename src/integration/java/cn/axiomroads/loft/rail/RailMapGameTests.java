package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.*;
import cn.axiomroads.loft.core.RailMapGeometry.Key;
import cn.axiomroads.loft.core.RailPath.V;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.*;
import java.util.*;

@GameTestHolder("axiom_connected_loft") @PrefixGameTestTemplate(false)
public class RailMapGameTests {
    @GameTest(template="empty",batch="mapQueued",timeoutTicks=600)
    public static void mapReadsRemoteTracksAcrossChunks(GameTestHelper h){
        var origin=new BlockPos(-21001,141,-23003);
        var scan=new RailTrackScan(origin.getX(),origin.getZ(),1024);
        var far=origin.south(1024);
        h.assertTrue(scan.contains(far)&&!scan.contains(far.south())&&scan.chunks().contains(new net.minecraft.world.level.ChunkPos(far))
            &&RailTrackScan.snapRadius(64)==128&&RailTrackScan.snapRadius(2048)==1024,"wrong scan radius");
        var level=h.getLevel();var player=player(h,"ACL_Track55",origin);
        var tracks=new HashMap<BlockPos,RailTrackView.Track>();
        var state=com.simibubi.create.AllBlocks.TRACK.getDefaultState().setValue(com.simibubi.create.content.trains.track.TrackBlock.SHAPE,
            com.simibubi.create.content.trains.track.TrackShape.ZO);
        var chunks=new LinkedHashSet<net.minecraft.world.level.ChunkPos>();
        for(int i=0;i<=64;i++){
            var pos=far.north(i);level.setBlock(pos,state,2|16);
            chunks.add(new net.minecraft.world.level.ChunkPos(pos));
        }
        for(var pos:chunks){
            var tag=net.minecraft.world.level.chunk.storage.ChunkSerializer.write(level,level.getChunk(pos.x,pos.z));
            for(var entry:RailTrackScan.saved(pos,tag))tracks.put(entry.pos(),entry);
        }
        var remote=level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
        h.assertTrue(!remote.hasChunkAt(far)&&tracks.size()==65,"saved rails missing");
        var view=new RailTrackView(remote,tracks);
        var route=RailExistingRoute.between(view,far.north(64),far);
        route.verify(level);
        h.assertTrue(RailEndpointSurvey.routes(view,List.of(far.north(64),far)).size()==1,"remote routing failed");
        var unknown=new net.minecraft.world.level.ChunkPos(origin.west(891));chunks.add(unknown);
        var query=new RailMapPackets.TrackQuery(UUID.randomUUID(),1,level.dimension().location(),List.copyOf(chunks));
        var received=new HashSet<BlockPos>();
        RailTrackService.request(player,query,result->{
            result.entries().forEach(t->received.add(t.pos()));
            if(result.done())h.runAfterDelay(1,()->{
                h.assertTrue(result.error().isEmpty()&&received.equals(tracks.keySet()),"incomplete track reply "+result.error());
                h.assertTrue(level.getChunkSource().getChunkNow(unknown.x,unknown.z)==null,"scanner loaded unknown terrain");
                h.succeed();
            });
        });
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void mapRadiusEditsPreserveOtherBendsAndSyncChecksAllParameters(GameTestHelper h) {
        var doc=new RailMapDocument(new CompoundTag());var points=List.of(new V(0.5,64.5,0.5),new V(.5,64.5,600.5),new V(240.5,64.5,900.5),new V(240.5,64.5,1500.5));
        var spec=new RailAlignment.Spec(1,List.of(),300,0,0,true,List.of(),List.of(),true,24);
        doc.change(new RailMapDocument.State(points,spec,12.5,6,true,true));doc.radius(2,1250,false);
        h.assertTrue(doc.radius(1)==300&&doc.radius(2)==1250,"changing one bend rewrote the other bend");
        doc.radius(1,200,false);h.assertTrue(doc.radius(1)==200&&doc.radius(2)==1250,"selected radius not retained");doc.undo();h.assertTrue(doc.radius(1)==300,"radius edit undo failed");
        doc.radius(2,450,true);h.assertTrue(doc.radius(1)==450&&doc.radius(2)==450,"apply all radii failed");
        var tag=doc.encode(h.getLevel().dimension().location().toString());var actual=tag.copy();actual.putInt("PlayerPosX",12000);actual.putBoolean("KeepExisting",true);
        h.assertTrue(RailMapDocument.matchesApplied(tag,actual),"Axiom extra fields broke route verification");actual.putFloat("RailGrade",0);h.assertTrue(!RailMapDocument.matchesApplied(tag,actual),"lost grade was not detected");actual=tag.copy();actual.getList("PathPoints",10).getCompound(1).putInt("X",900);h.assertTrue(!RailMapDocument.matchesApplied(tag,actual),"lost/moved path points were not detected");
        var restored=new RailMapDocument(tag);h.assertTrue(restored.state().equals(doc.state()),"save/apply changed alignment or settings");
        // Invalid geometry must remain serializable for return to the 3D editor.
        doc.change(doc.state().points(List.of()));var empty=doc.encode(h.getLevel().dimension().location().toString());h.assertTrue(RailMapDocument.matchesApplied(empty,empty.copy()),"empty path could not synchronize a clear operation");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void mapCacheMergesUnknownsWithoutOverwritingFreshServerSamples(GameTestHelper h) {
        var session=UUID.randomUUID();var key=new Key(-12,600,256);short[] g=new short[1089],w=new short[1089];byte[] f=new byte[1089];Arrays.fill(g,RailMapGeometry.UNKNOWN);Arrays.fill(w,RailMapGeometry.UNKNOWN);
        g[0]=70;f[0]=1;var server=new RailMapPackets.Tile(session,key,g,w,f,"");g[0]=90;g[1]=81;f[0]=f[1]=1|RailMapData.CACHE;
        var cache=new RailMapPackets.Tile(session,key,g,w,f,"");var merged=RailMapData.merge(server,cache);h.assertTrue(merged.ground()[0]==70&&merged.ground()[1]==81,"cache replaced authoritative data or failed to fill unknown");
        var late=RailMapData.merge(merged,RailMapPackets.Tile.failed(session,key,"unknown"));h.assertTrue(late.ground()[0]==70&&late.ground()[1]==81&&!RailMapData.complete(late),"unknown server reply erased cached terrain");
        g[1]=75;f[1]=1;var fresh=RailMapData.merge(merged,new RailMapPackets.Tile(session,key,g,w,f,""));h.assertTrue(fresh.ground()[1]==75&&(fresh.flags()[1]&RailMapData.CACHE)==0,"fresh server data did not replace cache");
        boolean rejected=false;try{RailMapData.merge(merged,new RailMapPackets.Tile(UUID.randomUUID(),key,g,w,f,""));}catch(IllegalArgumentException e){rejected=true;}h.assertTrue(rejected,"cache accepted another session");h.succeed();
    }
    private static ServerPlayer player(GameTestHelper h,String name,BlockPos pos) {
        var profile=new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)),name);var p=FakePlayerFactory.get(h.getLevel(),profile);p.setPos(pos.getCenter());p.setGameMode(GameType.SPECTATOR);h.getLevel().getServer().getPlayerList().getOps().add(new ServerOpListEntry(profile,2,false));return p;
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void mapCodecsRejectBadKeysAndPreserveHeightsAndSession(GameTestHelper h) {
        var id=UUID.randomUUID();var key=new Key(-4,7,4);short[] ground=new short[1089],water=new short[1089];byte[] flags=new byte[1089];
        for(int i=0;i<1089;i++){ground[i]=(short)(i%384-64);water[i]=i%3==0?RailMapGeometry.UNKNOWN:(short)64;flags[i]=(byte)(i%8);}
        var tile=new RailMapPackets.Tile(id,key,ground,water,flags,"");var b=new FriendlyByteBuf(Unpooled.buffer());
        try{RailMapPackets.Tile.CODEC.encode(b,tile);h.assertTrue(b.readableBytes()<6000,"fixed tile exceeded network budget");var copy=RailMapPackets.Tile.CODEC.decode(b);h.assertTrue(id.equals(copy.session())&&key.equals(copy.key())&&Arrays.equals(ground,copy.ground())&&Arrays.equals(water,copy.water())&&Arrays.equals(flags,copy.flags()),"map codec changed surface or session");}finally{b.release();}
        boolean invalid=false;try{new Key(0,0,2);}catch(IllegalArgumentException e){invalid=true;}h.assertTrue(invalid,"unsupported resolution accepted");h.succeed();
    }
    @GameTest(template="empty",timeoutTicks=80)
    public static void detachedDraftRoundTripMatchesConstructionAndGestureUndo(GameTestHelper h) {
        var tag=new CompoundTag();tag.putInt("PlayerPosX",900);tag.putInt("RailMapVersion",1);var doc=new RailMapDocument(tag);
        var spec=new RailAlignment.Spec(2,List.of(),300,0,27,true,List.of(new RailAlignment.Leg(false,60,300,0,0),new RailAlignment.Leg(true,0,300,30,0),new RailAlignment.Leg(false,80,300,0,0)),List.of(),true,24);
        var initial=new RailMapDocument.State(List.of(new V(-120.5,80.5,-40.5),new V(-120.5,80.5,-30.5)),spec,12,6,true,true);doc.change(initial);
        doc.beginGesture();for(int i=1;i<=20;i++){var points=new ArrayList<>(doc.state().points());points.set(0,new V(-120.5+i,80.5,-40.5));doc.change(doc.state().points(points));}doc.endGesture();doc.undo();h.assertTrue(doc.state().equals(initial),"one drag must undo as a single edit");doc.redo();var saved=doc.encode(h.getLevel().dimension().location().toString());h.assertTrue(!saved.contains("PlayerPosX"),"map route unexpectedly relocates with the player");
        var restored=new RailMapDocument(saved);h.assertTrue(restored.state().equals(doc.state()),"map route roundtrip lost parameters");
        var s=restored.state();var req=new RailRequest(s.points(),RailTerrainGameTests.template("Map",false,false,false),null,16,0,s.snap(),s.overrideGrade(),s.grade(),s.cant(),false,true,false).aligned(s.alignment());var plan=new RailPlan(req);var preview=s.path();
        for(double station=0;station<preview.length();station+=5)h.assertTrue(preview.at(station).distance(plan.path.at(station))<1e-8,"map and constructed centreline diverge");h.succeed();
    }
    @GameTest(template="empty",batch="mapQueued",timeoutTicks=600)
    public static void mapReadsGroundBelowTreeAndWaterWithoutChangingWorld(GameTestHelper h) {
        var key=new Key(760,740,1);var origin=new BlockPos(key.originX(),180,key.originZ());var level=h.getLevel();var p=player(h,"ACL_MapSurface",origin);
        for(int x=0;x<=32;x++)for(int z=0;z<=32;z++)level.setBlock(origin.offset(x,0,z),Blocks.STONE.defaultBlockState(),2|16);
        for(int y=1;y<=5;y++)level.setBlock(origin.above(y),Blocks.OAK_LOG.defaultBlockState(),2|16);level.setBlock(origin.above(6),Blocks.OAK_LEAVES.defaultBlockState(),2|16);
        var wet=origin.east(4);level.setBlock(wet.below(2),Blocks.STONE.defaultBlockState(),2|16);level.setBlock(wet.below(),Blocks.WATER.defaultBlockState(),2|16);level.setBlock(wet,Blocks.WATER.defaultBlockState(),2|16);
        RailMapService.request(p,new RailMapPackets.Request(UUID.randomUUID(),level.dimension().location(),List.of(key),false),tile->h.runAfterDelay(1,()->{
            h.assertTrue(tile.error().isEmpty(),"map surface failed: "+tile.error());h.assertTrue(tile.ground()[0]==181,"tree canopy/trunk used as terrain");h.assertTrue(tile.ground()[4]==179&&tile.water()[4]==181&&(tile.flags()[4]&2)!=0,"water surface and underwater ground conflated");h.assertTrue(level.getBlockState(origin.above()).is(Blocks.OAK_LOG)&&level.getBlockState(wet).is(Blocks.WATER),"map sampling changed the world");h.succeed();
        }));
    }
    @GameTest(template="empty",batch="mapQueued",timeoutTicks=600)
    public static void automaticMapDoesNotGenerateUnknownChunksAndCancelIsSessionScoped(GameTestHelper h) {
        var key=new Key(-480,-510,1);var pos=new BlockPos(key.originX(),100,key.originZ());var level=h.getLevel();var p=player(h,"ACL_MapUnknown",pos);var session=UUID.randomUUID();
        h.assertTrue(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null,"unknown map fixture was already loaded");
        RailMapService.request(p,new RailMapPackets.Request(session,level.dimension().location(),List.of(key),false),tile->h.runAfterDelay(1,()->{h.assertTrue(Arrays.stream(toInts(tile.ground())).allMatch(v->v==RailMapGeometry.UNKNOWN),"unknown map fabricated ground");h.assertTrue(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null,"automatic map force-loaded a chunk");h.succeed();}));
        RailMapService.request(p,new RailMapPackets.Request(UUID.randomUUID(),level.dimension().location(),List.of(),false),tile->{throw new AssertionError("empty cancellation replied");});
    }
    private static int[] toInts(short[] a){var b=new int[a.length];for(int i=0;i<a.length;i++)b[i]=a[i];return b;}
    @GameTest(template="empty",batch="mapQueued",timeoutTicks=600)
    public static void explicitRemoteMapLoadsAsynchronouslyAndHonoursPermissions(GameTestHelper h) {
        var key=new Key(-475,-510,1);var p=player(h,"ACL_MapRemote",new BlockPos(key.originX(),100,key.originZ()));var level=h.getLevel();var request=new RailMapPackets.Request(UUID.randomUUID(),level.dimension().location(),List.of(key),true);
        RailMapService.request(p,request,tile->h.runAfterDelay(1,()->{h.assertTrue(tile.error().isEmpty(),"remote map failed: "+tile.error());h.assertTrue(Arrays.stream(toInts(tile.ground())).anyMatch(v->v!=RailMapGeometry.UNKNOWN),"remote map returned no terrain");
            var outside=new Key(key.x()+144,key.z()+4,1);int cx=outside.originX()>>4,cz=outside.originZ()>>4;
            h.assertTrue(level.getChunkSource().getChunkNow(cx,cz)==null,"outside fixture already resident");
            RailMapService.request(p,new RailMapPackets.Request(UUID.randomUUID(),level.dimension().location(),List.of(outside),true),denied->h.runAfterDelay(1,()->{
                h.assertTrue(denied.error().isEmpty()&&Arrays.stream(toInts(denied.ground())).allMatch(v->v==RailMapGeometry.UNKNOWN),"outside radius was sampled");
                h.assertTrue(level.getChunkSource().getChunkNow(cx,cz)==null,"outside radius chunk was loaded before permission check");
                p.setGameMode(GameType.SURVIVAL);boolean rejected=false;try{RailMapService.request(p,request,unused->{});}catch(IllegalArgumentException e){rejected=true;}h.assertTrue(rejected,"map bypassed player authorization");h.succeed();
            }));
        }));
    }
}
