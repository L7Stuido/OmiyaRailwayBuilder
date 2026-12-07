package cn.axiomroads.fixture.mixin;

import com.george_vi.electroenergetics.CEESimulatedDevices;
import com.george_vi.electroenergetics.content.connector.ConnectorDevice;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import de.mrjulsen.paw.block.abstractions.AbstractRotatableWireConnectorBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import java.util.Map;

/** Simulates the reported dual P&W/CEE classification, not a third-party adapter. */
@Mixin(value=AbstractRotatableWireConnectorBlock.class,remap=false)
public abstract class PWCEEElectricalMixin implements ElectricalDeviceBlock<ConnectorDevice> {
    @Override public SimulatedDeviceType<ConnectorDevice> getDevice(){return CEESimulatedDevices.CONNECTOR.get();}
    @Override public Map<Integer,Vec3> getNodePositions(Level level,BlockPos pos,BlockState state){return Map.of(0,new Vec3(.5,.5,.5));}
    @Override public Vec3 getNodePosition(Level level,BlockPos pos,BlockState state,int id){return id==0?new Vec3(.5,.5,.5):null;}
}
