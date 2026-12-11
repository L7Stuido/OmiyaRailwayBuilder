package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailRapierFrames;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline;
import dev.ryanhcode.sable.physics.impl.rapier.collider.RapierVoxelColliderBakery;
import dev.ryanhcode.sable.util.LevelAccelerator;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value=RapierPhysicsPipeline.class,remap=false)
abstract class RapierFrameMixin {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private LevelAccelerator accelerator;
    @Shadow @Final private RapierVoxelColliderBakery colliderBakery;
    @Shadow protected abstract long getSceneHandle();
    @Unique private RailRapierFrames loft$frames;

    @Inject(method="<init>",at=@At("RETURN"))
    private void loft$init(ServerLevel world,CallbackInfo ci){
        loft$frames=new RailRapierFrames(level,accelerator,colliderBakery);
    }
    @WrapOperation(method="handleChunkSectionAddition",at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;addChunk(JIII[IZI)V"))
    private void loft$upload(long scene,int x,int y,int z,int[] cells,boolean global,int id,Operation<Void> original){
        loft$frames.upload(SectionPos.asLong(x,y,z),cells);
        original.call(scene,x,y,z,cells,global,id);
    }
    @WrapOperation(method="handleBlockChange",at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;changeBlock(JIIII)V"),require=2,allow=2)
    private void loft$change(long scene,int x,int y,int z,int packed,Operation<Void> original){
        original.call(scene,x,y,z,loft$frames.change(new BlockPos(x,y,z),packed));
    }
    @Inject(method="prePhysicsTicks",at=@At("HEAD"))
    private void loft$flush(CallbackInfo ci){loft$frames.flush(getSceneHandle());}
    @Inject(method="handleChunkSectionRemoval",at=@At("RETURN"))
    private void loft$unload(int x,int y,int z,CallbackInfo ci){loft$frames.unload(SectionPos.asLong(x,y,z));}
}
