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
 RailPlan preview;BlockPos from,to;CompoundTag groupDraft;Set<BlockPos> tracked;
 void check(boolean b,String s){if(!b)throw new IllegalStateException(s);}
 public NetworkAcceptance(){NeoForge.EVENT_BUS.addListener(this::tick);}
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
 void open(){((RailMapAccess)tool).acl$openMap();}
 void camera(double x,double y,double z,float yaw,float pitch){var serv=mc.getSingleplayerServer();var id=mc.player.getUUID();serv.submit(()->{var pl=serv.getPlayerList().getPlayer(id);pl.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);pl.connection.teleport(x,y,z,yaw,pitch);serv.overworld().setDayTime(6000);}).join();}
 void tick(ClientTickEvent.Post ev){
 if(step<0||mc.player==null||mc.level==null||delay-->0)return;
 try{
 System.out.println("ACL38 STEP "+step+" "+(host==null?"":host.feedback())+" "+(screen==null?"":field("message")));delay=18;
 switch(step++){
 case 0->{camera(514.5,-43,8,-28,20);delay=60;}
 case 1->{
 com.moulberry.axiom.tools.ToolManager.setTool(com.moulberry.axiom.tools.path.PathTool.class);com.moulberry.axiom.tools.ToolManager.setToolSelected(true);
 tool=(com.moulberry.axiom.tools.path.PathTool)com.moulberry.axiom.tools.ToolManager.getCurrentTool();
 var t=new CompoundTag();tool.writeSettings(t);t.remove("PlayerPosX");t.remove("PlayerPosY");t.remove("PlayerPosZ");
 t.putBoolean("ConnectedLoftRail",true);t.putInt("ConnectedLoftShape",2);t.putInt("CurveType",4);t.putBoolean("RailSeparatePoles",true);t.putBoolean("RailWires",true);t.putBoolean("RailTerrainAdaptive",false);t.putBoolean("RailClearVegetation",false);t.putBoolean("RailRepair",false);t.putFloat("RailSpan",16);t.putInt("RailPoleHeight",0);
 var pts=new ListTag();for(int z:new int[]{20,100}){var p=new CompoundTag();p.putInt("X",524);p.putInt("Y",-59);p.putInt("Z",z);pts.add(p);}t.put("PathPoints",pts);tool.loadSettings(t);open();}
 case 2->{screen();view(529,60,2.35);click("网架");click("从已存轨基提取网架");checkTemplate();clipboard(false);click("保存剪贴板网架");checkTemplate();}
 case 3->{shot("01-saved-overhead");click("股道");clipboard(true);click("保存单线轨基");check(RailTemplate.load(disk().getCompound("Base")).seeds().size()==2,"single track template");step=30;}
 case 30->{step=4;shot("02-track-editor");click("平行复制");view(526,60,2.35);click("预览设计网架");check(field("draftOverhead") instanceof RailPlan planned&&!planned.pwWires.isEmpty(),"design wires "+field("message"));click("三维总览");delay=24;}
 case 4->{shot("03-network-preview");click("返回二维图");click("① 铺所选轨道及轨基");delay=100;}
 case 5->{check(host.feedback().contains("完成")||host.feedback().contains("已铺设"),"civil "+host.feedback()+" "+field("message"));tracked=new HashSet<>();for(int x=522;x<=532;x++)for(int y=-60;y<=-56;y++)for(int z=19;z<=101;z++){var at=new BlockPos(x,y,z);if(mc.level.getBlockEntity(at) instanceof TrackBlockEntity)tracked.add(at);}
 check(tracked.size()>=8,"missing track");click("② 勘测实轨网架");delay=30;}
 case 6->{preview=host.checkedPlan();check(preview!=null&&!preview.hasConflicts()&&!preview.pwWires.isEmpty(),"survey "+host.feedback()+" "+field("message"));view(526,60,2.35);var at=preview.path.at(32);left(at.x(),at.z());check((int)field("frameIndex")==2,"frame pick");click("架宽 +1");check(preview.blocks.size()<host.checkedPlan().blocks.size(),"wider frame must gain physical beam cells");check(edits().getInt("Width")==1,"frame width "+field("message")+" "+host.feedback());shot("04-frame-width");}
 case 7->{var at=host.checkedPlan().path.at(32);shiftDrag(at.x(),at.z(),at.x(),at.z()+2);check(edits().getInt("Along")==2,"frame drag "+field("message"));click("股道");click("② 勘测实轨网架");check(draft().getCompound("RailProject").getList("Routes",10).size()==2&&edits().getInt("Along")==2,"repeat survey should keep frame edits and slot count");click("三维预览");delay=24;}
 case 8->{shot("05-survey-3d");click("返回二维图");preview=host.checkedPlan();click("施工");delay=120;}
 case 9->{check(tracked.stream().allMatch(at->mc.level.getBlockEntity(at) instanceof TrackBlockEntity),"lost original rails");
 check(preview.pwNodes.keySet().stream().allMatch(at->mc.level.getBlockEntity(at)!=null),"missing real PW network "+host.feedback());check(host.feedback().contains("完成")||host.feedback().contains("已铺设"),"build reply "+host.feedback());screen.onClose();delay=20;}
 case 10->{shot("06-built-overhead");camera(584,-43,20,0,22);var t=new CompoundTag();tool.writeSettings(t);t.remove("RailProject");t.remove("RailExisting");t.remove("RailSpanGroup");t.remove("RailAnchors");t.remove("PlayerPosX");t.remove("PlayerPosY");t.remove("PlayerPosZ");t.put("PathPoints",new ListTag());tool.loadSettings(t);open();delay=30;}
 case 11->{screen();view(584,90,1.18);click("新建轨道");left(584.5,20.5);screen.keyPressed(340,0,1);var p=pt(584,80);screen.mouseScrolled(p.x(),p.z(),0,1);screen.mouseScrolled(p.x(),p.z(),0,-1);left(587.5,180.5);screen.keyReleased(340,0,0);check(draft().getList("PathPoints",10).size()==2&&draft().getList("PathPoints",10).getCompound(1).getInt("X")==584,"shift axis "+field("message"));
 click("平行复制");click("编辑 2 股");view(584,100,1.1);shiftDrag(589.5,180.5,590.5,180.5);check(draft().getList("PathPoints",10).getCompound(1).getInt("X")==590,"node drag");shiftDrag(590.5,180.5,589.5,180.5);view(585,100,1.1);click("编辑 1 股");}
 case 12->{view(587,100,1.1);right(new BlockPos(584,-43,84));}
 case 13->{shot("07-branch-menu");click("从此节点分岔");left(574.5,158.5);check(draft().getCompound("RailAnchors").getCompound("Start").contains("Through"),"draft branch "+field("message"));view(587,100,1.25);screen.keyPressed(341,0,2);left(584.5,52.5);left(589.5,148.5);screen.keyReleased(341,0,0);check(draft().getCompound("RailAnchors").contains("End"),"ctrl link "+field("message"));click("全工程");camera(617,-8,34,29,22);}
 case 14->{shot("08-bezier-link");click("三维总览");delay=20;}
 case 15->{shot("09-3d-tracks");click("在 Axiom 中查看");delay=40;}
 case 16->{check(com.moulberry.axiom.editor.EditorUI.isActive(),"Axiom viewport");shot("10-axiom-network");open();delay=20;}
 case 17->{screen();click("① 铺所选轨道及轨基");delay=120;}
 case 18->{check(host.feedback().contains("4 条路径"),"turnout batch "+host.feedback()+" "+field("message"));int total=0;
 for(int x=570;x<=594;x++)for(int z=16;z<=182;z++)for(int y=-61;y<0;y++){if(mc.level.getBlockEntity(new BlockPos(x,y,z)) instanceof TrackBlockEntity node&&node.getConnections().size()==3)total++;}
 check(total==3,"native three-way junctions "+total);System.out.println("ACL38 PASS COMPLETE tracks="+tracked.size()+" poles="+preview.pwNodes.size()+" wires="+preview.pwWires.size()+" turnouts="+total);step=-1;mc.stop();}

 }
 }catch(Throwable t){System.out.println("ACL38 FAIL "+step+" "+t);t.printStackTrace();step=-1;mc.stop();}
 }
}
