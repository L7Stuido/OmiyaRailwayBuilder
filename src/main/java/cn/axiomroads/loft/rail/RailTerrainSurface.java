package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.GridLine;
import net.minecraft.network.FriendlyByteBuf;
import java.util.*;
import java.io.*;
import java.util.zip.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Server-sampled world columns, shared verbatim by preview and construction. */
public record RailTerrainSurface(Map<Long,Column> columns) {
    public static final RailTerrainSurface EMPTY=new RailTerrainSurface(Map.of());
    public record Column(int x,int z,int low,int high,int top) {}
    record Probe(int x,int z,int low,int high,double station) {}
    public RailTerrainSurface {columns=Map.copyOf(columns);}
    static long key(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
    Column at(int x,int z){return columns.get(key(x,z));}
    static List<Probe> probes(RailPath path,int left,int right,int low,int high) {
        var raw=new LinkedHashMap<Long,Probe>();int steps=Math.max(1,(int)Math.ceil(path.length()*4));
        GridLine.Point lastLeft=null,lastRight=null;
        for(int i=0;i<=steps;i++) {
            double station=path.length()*i/steps;var center=path.at(station);var tangent=path.frame(station,0,0,false,0).tangent();
            double sx=tangent.z()/tangent.horizontal(),sz=-tangent.x()/tangent.horizontal();
            var a=new GridLine.Point(center.x()+sx*(left-.5),center.y(),center.z()+sz*(left-.5));
            var b=new GridLine.Point(center.x()+sx*(right+.5),center.y(),center.z()+sz*(right+.5));
            java.util.function.Consumer<GridLine.Cell> add=p->merge(raw,new Probe(p.x(),p.z(),p.y()+low-1,p.y()+high+1,station));
            // Use the same face-connected traversal as civil lofts, including the
            // transverse row and endpoint edges. Point samples miss DDA elbows.
            GridLine.trace(a,b,add);
            var oa=path.offset(station,left-.5,0);var ob=path.offset(station,right+.5,0);
            GridLine.trace(new GridLine.Point(oa.x(),oa.y(),oa.z()),new GridLine.Point(ob.x(),ob.y(),ob.z()),add);
            if(lastLeft!=null){GridLine.trace(lastLeft,a,add);GridLine.trace(lastRight,b,add);}
            lastLeft=a;lastRight=b;
            require((double)raw.size()*((long)high-low+3)<=12_000_000,"地形勘测覆盖超过 1200 万读格，请分段施工");
        }
        // One voxel halo covers different section phases, fractional endpoints,
        // yaw interpolation and vertical DDA ties; every added column is read.
        var result=new LinkedHashMap<Long,Probe>();
        for(var p:raw.values())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
            merge(result,new Probe(p.x()+dx,p.z()+dz,p.low(),p.high(),p.station()));
            require((double)result.size()*((long)high-low+3)<=12_000_000,"地形勘测覆盖超过 1200 万读格，请分段施工");
        }
        require(result.values().stream().mapToLong(p->(long)p.high()-p.low()+1).sum()<=12_000_000,"地形勘测覆盖超过 1200 万读格，请分段施工");
        return List.copyOf(result.values());
    }
    private static void merge(Map<Long,Probe> result,Probe p) {
        long key=key(p.x(),p.z());var old=result.get(key);
        if(old==null)result.put(key,p);
        else if(p.low()<old.low()||p.high()>old.high())result.put(key,new Probe(p.x(),p.z(),Math.min(old.low(),p.low()),Math.max(old.high(),p.high()),old.station()));
    }
    void checkTransport(){compressed();}
    void write(FriendlyByteBuf b){b.writeByteArray(compressed());}
    private byte[] compressed() {
        try {
            var bytes=new ByteArrayOutputStream();
            try(var out=new DataOutputStream(new DeflaterOutputStream(bytes))) {
                out.writeInt(columns.size());
                for(var c:columns.values()){out.writeInt(c.x());out.writeInt(c.z());out.writeInt(c.low());out.writeInt(c.high());out.writeInt(c.top());}
            }
            require(bytes.size()<=900_000,"地形结果数据超过传输预算，请分段勘测");
            return bytes.toByteArray();
        }catch(IOException e){throw new IllegalArgumentException("无法编码地形高度",e);}
    }
    static RailTerrainSurface read(FriendlyByteBuf b) {
        try(var in=new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(b.readByteArray(900_000))))) {
            int n=in.readInt();require(n>=0&&n<=1_000_000,"地形高度列数量无效");var columns=new LinkedHashMap<Long,Column>();
            for(int i=0;i<n;i++){var c=new Column(in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readInt());require(c.low()<=c.high()&&(c.top()==Integer.MIN_VALUE||c.top()>=c.low()&&c.top()<=c.high())&&columns.put(key(c.x(),c.z()),c)==null,"地形高度数据无效");}
            require(in.read()==-1,"地形高度数据含多余内容");return new RailTerrainSurface(columns);
        }catch(IOException e){throw new IllegalArgumentException("无法读取地形高度",e);}
    }
}
