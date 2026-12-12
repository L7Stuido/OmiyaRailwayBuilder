package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.ConnectedLoftMod;
import com.mojang.math.Transformation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.*;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.*;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.*;
import net.neoforged.neoforge.client.model.data.*;
import org.joml.Matrix4f;
import java.util.*;

@EventBusSubscriber(modid=ConnectedLoftMod.ID,bus=EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public class RailPoseModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<IQuadTransformer> TRANSFORM=new ModelProperty<>();
    private static final ModelProperty<Double> ANGLE=new ModelProperty<>();
    private RailPoseModel(BakedModel model){super(model);}
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void bake(ModelEvent.ModifyBakingResult event){
        var wrappers=new IdentityHashMap<BakedModel,RailPoseModel>();
        event.getModels().replaceAll((location,model)->location.id().getNamespace().equals("pantographsandwires")&&!location.variant().equals("inventory")
            &&net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(location.id()) instanceof RailPoseStore.Rotatable
            ?wrappers.computeIfAbsent(model,Dynamic::wrap):model);
    }
    // DragonLib's GUI tests the outer baked model before asking it for the preview mesh.
    private static final class Dynamic extends RailPoseModel implements de.mrjulsen.mcdragonlib.client.model.IDynamicBakedModel {
        private final de.mrjulsen.mcdragonlib.client.model.IDynamicBakedModel delegate;

        private Dynamic(BakedModel model, de.mrjulsen.mcdragonlib.client.model.IDynamicBakedModel delegate) {
            super(model);
            this.delegate=delegate;
        }
        static RailPoseModel wrap(BakedModel model) {
            return model instanceof de.mrjulsen.mcdragonlib.client.model.IDynamicBakedModel dynamic
                ?new Dynamic(model,dynamic):new RailPoseModel(model);
        }
        @Override public BakedModel getOriginalModel(){return delegate.getOriginalModel();}
        @Override public de.mrjulsen.mcdragonlib.client.model.mesh.DLModel getModel(){return delegate.getModel();}
    }
    @Override public ModelData getModelData(BlockAndTintGetter view,BlockPos pos,BlockState state,ModelData input){
        var data=super.getModelData(view,pos,state,input);
        var level=Minecraft.getInstance().level;
        if(level==null||view instanceof net.minecraft.world.level.Level world&&world!=level||!(state.getBlock() instanceof RailPoseStore.Rotatable))return data;
        var pose=RailPoseSpace.renderPose(level,pos);if(pose==null)return data;
        var matrix=new Matrix4f().translation((float)(.5+pose.dx()),(float)pose.dy(),(float)(.5+pose.dz())).rotateY((float)pose.radians()).translate(-.5f,0,-.5f);
        return data.derive().with(TRANSFORM,QuadTransformers.applying(new Transformation(matrix))).with(ANGLE,pose.radians()).build();
    }
    @Override public List<BakedQuad> getQuads(BlockState state,Direction side,RandomSource random,ModelData data,RenderType layer){
        var transform=data.get(TRANSFORM);
        if(transform==null)return super.getQuads(state,side,random,data,layer);
        // A transformed face no longer lies on the host's culling plane.
        if(side!=null)return List.of();
        long seed=random.nextLong();
        var quads=new ArrayList<>(super.getQuads(state,null,RandomSource.create(seed),data,layer));
        for(var face:Direction.values())quads.addAll(super.getQuads(state,face,RandomSource.create(seed),data,layer));
        double angle=data.get(ANGLE),c=Math.cos(angle),s=Math.sin(angle);
        return quads.stream().map(quad->{
            var copy=transform.process(quad);var face=quad.getDirection();
            var direction=Direction.getNearest(c*face.getStepX()+s*face.getStepZ(),face.getStepY(),-s*face.getStepX()+c*face.getStepZ());
            return new BakedQuad(copy.getVertices(),quad.getTintIndex(),direction,quad.getSprite(),quad.isShade(),quad.hasAmbientOcclusion());
        }).toList();
    }
}
