package cn.axiomroads.loft.rail;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import static cn.axiomroads.loft.core.RailPath.require;

/** Material states only; no items, inventories or arbitrary NBT arrive from the client. */
public record RailPaving(boolean enabled,BlockState center,BlockState left,BlockState right,int sideWidth) {
    public static final RailPaving OFF=new RailPaving(false,Blocks.ANDESITE.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),Blocks.GRAVEL.defaultBlockState(),1);
    public RailPaving {
        require(usable(center)&&usable(left)&&usable(right),"填隙材质须为普通非空气方块，不能带方块实体");
        require(sideWidth>=1&&sideWidth<=4,"填隙两侧宽度须在 1～4 格内");
    }
    public static boolean usable(BlockState state){return state!=null&&!state.isAir()&&!state.hasBlockEntity()&&!(state.getBlock() instanceof EntityBlock)&&state.getFluidState().isEmpty()&&!state.is(Blocks.STRUCTURE_VOID);}
    void write(FriendlyByteBuf b){b.writeBoolean(enabled);b.writeVarInt(Block.getId(center));b.writeVarInt(Block.getId(left));b.writeVarInt(Block.getId(right));b.writeVarInt(sideWidth);}
    static RailPaving read(FriendlyByteBuf b){return new RailPaving(b.readBoolean(),Block.stateById(b.readVarInt()),Block.stateById(b.readVarInt()),Block.stateById(b.readVarInt()),b.readVarInt());}
}
