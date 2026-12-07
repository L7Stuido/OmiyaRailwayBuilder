package cn.axiomroads.loft;
import cn.axiomroads.loft.rail.RailPackets;
import cn.axiomroads.loft.rail.RailServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.fml.common.Mod;
@Mod(ConnectedLoftMod.ID)
public final class ConnectedLoftMod {
    public static final String ID = "axiom_connected_loft";
    public ConnectedLoftMod(IEventBus bus) {
        cn.axiomroads.loft.rail.RailPoseStore.register(bus);
        bus.addListener(RailPackets::register);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post event)->cn.axiomroads.loft.rail.RailMapService.tick());
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppingEvent event)->cn.axiomroads.loft.rail.RailMapService.stop());
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event)->cn.axiomroads.loft.rail.RailMapService.cancel(event.getEntity().getUUID()));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post event)->{if(RailPackets.available()){cn.axiomroads.loft.rail.RailTerrainQueue.tick();cn.axiomroads.loft.rail.RailConstructionQueue.tick();}});
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppingEvent event)->{if(RailPackets.available()){cn.axiomroads.loft.rail.RailTerrainQueue.stop();cn.axiomroads.loft.rail.RailConstructionQueue.stop();}});
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event)->{if(RailPackets.available())RailServer.clear();});
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event)->{if(RailPackets.available()){cn.axiomroads.loft.rail.RailTerrainQueue.cancel(event.getEntity().getUUID(),-1);RailServer.forget(event.getEntity().getUUID());}});
    }
}
