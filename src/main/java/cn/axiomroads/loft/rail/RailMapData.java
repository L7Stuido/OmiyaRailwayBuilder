package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry;
import java.util.*;

/** Keep authoritative server samples when approximate Xaero cache replies arrive later. */
final class RailMapData {
    static final int CACHE=8;
    private RailMapData() {}
    static boolean solidGround(net.minecraft.world.level.block.state.BlockState state,net.minecraft.core.BlockPos pos){
        return !state.isAir()&&!state.is(net.minecraft.tags.BlockTags.LEAVES)&&!state.is(net.minecraft.tags.BlockTags.LOGS)
            &&!state.canBeReplaced()&&!state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,pos).isEmpty();
    }
    static boolean complete(RailMapPackets.Tile tile){for(short h:tile.ground())if(h==RailMapGeometry.UNKNOWN)return false;return true;}
    static RailMapPackets.Tile merge(RailMapPackets.Tile prior,RailMapPackets.Tile incoming) {
        if(prior==null)return incoming;
        if(!prior.session().equals(incoming.session())||!prior.key().equals(incoming.key()))throw new IllegalArgumentException("地图缓存会话不匹配");
        short[] g=prior.ground().clone(),w=prior.water().clone();byte[] f=prior.flags().clone();
        for(int i=0;i<g.length;i++) {
            boolean oldKnown=g[i]!=RailMapGeometry.UNKNOWN||w[i]!=RailMapGeometry.UNKNOWN;
            boolean newKnown=incoming.ground()[i]!=RailMapGeometry.UNKNOWN||incoming.water()[i]!=RailMapGeometry.UNKNOWN;
            if(!newKnown||oldKnown&&(f[i]&CACHE)==0&&(incoming.flags()[i]&CACHE)!=0)continue;
            g[i]=incoming.ground()[i];w[i]=incoming.water()[i];f[i]=incoming.flags()[i];
        }
        return new RailMapPackets.Tile(incoming.session(),incoming.key(),g,w,f,incoming.error());
    }
}
