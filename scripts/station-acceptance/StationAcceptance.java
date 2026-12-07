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
public class StationAcceptance {
 final Minecraft mc=Minecraft.getInstance();int step,delay=80;RailMapScreen screen;RailMapScreen.Host host;
 com.moulberry.axiom.tools.path.PathTool tool;
 RailPlan preview;BlockPos from,to;CompoundTag groupDraft;Set<BlockPos> tracked;
 void check(boolean b,String s){if(!b)throw new IllegalStateException(s);}
 public StationAcceptance(){NeoForge.EVENT_BUS.addListener(this::tick);}
 Object field(String s)throws Exception{var f=RailMapScreen.class.getDeclaredField(s);f.setAccessible(true);return f.get(screen);}
 void view(double x,double z,double scale)throws Exception{var f=RailMapScreen.class.getDeclaredField("view");f.setAccessible(true);f.set(screen,new RailMapGeometry.View(x,z,scale));}
 RailMapGeometry.Point pt(double x,double z)throws Exception{var m=RailMapScreen.class.getDeclaredMethod("screen",double.class,double.class);m.setAccessible(true);return (RailMapGeometry.Point)m.invoke(screen,x,z);}
 CompoundTag draft()throws Exception{var m=RailMapScreen.class.getDeclaredMethod("settings");m.setAccessible(true);return (CompoundTag)m.invoke(screen);}
 void click(String title){var b=screen.children().stream().filter(e->e instanceof Button w&&w.getMessage().getString().equals(title)).map(e->(Button)e).findFirst().orElseThrow(()->new IllegalStateException("missing "+title));check(b.visible&&b.active,"hidden/disabled "+title);screen.mouseClicked(b.getX()+2,b.getY()+2,0);screen.mouseReleased(b.getX()+2,b.getY()+2,0);}
 void screen()throws Exception{screen=(RailMapScreen)mc.screen;host=(RailMapScreen.Host)field("host");}
 void shot(String name){net.minecraft.client.Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),msg->{});System.out.println("ACL38 SHOT "+name);}
 void right(BlockPos p)throws Exception{var at=pt(p.getX()+.5,p.getZ()+.5);screen.mouseClicked(at.x(),at.z(),1);screen.mouseReleased(at.x(),at.z(),1);}
 void drag(double x,double z,double tx,double tz)throws Exception{var a=pt(x,z);var b=pt(tx,tz);screen.mouseClicked(a.x(),a.z(),0);screen.mouseDragged(b.x(),b.z(),0,b.x()-a.x(),b.z()-a.z());screen.mouseReleased(b.x(),b.z(),0);}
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
 case 2->{screen();view(533,60,2.35);click("股道");}
 case 3->{shot("01-baseline");var count=screen.children().stream().filter(e->e instanceof EditBox).map(e->(EditBox)e).findFirst().orElseThrow();count.setValue("4");click("由当前线生成平行股道");check(draft().getCompound("RailProject").getList("Routes",10).size()==3,"parallel draft "+field("message"));}
 case 4->{shot("02-parallels");click("切换股道");click("切换股道");view(533,60,2.35);drag(534.5,20.5,534.5,52.5);check(draft().getList("PathPoints",10).getCompound(0).getInt("Z")==52,"third lane drag");click("切换股道");view(533,60,2.35);drag(539.5,20.5,539.5,52.5);drag(539.5,100.5,542.5,100.5);}
 case 5->{shot("03-station-draft");click("① 铺所选轨道及轨基");delay=120;}
 case 6->{check(host.feedback().contains("完成")||host.feedback().contains("已铺设"),"civil "+host.feedback()+" / "+field("message"));tracked=new HashSet<>();for(int x=520;x<547;x++)for(int y=-60;y<=-55;y++)for(int z=18;z<103;z++){var p=new BlockPos(x,y,z);if(mc.level.getBlockEntity(p) instanceof TrackBlockEntity)tracked.add(p);}check(tracked.size()>=8,"built tracks "+tracked.size());from=tracked.stream().filter(p->p.getX()==524).min(Comparator.comparingInt(BlockPos::getZ)).orElseThrow();to=tracked.stream().filter(p->p.getX()==524).max(Comparator.comparingInt(BlockPos::getZ)).orElseThrow();screen.onClose();camera(551,-45,9,32,23);delay=32;}
 case 7->{shot("04-built-trackbed");open();}
 case 8->{screen();click("股道");view(533,60,2.35);click("② 预览所选股道网架");}
 case 9->{preview=host.checkedPlan();check(preview!=null&&!preview.hasConflicts()&&!preview.wires.isEmpty(),"preview "+host.feedback()+" / "+field("message"));groupDraft=draft();check(groupDraft.getCompound("RailSpanGroup").getList("Peers",9).size()==3,"missing peers");check(preview.holders.stream().allMatch(p->mc.level.getBlockEntity(p)==null),"preview wrote holders");view(533,60,2.35);click("网架");}
 case 10->{shot("05-map-preview");click("柱位 +1");check(!draft().getCompound("RailSpanGroup").getList("Frames",10).isEmpty(),"frame shift did not persist");click("此架 · 共用横梁");check(draft().getCompound("RailSpanGroup").getList("Frames",10).getCompound(0).getBoolean("Split"),"split did not persist "+field("message")+" "+host.feedback());delay=20;}

 case 11->{shot("05b-split");check(host.checkedPlan().wires.size()==preview.wires.size(),"wire continuity after splitting");click("恢复此架自动柱位");click("三维预览");delay=35;}
 case 12->{shot("06-3d-preview");click("返回二维图");click("勘测检查");delay=20;}
 case 13->{click("施工");delay=120;}
 case 14->{check(preview.holders.stream().allMatch(p->mc.level.getBlockState(p).getBlock() instanceof com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock),"holders missing "+host.feedback());var server=mc.getSingleplayerServer();server.submit(()->{var wires=com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData.load(server.overworld()).getAllCatenaryConnections();check(wires.size()>=preview.wires.size(),"native wires "+wires.size());}).join();screen.onClose();delay=25;}
 case 15->{shot("07-built-overhead");open();}
 case 16->{screen();click("施工撤销");delay=110;}
 case 17->{check(preview.holders.stream().noneMatch(p->mc.level.getBlockState(p).getBlock() instanceof com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock),"undo left network");check(tracked.stream().allMatch(p->mc.level.getBlockEntity(p) instanceof TrackBlockEntity),"undo removed track");screen.onClose();delay=25;}
 case 18->{shot("08-undo-overhead");open();}
 case 19->{screen();view(533,60,2.35);right(from);}
 case 20->{shot("09-right-click");click("设为补网起点");right(to);}
 case 21->{shot("10-select-end");click("至此预览补网");delay=25;}
 case 22->{check(host.checkedPlan()!=null&&!host.checkedPlan().wires.isEmpty(),"retrofit preview "+host.feedback()+" / "+field("message"));click("施工");delay=110;}
 case 23->{check(host.checkedPlan().holders.stream().allMatch(p->mc.level.getBlockState(p).getBlock() instanceof com.george_vi.electroenergetics.content.railway_electrification.catenary.CatenaryHolderBlock),"single retrofit "+host.feedback());view(533,60,2.35);right(to);}
 case 24->{shot("11-continue-menu");click("从此端续建");check(draft().getCompound("RailAnchors").getCompound("Start").getLong("Pos")==to.asLong(),"continuation anchor");click("勘测检查");}
 case 25->{shot("12-continued");click("股道");click("① 铺所选轨道及轨基");delay=120;}
 case 26->{check(mc.level.getBlockEntity(to) instanceof TrackBlockEntity t&&t.getConnections().size()==2,"continuation did not attach "+host.feedback()+" / "+field("message"));screen.onClose();camera(548,-43,148,155,25);delay=30;}
 case 27->{shot("13-continued-track");System.out.println("ACL38 PASS COMPLETE tracks="+tracked.size()+" holders="+preview.holders.size()+" wires="+preview.wires.size());step=-1;mc.stop();}
 }
 }catch(Throwable t){System.out.println("ACL38 FAIL "+step+" "+t);t.printStackTrace();step=-1;mc.stop();}
 }
}
