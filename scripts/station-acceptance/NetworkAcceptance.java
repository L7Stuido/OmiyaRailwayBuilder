package verification.station;
import cn.axiomroads.loft.rail.*;
import cn.axiomroads.loft.core.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.Blocks;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.util.*;

@Mod("acl36_acceptance")
public class NetworkAcceptance {
 final Minecraft mc=Minecraft.getInstance();int step,delay=80;RailMapScreen screen;RailMapScreen.Host host;
 com.moulberry.axiom.tools.path.PathTool tool;
 CompoundTag originalPole;
 Set<UUID> wiresBefore;
 de.mrjulsen.wires.graph.WireGraph wireGraph(){
  return de.mrjulsen.wires.graph.WireGraphManager.get(mc.getSingleplayerServer().overworld(),de.mrjulsen.wires.WiresApi.PAW_CATENARY_WIRES);
 }
 CompoundTag beforeSectionTest, beforeAxiom;
 java.nio.file.Path stationFile(){return java.nio.file.Path.of(System.getenv("RAIL_QA_STATION"));}
 RailAnchors builtEnds;
 void pasteAt(double x,double z)throws Exception{
  var cursor=pt(x,z);screen.mouseMoved(cursor.x(),cursor.z());shortcut(86);
 }
 RailPlan preview;BlockPos from,to;CompoundTag groupDraft;Set<BlockPos> tracked;
 void check(boolean b,String s){if(!b)throw new IllegalStateException(s);}
 public NetworkAcceptance(){NeoForge.EVENT_BUS.addListener(this::tick);NeoForge.EVENT_BUS.addListener(this::startFrame);NeoForge.EVENT_BUS.addListener(this::endFrame);}
 Object field(String s)throws Exception{var f=RailMapScreen.class.getDeclaredField(s);f.setAccessible(true);return f.get(screen);}
 void view(double x,double z,double scale)throws Exception{var f=RailMapScreen.class.getDeclaredField("view");f.setAccessible(true);f.set(screen,new RailMapGeometry.View(x,z,scale));}
 RailMapGeometry.Point pt(double x,double z)throws Exception{var m=RailMapScreen.class.getDeclaredMethod("screen",double.class,double.class);m.setAccessible(true);return (RailMapGeometry.Point)m.invoke(screen,x,z);}
 CompoundTag draft()throws Exception{var m=RailMapScreen.class.getDeclaredMethod("settings");m.setAccessible(true);return (CompoundTag)m.invoke(screen);}
 void click(String title){var b=screen.children().stream().filter(e->e instanceof Button w&&w.getMessage().getString().equals(title)).map(e->(Button)e).findFirst().orElseThrow(()->new IllegalStateException("missing "+title));check(b.visible&&b.active,"hidden/disabled "+title);screen.mouseClicked(b.getX()+2,b.getY()+2,0);screen.mouseReleased(b.getX()+2,b.getY()+2,0);}
 void screen()throws Exception{screen=(RailMapScreen)mc.screen;host=(RailMapScreen.Host)field("host");}
 void shot(String name){net.minecraft.client.Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),msg->{});System.out.println("ACL38 SHOT "+name);}
 void right(BlockPos p)throws Exception{var at=pt(p.getX()+.5,p.getZ()+.5);screen.mouseClicked(at.x(),at.z(),1);screen.mouseReleased(at.x(),at.z(),1);}
 void drag(double x,double z,double tx,double tz)throws Exception{var a=pt(x,z);var b=pt(tx,tz);screen.mouseClicked(a.x(),a.z(),0);screen.mouseDragged(b.x(),b.z(),0,b.x()-a.x(),b.z()-a.z());screen.mouseReleased(b.x(),b.z(),0);}
 CompoundTag edits()throws Exception{return draft().getCompound("RailSpanGroup").getList("Frames",10).getCompound(0);}
 void left(double x,double z)throws Exception{var at=pt(x,z);screen.mouseClicked(at.x(),at.z(),0);screen.mouseReleased(at.x(),at.z(),0);}
 void shiftDrag(double x,double z,double ex,double ez)throws Exception{var a=pt(x,z);var b=pt(ex,ez);screen.keyPressed(340,0,1);screen.mouseClicked(a.x(),a.z(),1);screen.mouseDragged(b.x(),b.z(),1,b.x()-a.x(),b.z()-a.z());screen.mouseReleased(b.x(),b.z(),1);screen.keyReleased(340,0,0);}
 CompoundTag disk()throws Exception{return NbtIo.readCompressed(java.nio.file.Path.of("config/axiom-connected-loft/rail-templates.nbt"),NbtAccounter.unlimitedHeap());}
 void checkTemplate()throws Exception{var saved=RailTemplate.load(disk().getCompound("Pole"));check(saved.seeds().size()==16&&saved.width()==6&&saved.depth()==1&&saved.pawData().size()==1,"template reload");}
 void clipboard(boolean civil)throws Exception{
  var base=RailTemplate.load(disk().getCompound("Base"));
  var region=new com.moulberry.axiom.render.regions.ChunkedBlockRegion();var nbt=new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<com.moulberry.axiom.world_modification.CompressedBlockEntity>();
  for(var part:base.seeds()){
      if(!civil)region.addBlockWithoutDirty(part.x(),part.y(),part.z(),part.state());
      else if(part.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock){
          region.addBlockWithoutDirty(0,0,0,Blocks.ANDESITE.defaultBlockState());region.addBlockWithoutDirty(0,1,0,part.state());
      }
  }
  if(!civil)for(var e:base.pawData().entrySet())nbt.put(e.getKey().asLong(),com.moulberry.axiom.world_modification.CompressedBlockEntity.compress(e.getValue(),new java.io.ByteArrayOutputStream()));
  region.dirtyAll();com.moulberry.axiom.clipboard.Clipboard.INSTANCE.setClipboard(region,nbt,List.of(),"SS43",0,false);
 }
 int offsetX=10,railHeight=1;
 void offsetClipboard(boolean real)throws Exception{
  if(real&&Boolean.getBoolean("acl.qa.offsetBase")){
   var sample=RailTemplate.load(NbtIo.readCompressed(java.nio.file.Path.of("offset-base.nbt"),NbtAccounter.unlimitedHeap()).getCompound("Base"));
   var rail=sample.seeds().stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).findFirst().orElseThrow();
   var region=new com.moulberry.axiom.render.regions.ChunkedBlockRegion();
   for(var part:sample.seeds())region.addBlockWithoutDirty(part.x(),part.y(),part.z(),part.state());
   region.dirtyAll();com.moulberry.axiom.clipboard.Clipboard.INSTANCE.setClipboard(region,new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>(),List.of(),"偏置轨基 20×5",0,false);
   offsetX=(int)(rail.x()-sample.pivot());railHeight=rail.y();return;
  }
  var track=RailTemplate.load(disk().getCompound("Base")).seeds().stream()
      .filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).findFirst().orElseThrow();
  var region=new com.moulberry.axiom.render.regions.ChunkedBlockRegion();
  region.addBlockWithoutDirty(0,0,4,Blocks.ANDESITE.defaultBlockState());
  region.addBlockWithoutDirty(19,0,0,Blocks.ANDESITE.defaultBlockState());region.addBlockWithoutDirty(19,1,0,track.state().setValue(com.simibubi.create.content.trains.track.TrackBlock.SHAPE,com.simibubi.create.content.trains.track.TrackShape.ZO));
  region.dirtyAll();com.moulberry.axiom.clipboard.Clipboard.INSTANCE.setClipboard(region,new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>(),List.of(),"偏置轨基 20×5",0,false);
 }
 void copyOverhead(RailTemplate pole)throws Exception{
  var region=new com.moulberry.axiom.render.regions.ChunkedBlockRegion();
  for(var part:pole.seeds())region.addBlockWithoutDirty(part.x(),part.y(),part.z(),part.state());
  var tags=new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<com.moulberry.axiom.world_modification.CompressedBlockEntity>();
  for(var e:pole.pawData().entrySet())tags.put(e.getKey().asLong(),com.moulberry.axiom.world_modification.CompressedBlockEntity.compress(e.getValue(),new java.io.ByteArrayOutputStream()));
  region.dirtyAll();com.moulberry.axiom.clipboard.Clipboard.INSTANCE.setClipboard(region,tags,List.of(),"SS43 独立网架",0,false);
 }
 void mix(int percent)throws Exception{
  var slider=screen.children().stream().filter(e->e instanceof AbstractSliderButton w&&w.getMessage().getString().startsWith("Xaero ")).map(e->(AbstractSliderButton)e).findFirst().orElseThrow();
  double x=slider.getX()+4+(slider.getWidth()-8)*percent/100.0;
  screen.mouseClicked(x,slider.getY()+7,0);screen.mouseReleased(x,slider.getY()+7,0);
  check((int)field("xaeroMix")==percent,"Xaero slider "+percent);
 }
 void select(double... coords)throws Exception{
  screen.keyPressed(341,0,2);
  for(int i=0;i<coords.length;i+=2)left(coords[i],coords[i+1]);
  screen.keyReleased(341,0,0);
 }
 BlockPos point(int id,int index)throws Exception{
  var t=lane(id).getList("PathPoints",10).getCompound(index);
  return new BlockPos(t.getInt("X"),t.getInt("Y"),t.getInt("Z"));
 }
 void loadDraft(CompoundTag tag)throws Exception{
  var load=RailMapScreen.class.getDeclaredMethod("openFile",CompoundTag.class);load.setAccessible(true);load.invoke(screen,tag);
  view(632,100,1.3);
 }
 @SuppressWarnings("unchecked")
 void verifyEnds(String label)throws Exception{
  var line=(List<RailPath.V>)field("polyline");
  var anchors=RailAnchors.load(draft().getCompound("RailAnchors"));
  var endPoints=List.of(line.getFirst(),line.getLast());
  var nativePoints=List.of(anchors.start().center(),anchors.end().center());
  for(int i=0;i<2;i++)check(endPoints.get(i).distance(nativePoints.get(i))<1e-5,label+" end "+i+" "+endPoints+" vs "+nativePoints);
 }
 @SuppressWarnings("unchecked")
 void checkBuiltConnector()throws Exception{
  var line=(List<RailPath.V>)field("polyline");
  double worst=0;
  for(var edge:host.civilDesign(draft()).curves){
   var from=edge.bePositions.getFirst();var to=edge.bePositions.getSecond();
   var built=((TrackBlockEntity)mc.level.getBlockEntity(from)).getConnections().get(to);
   check(built!=null,"missing built reverse connector edge");
   if(!built.primary)built=((TrackBlockEntity)mc.level.getBlockEntity(to)).getConnections().get(from);
   for(int i=0;i<=64;i++){
    var v=built.getPosition(i/64.0);var p=new RailPath.V(v.x,v.y,v.z);
    double nearest=Double.POSITIVE_INFINITY;
    for(int j=1;j<line.size();j++)nearest=Math.min(nearest,RailPath.distanceToSegment(p,line.get(j-1),line.get(j)));
    worst=Math.max(worst,nearest);
   }
  }
  check(worst<=.25,"built connector vs preview "+worst);
  System.out.printf(Locale.ROOT,"ACL43 PASS reverse native curve vs preview max %.5f blocks%n",worst);
 }
 void legacyRailPick()throws Exception{
  var original=draft();var legacy=original.copy();legacy.remove("RailTrackAxis");
  for(var value:legacy.getCompound("RailProject").getList("Routes",10))((CompoundTag)value).getCompound("Settings").remove("RailTrackAxis");
  loadDraft(legacy);right(new BlockPos(625+offsetX,-43,84));click("从此节点分岔");
  var fn=RailMapScreen.class.getDeclaredMethod("drawingOrigin");fn.setAccessible(true);
  var origin=(RailPath.V)fn.invoke(screen);
  check(Math.hypot(origin.x()-625.5-offsetX,origin.z()-84.5)<1e-5,"legacy shift ray origin "+origin);
  select(625.5+offsetX,148.5,645.5+offsetX,52.5);right(new BlockPos(630,-43,110));click("建立连接");verifyEnds("reverse legacy parents");
  // Alpha.42 saved the parent's template-baseline X/Z in the connector's pen points.
  var oldConnector=draft();oldConnector.remove("RailTrackAxis");
  for(var v:oldConnector.getList("PathPoints",10)){var n=(CompoundTag)v;n.putInt("X",n.getInt("X")-offsetX);}
  loadDraft(oldConnector);verifyEnds("reopened alpha.42 connector");
  loadDraft(original);
 }
 void open(){((RailMapAccess)tool).acl$openMap();}
 void camera(double x,double y,double z,float yaw,float pitch){var serv=mc.getSingleplayerServer();var id=mc.player.getUUID();serv.submit(()->{var pl=serv.getPlayerList().getPlayer(id);pl.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);pl.connection.teleport(x,y,z,yaw,pitch);serv.overworld().setDayTime(6000);}).join();}
 final BlockPos curveStart=new BlockPos(536,-59,222);
 final BlockPos curveMiddle=curveStart.offset(96,0,11),curveEnd=curveStart.offset(146,0,20);
 void restoreCurve()throws Exception{
  var data=TagParser.parseTag(java.nio.file.Files.readString(java.nio.file.Path.of("asymmetric-track.snbt"))).getList("Nodes",10);
  var server=mc.getSingleplayerServer();
  server.submit(()->{
   var level=server.overworld();
   for(var item:data){
    var t=(CompoundTag)item;int[] offset=t.getIntArray("Pos");var pos=curveStart.offset(offset[0],offset[1],offset[2]);
    var state=NbtUtils.readBlockState(net.minecraft.core.registries.BuiltInRegistries.BLOCK.asLookup(),t.getCompound("State"));
    level.setBlock(pos,state,3);
    var node=(TrackBlockEntity)level.getBlockEntity(pos);
    node.loadWithComponents(t.getCompound("Node"),level.registryAccess());node.setChanged();node.sendData();
   }
  }).join();
 }
 List<net.minecraft.world.phys.Vec3> nativeCenters(){
  var points=new ArrayList<net.minecraft.world.phys.Vec3>();
  for(var pair:List.of(List.of(curveMiddle,curveStart),List.of(curveEnd,curveMiddle))){
   var primary=((TrackBlockEntity)mc.level.getBlockEntity(pair.getFirst())).getConnections().get(pair.getLast());
   check(primary.primary,"primary curve fixture");
   for(int i=0;i<=2048;i++)points.add(primary.getPosition(i/2048.0));
  }
  for(var pos:List.of(curveStart,curveMiddle,curveEnd))points.add(pos.getBottomCenter());
  return points;
 }
 double curveError(RailPlan plan){
  var points=nativeCenters();double worst=0;
  for(var wire:plan.pwWires){
   if(!plan.pwNodes.get(wire.from()).catenary())continue;
   var a=plan.pwPosition(wire.from(),wire.port(),false);var b=plan.pwPosition(wire.to(),wire.toPort(),false);
   for(int i=0;i<=32;i++){
    var w=a.lerp(b,i/32.0);double nearest=Double.POSITIVE_INFINITY;
    for(var p:points)nearest=Math.min(nearest,Math.hypot(w.x-p.x,w.z-p.z));
    worst=Math.max(worst,nearest);
   }
  }
  return worst;
 }
 void removeFirst()throws Exception{click("删除");click("确认删");}
 void expectAngle(int delta,int expected)throws Exception{
  var cursor=pt(590,115);
  screen.keyPressed(340,0,1);screen.mouseScrolled(cursor.x(),cursor.z(),0,delta);
  check((int)field("angleStep")==expected,"32-way nearest heading "+field("angleStep")+" expected "+expected);
  screen.keyReleased(340,0,0);
 }
 void shortcut(int key){screen.keyPressed(341,0,2);screen.keyPressed(key,0,2);screen.keyReleased(key,0,2);screen.keyReleased(341,0,0);}
 CompoundTag lane(int id)throws Exception{
  if(draft().getCompound("RailProject").getInt("Active")==id)return draft();
  for(var entry:draft().getCompound("RailProject").getList("Routes",10)){
   var slot=(CompoundTag)entry;if(slot.getInt("Id")==id)return slot.getCompound("Settings");
  }
  throw new IllegalStateException("missing lane "+id);
 }
 void stationFixture(){
  var server=mc.getSingleplayerServer();
  server.submit(()->{
   var level=server.overworld();var state=com.simibubi.create.AllBlocks.TRACK.getDefaultState();
   for(int lane=0;lane<24;lane++)for(int z=0;z<80;z++)level.setBlock(new BlockPos(560+lane*2,-59,245+z),state,2);
  }).join();
 }
 void paintReference(){
  var server=mc.getSingleplayerServer();
  server.submit(()->{
   var level=server.overworld();
   for(int x=615;x<635;x++)for(int z=246;z<266;z++)
    level.setBlock(new BlockPos(x,-59,z),((x&1)==0?Blocks.WHITE_CONCRETE:Blocks.RED_CONCRETE).defaultBlockState(),3);
  }).join();
 }
 int xaeroRetries;
 long frameStart;boolean measureFrames;
 final List<Long> mapFrames=new ArrayList<>();
 void startFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre e){if(measureFrames)frameStart=System.nanoTime();}
 void endFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post e){if(measureFrames&&frameStart!=0)mapFrames.add(System.nanoTime()-frameStart);}
 void benchMap()throws Exception{
  var refresh=RailMapScreen.class.getDeclaredMethod("refreshNodes");refresh.setAccessible(true);
  var elapsed=new long[32];
  var cache=field("trackCache");var chunks=cache.getClass().getDeclaredField("chunks");chunks.setAccessible(true);var cold=new long[8];
  for(int i=0;i<elapsed.length;i++){
   view(607+i%5,250,i%2==0?1.8:2.3);
   long start=System.nanoTime();refresh.invoke(screen);elapsed[i]=System.nanoTime()-start;
  }
  for(int i=0;i<cold.length;i++){((Map<?,?>)chunks.get(cache)).clear();long start=System.nanoTime();refresh.invoke(screen);cold[i]=System.nanoTime()-start;}
  Arrays.sort(cold);Arrays.sort(elapsed);System.out.printf(Locale.ROOT,"ACL41 COLD p50=%.3fms%n",cold[4]/1e6);
  check(((List<?>)field("existingLines")).size()>1000,"large yard not visible");
  long start=System.nanoTime();right(curveStart);long right=System.nanoTime()-start;
  System.out.printf(Locale.ROOT,"ACL41 MAP p50=%.3fms p95=%.3fms right=%.3fms paths=%d%n",elapsed[16]/1e6,elapsed[30]/1e6,right/1e6,((List<?>)field("existingLines")).size());
 }
 void tick(ClientTickEvent.Post ev){
 if(step<0||mc.player==null||mc.level==null||delay-->0)return;
 try{
 System.out.println("ACL38 STEP "+step+" "+(host==null?"":host.feedback())+" "+(screen==null?"":field("message")));delay=18;
 switch(step++){
 case 0->{paintReference();camera(514.5,-43,8,-28,20);delay=60;}
 case 1->{
 com.moulberry.axiom.tools.ToolManager.setTool(com.moulberry.axiom.tools.path.PathTool.class);com.moulberry.axiom.tools.ToolManager.setToolSelected(true);
 tool=(com.moulberry.axiom.tools.path.PathTool)com.moulberry.axiom.tools.ToolManager.getCurrentTool();
 var t=new CompoundTag();tool.writeSettings(t);t.remove("PlayerPosX");t.remove("PlayerPosY");t.remove("PlayerPosZ");
 t.putBoolean("ConnectedLoftRail",true);t.putInt("ConnectedLoftShape",2);t.putInt("CurveType",4);t.putBoolean("RailSeparatePoles",true);t.putBoolean("RailWires",true);t.putBoolean("RailTerrainAdaptive",false);t.putBoolean("RailClearVegetation",false);t.putBoolean("RailRepair",false);t.putFloat("RailSpan",16);t.putInt("RailPoleHeight",0);
 var pts=new ListTag();for(int z:new int[]{20,100}){var p=new CompoundTag();p.putInt("X",524);p.putInt("Y",-59);p.putInt("Z",z);pts.add(p);}t.put("PathPoints",pts);tool.loadSettings(t);open();}
 case 70->{
  screen();click("股道");offsetClipboard(true);click("保存单线轨基");click("网架");
  copyOverhead(RailTemplate.load(NbtIo.readCompressed(java.nio.file.Path.of("offset-base.nbt"),NbtAccounter.unlimitedHeap()).getCompound("Pole")));click("保存剪贴板网架");click("股道");
  var station=NbtIo.readCompressed(stationFile(),NbtAccounter.unlimitedHeap());loadDraft(station);click("全工程");
  var civil=host.civilDesign(lane(0));var center=civil.path.at(civil.path.length()/2);
  mc.options.renderDistance().set(14);mc.getSingleplayerServer().submit(()->mc.getSingleplayerServer().getPlayerList().setViewDistance(14)).join();
  camera(center.x(),center.y()+28,center.z(),0,45);delay=130;
 }
 case 71->{click("新建轨道");click("预览设计网架");if(field("draftOverhead")==null)throw new IllegalStateException("七股预览按钮："+field("message"));
  check(field("draftOverhead") instanceof RailPlan p&&!p.pwWires.isEmpty(),"seven-track design "+field("message"));click("三维总览");delay=20;}
 case 72->{shot("35-seven-design");click("返回二维图");click("① 铺所选轨道及轨基");delay=120;}
 case 73->{
  check(host.feedback().contains("7 条路径"),"seven civil "+field("message")+" "+host.feedback());
  var before=field("draftOverhead");click("预览设计网架");
  check(field("draftOverhead") instanceof RailPlan post&&post!=before&&!post.pwWires.isEmpty(),"post-build design "+field("message"));
  click("② 勘测实轨网架");delay=25;}
 case 74->{preview=host.checkedPlan();check(draft().contains("RailExisting")&&preview!=null&&!preview.pwWires.isEmpty(),"seven survey "+field("message")+" "+host.feedback());System.out.println("ACL47 max wire "+preview.pwWires.stream().mapToDouble(w->preview.pwPosition(w.from(),w.port(),false).distanceTo(preview.pwPosition(w.to(),w.toPort(),false))).max().orElseThrow());System.out.println("ACL47 seven survey "+preview.conflictMessage()+" "+preview.conflicts().stream().limit(16).toList()+" "+host.feedback());shot("36-seven-survey");wiresBefore=mc.getSingleplayerServer().submit(()->wireGraph().getEdges().stream().map(e->e.getId()).collect(java.util.stream.Collectors.toSet())).join();click("施工");delay=120;}
 case 75->{check(!host.feedback().contains("未完成")&&host.feedback().contains("已铺设"),"seven overhead "+host.feedback()+" "+field("message"));
  var server=mc.getSingleplayerServer();
  server.submit(()->{
   var graph=wireGraph();var added=graph.getEdges().stream().filter(e->!wiresBefore.contains(e.getId())).toList();
   check(added.size()==preview.pwWires.size(),"placed wire count "+added.size());
   var ids=new HashSet<UUID>();
   for(var edge:added){ids.add(edge.getNodeAId());ids.add(edge.getNodeBId());check(graph.getCollisionById(edge.getId()).isPresent(),"missing wire collision");}
   check(ids.size()==preview.pwNodes.size(),"actual connected nodes "+ids.size()+" expected "+preview.pwNodes.size());
   for(var id:ids){
    var pos=((de.mrjulsen.wires.graph.data.node.BlockConnectorNodeData)graph.getNode(id).getData()).getPos();
    check(server.overworld().getBlockEntity(pos) instanceof de.mrjulsen.wires.block.WireConnectorBlockEntity,"missing native connector "+pos);
   }
   return true;
  }).join();
  System.out.println("ACL47 seven overhead "+host.feedback()+" wires="+preview.pwWires.size());
  shot("37-seven-built");screen.onClose();if(com.moulberry.axiom.editor.EditorUI.isActive())com.moulberry.axiom.editor.EditorUI.disable();camera(548,-29,-2353,-110,26);delay=40;}
 case 76->{shot("38-seven-world");System.out.println("ACL38 PASS COMPLETE seven tracks");step=-1;mc.stop();}
 case 2->{if(System.getenv("RAIL_QA_STATION_ONLY")!=null){step=70;break;}screen();view(529,60,2.35);click("网架");click("从已存轨基提取网架");checkTemplate();clipboard(false);click("保存剪贴板网架");checkTemplate();}
 case 3->{originalPole=disk().getCompound("Pole").copy();shot("01-saved-overhead");click("股道");clipboard(true);click("保存单线轨基");check(RailTemplate.load(disk().getCompound("Base")).seeds().size()==2,"single track template");step=30;}
 case 30->{step=4;shot("02-track-editor");click("平行复制");view(526,60,2.35);click("预览设计网架");check(field("draftOverhead") instanceof RailPlan planned&&!planned.pwWires.isEmpty(),"design wires "+field("message"));click("三维总览");delay=24;}
 case 4->{shot("03-network-preview");click("返回二维图");click("① 铺所选轨道及轨基");delay=100;}
 case 5->{check(host.feedback().contains("完成")||host.feedback().contains("已铺设"),"civil "+host.feedback()+" "+field("message"));tracked=new HashSet<>();for(int x=522;x<=532;x++)for(int y=-60;y<=-56;y++)for(int z=19;z<=101;z++){var at=new BlockPos(x,y,z);if(mc.level.getBlockEntity(at) instanceof TrackBlockEntity)tracked.add(at);}
 check(tracked.size()>=8,"missing track");click("② 勘测实轨网架");delay=30;}
 case 6->{preview=host.checkedPlan();check(preview!=null&&!preview.hasConflicts()&&!preview.pwWires.isEmpty(),"survey "+host.feedback()+" "+field("message"));view(526,60,2.35);var at=preview.path.at(32);left(at.x(),at.z());check((int)field("frameIndex")==2,"frame pick");click("架宽 +1");check(preview.blocks.size()<host.checkedPlan().blocks.size(),"wider frame must gain physical beam cells");check(edits().getInt("Width")==1,"frame width "+field("message")+" "+host.feedback());shot("04-frame-width");}
 case 7->{var at=host.checkedPlan().path.at(32);shiftDrag(at.x(),at.z(),at.x(),at.z()+2);check(edits().getInt("Along")==2,"frame drag "+field("message"));click("股道");click("② 勘测实轨网架");check(draft().getCompound("RailProject").getList("Routes",10).size()==2&&edits().getInt("Along")==2,"repeat survey should keep frame edits and slot count");click("三维预览");delay=24;}
 case 8->{shot("05-survey-3d");click("返回二维图");preview=host.checkedPlan();click("施工");delay=120;}
 case 9->{check(tracked.stream().allMatch(at->mc.level.getBlockEntity(at) instanceof TrackBlockEntity),"lost original rails");
 check(preview.pwNodes.keySet().stream().allMatch(at->mc.level.getBlockEntity(at)!=null),"missing real PW network "+host.feedback());check(host.feedback().contains("完成")||host.feedback().contains("已铺设"),"build reply "+host.feedback());click("股道");removeFirst();check(draft().getCompound("RailProject").getList("Routes",10).isEmpty()&&draft().getCompound("RailProject").getCompound("Surveys").isEmpty(),"obsolete overhead survey");
 click("新建轨道");check(draft().getCompound("RailProject").getInt("Active")==0,"reuse freed lane ID");screen.onClose();delay=20;}
 case 10->{shot("06-built-overhead");mc.getSingleplayerServer().submit(()->mc.getSingleplayerServer().overworld().setBlock(new BlockPos(625,-56,20),Blocks.STONE.defaultBlockState(),3)).join();camera(584,-43,20,0,22);var t=new CompoundTag();tool.writeSettings(t);t.remove("RailProject");t.remove("RailExisting");t.remove("RailSpanGroup");t.remove("RailAnchors");t.remove("PlayerPosX");t.remove("PlayerPosY");t.remove("PlayerPosZ");t.put("PathPoints",new ListTag());tool.loadSettings(t);open();delay=30;step=40;}
 case 40->{screen();offsetClipboard(false);click("保存单线轨基");var base=RailTemplate.load(disk().getCompound("Base"));
  check(base.width()==20&&base.depth()==5,"offset clipboard");
  view(632,100,1.3);click("新建轨道");left(625.5,20.5);left(625.5,84.5);left(625.5,180.5);
  click("新建轨道");left(645.5,20.5);left(645.5,52.5);
  check(lane(0).getDouble("RailLaneY")==-54&&lane(1).getDouble("RailLaneY")==-54,"P1 surface at raised block and shared second lane "+lane(0).get("RailLaneY")+" / "+lane(1).get("RailLaneY"));
  legacyRailPick();
  if(Boolean.getBoolean("acl.qa.offsetBase")){
   offsetClipboard(true);click("保存单线轨基");base=RailTemplate.load(disk().getCompound("Base"));
   check(base.width()==5&&base.depth()==20&&base.seeds().size()==161,"real XO bed dimensions "+base.width()+"x"+base.depth());
   var rail=base.seeds().stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).findFirst().orElseThrow();
   check(rail.x()==2&&rail.z()==0&&rail.state().getValue(com.simibubi.create.content.trains.track.TrackBlock.SHAPE)==com.simibubi.create.content.trains.track.TrackShape.ZO,"normalized reference rail");
   click("网架");
   var fixture=NbtIo.readCompressed(java.nio.file.Path.of("offset-base.nbt"),NbtAccounter.unlimitedHeap());
   if(fixture.contains("Pole")){
    var pole=RailTemplate.load(fixture.getCompound("Pole"));
    copyOverhead(pole);
    click("保存剪贴板网架");var reread=RailTemplate.load(disk().getCompound("Pole"));
    check(reread.seeds().size()==pole.seeds().size()&&reread.pawData().equals(pole.pawData()),"SS43 overhead clipboard roundtrip");
   }
   var savedPole=disk().getCompound("Pole");click("从已存轨基提取网架");
   check(field("message").toString().contains("已使用已保存网架")&&disk().getCompound("Pole").equals(savedPole),"existing pole fallback "+field("message"));click("股道");
  }
  click("基准方向  K00");int x=(int)field("panel")/2;screen.mouseClicked(x+18,191,0);screen.mouseReleased(x+18,191,0);
  click("基准方向  K32");select(625.5,20.5,625.5,52.5,645.5,20.5);
  check(((Set<?>)field("selection")).size()==3,"three selected "+field("message"));
 }
 case 41->{shot("18-group-selection");var start=point(0,0);var other=point(1,0);
  for(int sign:new int[]{1,-1}){
   screen.keyPressed(342,0,4);shiftDrag(625.5,20.5,625.5+4*sign,22.5);screen.keyReleased(342,0,0);
   check(point(0,0).equals(start.offset(3*sign,0,3))&&point(1,0).equals(other.offset(3*sign,0,3)),"K32 constrained group "+sign+" "+field("message"));
   check(lane(0).getList("PathPoints",10).size()==4&&point(0,1).equals(start.offset(3*sign,0,35)),"automatic node drag");
   shortcut(90);check(point(0,0).equals(start)&&point(1,0).equals(other)&&lane(0).getList("PathPoints",10).size()==3,"atomic group undo");
   if(sign==1)select(625.5,20.5,625.5,52.5,645.5,20.5);
  }
  select(625.5,180.5,645.5,52.5);shiftDrag(625.5,180.5,625.5,84.5);
  check(point(0,2).getZ()==180&&point(1,1).getZ()==52&&(int)field("invalidLane")>=0,"invalid group rollback");
  screen.keyPressed(256,0,0);click("编辑 1 股");view(632,100,1.3);
  right(new BlockPos(625,-43,84));
 }
 case 42->{shot("19-offset-p2-menu");click("从此节点分岔");left(614.5,160.5);
  var anchor=RailAnchors.load(draft().getCompound("RailAnchors")).start();
  check(anchor!=null&&anchor.junction()&&anchor.pos().getX()==625&&anchor.pos().getZ()==84,"offset P2 branch "+field("message"));
  select(645.5,52.5,625.5,148.5);
  check(draft().getCompound("RailProject").getList("Routes",10).size()==2,"second click changed draft");
  right(new BlockPos(630,-43,110));
 }
 case 43->{shot("20-cross-lane-menu");click("建立连接");
  var project=draft().getCompound("RailProject");
  check(project.getCompound("Parents").getInt("3")==1&&project.getCompound("EndParents").contains("3")&&project.getCompound("EndParents").getInt("3")==0&&RailAnchors.load(draft().getCompound("RailAnchors")).end()!=null,"cross-lane endpoint/marker "+field("message"));
  shortcut(90);check(!draft().getCompound("RailAnchors").contains("End"),"undo link");
  select(625.5,180.5);click("编辑 2 股");select(645.5,52.5);
  right(new BlockPos(630,-43,110));
  check(field("message").toString().contains("第 1 股"),"receiving end preview "+field("message"));step=46;
 }
 case 46->{shot("22-receiving-end");click("建立连接");
  check(lane(0).getList("PathPoints",10).size()==4&&point(0,3).getZ()==212,"through track extension "+field("message"));
  shortcut(90);check(lane(0).getList("PathPoints",10).size()==3&&draft().getCompound("RailProject").getList("Routes",10).size()==2,"undo both turnout and lead");
  shortcut(89);verifyEnds("reverse new connector");
  var stable=draft().copy();var index=field("selected");
  screen.keyPressed(261,0,0);screen.keyReleased(261,0,0);
  check(draft().equals(stable)&&field("selected").equals(index)&&!field("message").toString().isBlank(),"Delete changed linked draft or selection");
  step=47;
 }
 case 47->{shot("23-reverse-connector");click("编辑 1 股");view(632,100,1.3);
  right(new BlockPos(625,-43,84));click("从此节点分岔");left(638.5,161.5);
  check(draft().getCompound("RailProject").getInt("Active")==4,"second branch "+field("message"));
  click("编辑 1 股");var before=draft();var broken=before.copy();broken.remove("RailLaneY");var controls=broken.getList("PathPoints",10);
  // Use a three-point parent with a fourth, over-steep free endpoint.
  var tail=controls.getCompound(3);tail.putInt("Y",point(0,2).getY()+25);
  loadDraft(broken);click("点");click("下一点");click("下一点");click("下一点");check((int)field("selected")==3,"select over-steep P4");click("删除");
  check(draft().getList("PathPoints",10).size()==3,"repair over-steep P4 "+field("message"));
  shortcut(90);check(draft().getList("PathPoints",10).getCompound(3).getInt("Y")==tail.getInt("Y"),"undo P4");
  loadDraft(before);click("股道");
  var heightBox=screen.children().stream().filter(e->e instanceof EditBox b&&b.getMessage().getString().equals("轨面 Y")).map(e->(EditBox)e).findFirst().orElseThrow();
  heightBox.setValue("-52");click("统一轨面高度");
  for(int id=0;id<5;id++)check(lane(id).getDouble("RailLaneY")==-52,"change shared height "+field("message"));
  shortcut(90);check(lane(3).getDouble("RailLaneY")==-54,"undo shared height");click("编辑 4 股");click("① 铺所选轨道及轨基");delay=120;step=44;
 }
 case 44->{check(host.feedback().contains("5 条路径"),"offset civil "+host.feedback()+" "+field("message"));
  for(int z:new int[]{84,180})check(mc.level.getBlockEntity(new BlockPos(625,-54,z)) instanceof TrackBlockEntity node&&node.getConnections().size()==(z==84?4:3),"shared junction "+z);
  if(Boolean.getBoolean("acl.qa.offsetBase")){
   var pos=point(0,0);for(int dx=-3;dx<=3;dx++){
    var sample=new BlockPos(625+dx,-54-railHeight,40);
    check(mc.level.getBlockState(sample).is(Blocks.COBBLESTONE)==(Math.abs(dx)<=2),"actual ballast width at "+sample);
   }
  }
  for(int id=0;id<5;id++){
   for(var edge:host.civilDesign(lane(id)).curves){
    var actual=((TrackBlockEntity)mc.level.getBlockEntity(edge.bePositions.getFirst())).getConnections().get(edge.bePositions.getSecond());
    check(actual!=null&&Math.abs(actual.starts.getFirst().y+54)<1e-6&&Math.abs(actual.starts.getSecond().y+54)<1e-6,"physical rail height, lane "+id);
   }
  }
  System.out.println("ACL45 PASS P1 surface -55, native rail -54, five paths");
  checkBuiltConnector();System.out.println("ACL42 PASS offset P2, cross-lane endpoint, K32 axes, group undo and rollback "+host.feedback());
  shot("21-offset-turnouts");click("施工撤销");delay=60;step=60;
 }
 case 60->{
  beforeSectionTest=draft();var empty=draft();empty.remove("RailProject");empty.remove("RailAnchors");empty.remove("RailExisting");empty.remove("RailLaneY");
  empty.put("PathPoints",new ListTag());loadDraft(empty);click("股道");view(594,91,2.1);
  click("新建轨道");left(580.5,24.5);left(604.5,144.5);
  click("新建轨道");left(572.5,24.5);left(596.5,144.5);
  click("编辑 1 股");view(594,91,2.1);
  shortcut(65);var selected=(Set<?>)field("selection");
  check(selected.size()>2,"Ctrl+A missed automatic nodes");
  var initial=host.path(lane(0));var grip=initial.at(initial.trackStations().get(1));
  var cursor=pt(grip.x(),grip.z());var aim=pt(grip.x()-2.4,grip.z());
  screen.keyPressed(87,0,0);screen.keyReleased(87,0,0);screen.keyPressed(340,0,1);
  screen.mouseClicked(cursor.x(),cursor.z(),1);screen.mouseDragged(aim.x(),aim.z(),1,aim.x()-cursor.x(),aim.z()-cursor.z());
  screen.mouseMoved(aim.x(),aim.z());step=65;break;
 }
 case 65->{
  var path=host.path(lane(0));var grip=path.at(path.trackStations().get(1));var aim=pt(grip.x()-2.4,grip.z());
  shot("33-spacing-guide");screen.mouseReleased(aim.x(),aim.z(),1);screen.keyReleased(340,0,0);
  var moved=host.path(lane(0));var target=host.path(lane(1));
  var d=moved.at(0).sub(target.at(0));var t=target.frame(0,0,0,false,0).tangent();
  double spacing=Math.abs(d.x()*t.z()-d.z()*t.x());
  check(Math.abs(spacing-5)<1e-5&&Math.abs(moved.length()-path.length())<1e-5&&lane(0).getList("PathPoints",10).size()==2,"rigid spacing "+spacing+" "+field("message"));
  check(((Set<?>)field("selection")).size()>2,"lost full selection after move");
  System.out.println("ACL47 rigid spacing "+spacing+" points=2, length="+moved.length());shortcut(90);
  screen.keyPressed(87,0,0);screen.keyReleased(87,0,0);if(!((Set<?>)field("selection")).isEmpty())screen.keyPressed(256,0,0);
  step=61;left(604.5,144.5);screen.keyPressed(261,0,0);
  var cropped=host.path(lane(0));var tip=cropped.at(cropped.length());
  check(Math.hypot(tip.x()-598.5,tip.z()-114.5)<.001,"automatic node becomes endpoint "+tip+" "+field("message"));
  shortcut(90);check(point(0,1).getZ()==144,"undo trim");shortcut(89);view(594,91,2.1);
 }
 case 61->{shot("30-trim-end");select(586.5,54.5,598.5,114.5,578.5,54.5,590.5,114.5);
  shortcut(67);pasteAt(630.5,54.5);
  check(draft().getCompound("RailProject").getList("Routes",10).size()==3,"two pasted lanes "+field("message"));
  var first=host.path(lane(2));var other=host.path(lane(3));check(Math.abs(first.at(0).x()-630.5)<.001&&Math.abs(other.at(0).x()-622.5)<.001,"copied selected span and relative separation");
  shortcut(90);check(draft().getCompound("RailProject").getList("Routes",10).size()==1,"one undo for paste");view(594,91,2.1);
  select(584.5,84.5,598.5,114.5);right(new BlockPos(591,-54,100));click("建立连接");
  check(draft().getCompound("RailAnchors").contains("End"),"interior to inward terminal "+field("message"));
  shortcut(90);view(594,91,2.1);select(598.5,114.5,584.5,84.5);right(new BlockPos(591,-54,100));click("建立连接");
  check(draft().getCompound("RailAnchors").contains("End"),"reversed selection "+field("message"));
  builtEnds=RailAnchors.load(draft().getCompound("RailAnchors"));
  view(600,102,3.2);select(598.5,114.5,584.5,84.5);
  System.out.println("ACL46 selected crossover "+field("selection"));
  shortcut(67);pasteAt(628.5,114.5);
  check(draft().getCompound("RailProject").getInt("Active")==3&&lane(3).getList("PathPoints",10).size()==2,"one curved section pasted "+field("message"));
  var original=host.path(lane(2));var copy=host.path(lane(3));double worst=0;
  for(int i=0;i<=200;i++)worst=Math.max(worst,copy.at(copy.length()*i/200).distance(original.at(original.length()*i/200).add(new RailPath.V(30,0,0))));
  check(worst<.015,"crossover copy drift "+worst);
  System.out.println("ACL46 copied crossover maximum error "+worst);
 }
 case 62->{shot("31-pasted-crossover");view(593,91,2.1);click("新建轨道");left(564.5,24.5);left(588.5,144.5);
  click("编辑 2 股");view(593,91,2.1);select(570.5,54.5,584.5,84.5);right(new BlockPos(578,-59,70));click("建立连接");
  check(draft().getCompound("RailProject").getInt("Active")==5,"second diagonal crossover "+field("message"));click("全工程");
  click("① 铺所选轨道及轨基");delay=130;}
 case 63->{check(host.feedback().contains("6 条路径"),"crossover/copy construction "+host.feedback()+" "+field("message"));
  for(var anchor:List.of(builtEnds.start(),builtEnds.end()))check(mc.level.getBlockEntity(anchor.pos()) instanceof TrackBlockEntity node&&node.getConnections().size()==(anchor.pos().getX()==584?4:3),"native crossover junction "+anchor.pos());
  var second=RailAnchors.load(lane(5).getCompound("RailAnchors"));
  check(mc.level.getBlockEntity(second.start().pos()) instanceof TrackBlockEntity third&&third.getConnections().size()==3,"other outer turnout");
  for(var edge:host.civilDesign(lane(3)).curves)check(((TrackBlockEntity)mc.level.getBlockEntity(edge.bePositions.getFirst())).getConnections().containsKey(edge.bePositions.getSecond()),"pasted curve built");
  System.out.println("ACL46 PASS trimmed, copied, two selection orders, 3/4/3 native turnout connections: "+host.feedback());shot("32-built-crossover");click("施工撤销");delay=60;}
 case 64->{loadDraft(beforeSectionTest);step=45;}
 case 45->{removeFirst();removeFirst();var original=RailTemplate.load(originalPole);
  copyOverhead(original);
  click("网架");click("保存剪贴板网架");click("股道");clipboard(true);click("保存单线轨基");
  click("基准方向  K32");int x=(int)field("panel")/2;screen.mouseClicked(x,199,0);screen.mouseReleased(x,199,0);click("基准方向  K00");step=11;}
 case 11->{screen();view(584,90,1.18);click("新建轨道");left(584.5,20.5);screen.keyPressed(340,0,1);var p=pt(584,80);screen.mouseScrolled(p.x(),p.z(),0,1);screen.mouseScrolled(p.x(),p.z(),0,-1);left(587.5,180.5);screen.keyReleased(340,0,0);check(draft().getList("PathPoints",10).size()==2&&draft().getList("PathPoints",10).getCompound(1).getInt("X")==584,"shift axis "+field("message"));
 click("平行复制");check(lane(0).getDouble("RailLaneY")==lane(1).getDouble("RailLaneY")&&lane(1).contains("RailLaneY"),"parallel shared rail height");click("编辑 2 股");view(584,100,1.1);shiftDrag(589.5,180.5,590.5,180.5);check(draft().getList("PathPoints",10).getCompound(1).getInt("X")==590,"node drag");shiftDrag(590.5,180.5,589.5,180.5);view(585,100,1.1);click("编辑 1 股");}
 case 12->{view(587,100,1.1);right(new BlockPos(584,-43,84));}
 case 13->{shot("07-branch-menu");click("从此节点分岔");left(574.5,158.5);check(draft().getCompound("RailAnchors").getCompound("Start").contains("Through"),"draft branch "+field("message"));view(587,100,1.25);screen.keyPressed(341,0,2);left(584.5,52.5);left(589.5,148.5);screen.keyReleased(341,0,0);check(!draft().getCompound("RailAnchors").contains("End"),"second click built link");right(new BlockPos(589,-43,148));click("建立连接");check(draft().getCompound("RailAnchors").contains("End"),"ctrl link "+field("message"));click("全工程");camera(617,-8,34,29,22);}
 case 14->{click("编辑 1 股");view(587,100,1.25);
 var old=lane(2).getCompound("RailAnchors").copy();var cross=lane(3).getCompound("RailAnchors").copy();
 shiftDrag(584.5,180.5,582.5,180.5);
 check(!old.equals(lane(2).getCompound("RailAnchors"))&&!cross.equals(lane(3).getCompound("RailAnchors")),"linked geometry "+field("message"));
 var updated=lane(2).getCompound("RailAnchors").copy();click("编辑 2 股");shortcut(90);
 check(old.equals(lane(2).getCompound("RailAnchors"))&&cross.equals(lane(3).getCompound("RailAnchors")),"undo after lane switch");
 shortcut(89);check(updated.equals(lane(2).getCompound("RailAnchors")),"redo linked geometry");
 var stable=lane(0).getList("PathPoints",10).copy();shiftDrag(582.5,180.5,584.5,21.5);
 check(stable.equals(lane(0).getList("PathPoints",10))&&(int)field("invalidLane")>=0,"invalid edit rollback "+field("message"));
 click("全工程");step=33;}
 case 33->{step=15;shot("16-rebound-project");shot("08-bezier-link");click("三维总览");delay=20;}
 case 15->{beforeAxiom=draft();shot("09-3d-tracks");click("在 Axiom 中查看");delay=40;}
 case 16->{check(com.moulberry.axiom.editor.EditorUI.isActive(),"Axiom viewport");shot("10-axiom-network");var old=beforeAxiom.copy();old.remove("RailProject");old.put("PathPoints",new ListTag());tool.loadSettings(old);open();delay=20;}
 case 17->{screen();var restored=draft();
  for(var key:beforeAxiom.getAllKeys())if(!Objects.equals(beforeAxiom.get(key),restored.get(key)))System.out.println("ACL47 restore diff "+key+" before "+beforeAxiom.get(key)+" after "+restored.get(key));
  check(restored.equals(beforeAxiom),"Axiom return lost draft");shortcut(90);check(!draft().equals(beforeAxiom),"Axiom return lost undo");shortcut(89);check(draft().equals(beforeAxiom),"Axiom return redo");click("① 铺所选轨道及轨基");delay=120;}
 case 18->{check(host.feedback().contains("4 条路径"),"turnout batch "+host.feedback()+" "+field("message"));int total=0;
 for(int x=570;x<=594;x++)for(int z=16;z<=182;z++)for(int y=-61;y<0;y++){if(mc.level.getBlockEntity(new BlockPos(x,y,z)) instanceof TrackBlockEntity node&&node.getConnections().size()==3)total++;}
 check(total==3,"native three-way junctions "+total);
 click("股道");click("删除");check(field("message").toString().contains("1、3、4"),"linked deletion "+field("message"));step=31;}
 case 31->{step=19;shot("11-delete-lane");click("确认删");shortcut(90);
 check(draft().getCompound("RailProject").getList("Routes",10).size()==3,"cascade undo");shortcut(89);
 check(draft().getCompound("RailProject").getInt("Active")==1&&draft().getCompound("RailProject").getList("Routes",10).isEmpty(),"surviving independent route");
 removeFirst();check(draft().getList("PathPoints",10).isEmpty(),"clear last lane");
 view(590,100,1.25);click("新建轨道");left(570.5,56.5);left(590.5,120.5);expectAngle(1,2);expectAngle(-1,1);
 left(570.5,56.5);expectAngle(1,18);expectAngle(-1,17);
 click("基准方向  K00");int x=(int)field("panel")/2;screen.mouseClicked(x+25,173,0);screen.mouseReleased(x+25,173,0);
 check(draft().getCompound("RailProject").getInt("BaseK")==64,"east dial");}
 case 19->{shot("12-direction-dial");removeFirst();camera(610,-27,200,0,36);restoreCurve();stationFixture();delay=100;}
 case 20->{view(609,250,.85);mix(0);step=50;delay=80;}
 case 50->{shot("24-xaero-0");mix(50);delay=180;}
 case 51->{shot("25-xaero-50");mix(100);delay=20;}
 case 52->{
  var tiles=field("tiles");var cached=tiles.getClass().getDeclaredMethod("overlay",RailMapGeometry.Key.class);cached.setAccessible(true);
  int textures=0;for(var key:(List<?>)field("colorTiles"))if(cached.invoke(tiles,key)!=null)textures++;
  check(textures>0,"no Xaero surface color tiles");System.out.println("ACL44 PASS Xaero color tiles "+textures);
  var overlays=tiles.getClass().getDeclaredField("overlays");overlays.setAccessible(true);
  var key=new RailMapGeometry.Key(Math.floorDiv(624,128),Math.floorDiv(250,128),4);
  var layer=((Map<?,?>)overlays.get(tiles)).get(key);check(layer!=null,"1m overlay missing");
  var colors=layer.getClass().getDeclaredMethod("colors");colors.setAccessible(true);
  int[] data=(int[])colors.invoke(layer);int i=Math.floorMod(250,128)*128+Math.floorMod(624,128);
  check(mc.level.getBlockState(new BlockPos(624,-59,250)).is(Blocks.WHITE_CONCRETE)&&mc.level.getBlockState(new BlockPos(625,-59,250)).is(Blocks.RED_CONCRETE),"stripe reference in client world");
  if((data[i]==0||data[i+1]==0||data[i]==data[i+1])&&xaeroRetries++<12){step=52;delay=60;break;}
  check(data[i]!=0&&data[i+1]!=0&&data[i]!=data[i+1]&&data[i]==data[i+2],"adjacent 1m stripes: "+Integer.toHexString(data[i])+" "+Integer.toHexString(data[i+1])+" "+Integer.toHexString(data[i+2]));
  check(((List<RailMapGeometry.Key>)field("visible")).getFirst().step()==16,"16m contours");
  System.out.printf("ACL45 PASS 1m stripes %08x %08x, 16m contours%n",data[i],data[i+1]);
  shot("26-xaero-100");view(618,255,4);delay=40;}
 case 53->{shot("29-xaero-one-metre");mix(65);view(609,250,2.3);measureFrames=true;delay=25;step=21;}
 case 21->{measureFrames=false;Collections.sort(mapFrames);check(mapFrames.size()>2,"render timing");
 System.out.printf(Locale.ROOT,"ACL41 RENDER n=%d p50=%.3fms p95=%.3fms%n",mapFrames.size(),mapFrames.get(mapFrames.size()/2)/1e6,mapFrames.get(mapFrames.size()*95/100)/1e6);
 benchMap();view(609,229,2.3);shot("13-existing-rails");view(585,215,12);step=32;delay=25;}
 case 32->{step=22;check(((List<?>)field("existingLines")).stream().anyMatch(line->((List<?>)line).size()>16),"offscreen endpoints");view(609,229,2.3);check(!((List<?>)field("existingLines")).isEmpty(),"grey native rail layer");
 right(curveEnd);click("设为补网起点");right(curveStart);click("至此预览补网");delay=35;}
 case 22->{var plan=host.checkedPlan();check(plan!=null&&!plan.pwWires.isEmpty(),"reverse survey "+field("message")+" "+host.feedback());
 double err=curveError(plan);System.out.println("ACL40 REVERSE WIRE ERROR "+err);check(err<=.75,"reverse drift "+err);
 view(609,229,2.3);right(curveStart);click("设为补网起点");right(curveEnd);click("至此预览补网");delay=35;}
 case 23->{var plan=host.checkedPlan();check(plan!=null&&!plan.pwWires.isEmpty(),"forward curve survey "+field("message"));
 double err=curveError(plan);System.out.println("ACL40 FORWARD WIRE ERROR "+err);check(err<=.75,"forward drift "+err);
 check(!plan.contactSpans.isEmpty()&&(int)field("spanIndex")>=0,"span measurements");
 var labelMethod=RailMapScreen.class.getDeclaredMethod("spanLabel");labelMethod.setAccessible(true);
 String label=(String)labelMethod.invoke(screen);check(!label.contains("未测"),"missing measured deck "+label);
 System.out.println("ACL41 SPAN "+label);
 shot("14-curve-survey");preview=plan;click("三维总览");click("下一跨");click("最大偏差跨");delay=16;step=34;}
 case 34->{step=24;shot("17-span-inspection");click("返回二维图");click("施工");delay=110;}
 case 24->{check(host.feedback().contains("完成")||host.feedback().contains("已铺设"),"curve build "+host.feedback());
 check(preview.pwNodes.keySet().stream().allMatch(at->mc.level.getBlockEntity(at)!=null),"missing placed nodes");screen.onClose();
 if(com.moulberry.axiom.editor.EditorUI.isActive())com.moulberry.axiom.editor.EditorUI.disable();
 camera(573,-27,186,-30,35);delay=32;}
 case 25->{shot("15-built-curve");if(System.getenv("RAIL_QA_STATION")!=null){open();step=70;break;}System.out.println("ACL38 PASS COMPLETE tracks="+tracked.size()+" curveNodes="+preview.pwNodes.size()+" curveWires="+preview.pwWires.size()+" turnouts=3");step=-1;mc.stop();}

 }
 }catch(Throwable t){System.out.println("ACL38 FAIL "+step+" "+t);t.printStackTrace();step=-1;mc.stop();}
 }
}
