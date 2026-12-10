package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailMapGeometry.Key;
import java.util.*;

/** Optional client cache source; construction never consumes this data. */
interface RailMapSource extends AutoCloseable {
    Object context();
    record Sample(RailMapPackets.Tile heights,int[] colors){}
    int COLOR_SIDE=128;
    Sample read(UUID session,Key key,boolean color,long deadline);
    default short ground(int x,int z){return cn.axiomroads.loft.core.RailMapGeometry.UNKNOWN;}
    void retain(List<Key> keys);
    String status();
    void close();
    static RailMapSource create() {
        if(net.neoforged.fml.ModList.get().isLoaded("xaeroworldmap"))try {
            return (RailMapSource)Class.forName("cn.axiomroads.loft.rail.RailXaeroMap").getDeclaredConstructor().newInstance();
        }catch(ReflectiveOperationException|LinkageError e){org.slf4j.LoggerFactory.getLogger("axiom_connected_loft").warn("Xaero map cache bridge unavailable",e);}
        return new RailMapSource(){public Object context(){return null;}public Sample read(UUID s,Key k,boolean color,long d){return null;}public void retain(List<Key> k){}public String status(){return "Xaero 地图缓存不可用";}public void close(){}};
    }
}
