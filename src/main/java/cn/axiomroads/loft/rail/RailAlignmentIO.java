package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment.*;
import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailCurveSpan;
import cn.axiomroads.loft.core.RailPath.V;
import net.minecraft.nbt.*;
import java.util.*;
import static cn.axiomroads.loft.core.RailPath.require;

/** Versioned editor and network format. Server reconstructs geometry from parameters. */
public final class RailAlignmentIO {
    public static CompoundTag save(Spec s) {
        var t=new CompoundTag();t.putInt("Version",RailAlignment.FORMAT);t.putInt("Mode",s.mode());if(s.straightMask()!=0)t.putInt("StraightMask",s.straightMask());t.putDouble("Radius",s.radius());
        t.putDouble("Transition",s.transition());t.putInt("Heading",s.headingStep());t.putBoolean("Quantize",s.quantize());t.putBoolean("AutoCant",s.autoCant());t.putDouble("CantRamp",s.cantRamp());
        if(s.shiftX()!=0)t.putDouble("ShiftX",s.shiftX());if(s.shiftZ()!=0)t.putDouble("ShiftZ",s.shiftZ());
        if(!s.spans().isEmpty()){
            var shapes=new CompoundTag();
            s.spans().forEach((index,span)->{
                var data=new long[7+span.knots().size()*7];
                data[0]=Double.doubleToLongBits(span.length());
                writeVector(data,1,span.startOffset());writeVector(data,4,span.endOffset());
                int at=7;
                for(var knot:span.knots()){data[at]=Double.doubleToLongBits(knot.station());writeVector(data,at+1,knot.position());writeVector(data,at+4,knot.tangent());at+=7;}
                shapes.putLongArray(index.toString(),data);
            });t.put("CurveSpans",shapes);
        }
        var radii=new ListTag();for(double r:s.radii())radii.add(DoubleTag.valueOf(r));t.put("Radii",radii);
        var legs=new ListTag();for(var a:s.legs()){var n=new CompoundTag();n.putBoolean("Arc",a.arc());n.putDouble("Length",a.length());n.putDouble("Radius",a.radius());n.putDouble("Angle",a.angle());n.putDouble("Transition",a.transition());legs.add(n);}t.put("Legs",legs);
        var grades=new ListTag();for(var a:s.grades()){var n=new CompoundTag();n.putDouble("Station",a.station());n.putDouble("Grade",a.perMille());n.putDouble("Vertical",a.verticalLength());grades.add(n);}t.put("Grades",grades);return t;
    }
    public static Spec load(CompoundTag t) {
        require(t!=null&&t.getInt("Version")==RailAlignment.FORMAT,"定线文件版本不匹配");
        var radii=t.getList("Radii",Tag.TAG_DOUBLE);var legs=t.getList("Legs",Tag.TAG_COMPOUND);var grades=t.getList("Grades",Tag.TAG_COMPOUND);
        require(radii.size()<=14&&legs.size()<=64&&grades.size()<=32,"定线参数数量超限");
        List<Double> rs=new ArrayList<>();for(var n:radii)rs.add(((DoubleTag)n).getAsDouble());
        List<Leg> ls=new ArrayList<>();for(var value:legs){var n=(CompoundTag)value;ls.add(new Leg(n.getBoolean("Arc"),n.getDouble("Length"),n.getDouble("Radius"),n.getDouble("Angle"),n.getDouble("Transition")));}
        List<Grade> gs=new ArrayList<>();for(var value:grades){var n=(CompoundTag)value;gs.add(new Grade(n.getDouble("Station"),n.getDouble("Grade"),n.getDouble("Vertical")));}
        var shapes=t.getCompound("CurveSpans");var spans=new HashMap<Integer,RailCurveSpan>();
        require(shapes.size()<=15,"复制区段过多");
        for(String key:shapes.getAllKeys()){
            var data=shapes.getLongArray(key);
            require(data.length>=21&&data.length<=112126&&(data.length-7)%7==0,"复制区段格式无效");
            var knots=new ArrayList<RailCurveSpan.Knot>();
            for(int i=7;i<data.length;i+=7)knots.add(new RailCurveSpan.Knot(Double.longBitsToDouble(data[i]),vector(data,i+1),vector(data,i+4)));
            spans.put(Integer.parseInt(key),new RailCurveSpan(vector(data,1),vector(data,4),Double.longBitsToDouble(data[0]),knots));
        }
        return new Spec(t.getInt("Mode"),rs,t.getDouble("Radius"),t.getDouble("Transition"),t.getInt("Heading"),t.getBoolean("Quantize"),ls,gs,t.getBoolean("AutoCant"),t.getDouble("CantRamp"),t.getInt("StraightMask"),spans,t.getDouble("ShiftX"),t.getDouble("ShiftZ"));
    }
    private static void writeVector(long[] data,int i,V v){
        data[i]=Double.doubleToLongBits(v.x());data[i+1]=Double.doubleToLongBits(v.y());data[i+2]=Double.doubleToLongBits(v.z());
    }
    private static V vector(long[] data,int i){
        return new V(Double.longBitsToDouble(data[i]),Double.longBitsToDouble(data[i+1]),Double.longBitsToDouble(data[i+2]));
    }
}
