package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailAlignment;
import cn.axiomroads.loft.core.RailAlignment.*;
import cn.axiomroads.loft.core.RailPath.V;
import com.moulberry.axiom.editor.ImGuiHelper;
import imgui.moulberry92.ImGui;
import java.util.*;

/** Small editor; both editing methods produce the same server-side alignment model. */
final class RailAlignmentEditor {
    final int[] mode={0},heading={0},selected={1},legIndex={1},gradeIndex={1};
    final float[] radius={300},transition={0},cantRamp={24},straightLength={100},angle={30};
    final float[] gradeStation={200},nextGrade={0},vertical={60};
    final List<Double> radii=new ArrayList<>();final List<Leg> legs=new ArrayList<>();final List<Grade> grades=new ArrayList<>();
    boolean quantize=true,autoCant=true,saveRequested,loadRequested;
    private int straightMask;
    private double shiftX,shiftZ;
    private Map<Integer,cn.axiomroads.loft.core.RailCurveSpan> spans=Map.of();
    private int selectedCache=-1;
    boolean options(int controlCount,float initialGrade) {
        boolean changed=ImGuiHelper.combo("线路编辑",mode,new String[]{"贝塞尔路径","铁路定线：交点＋半径","铁路定线：逐段延伸","二维轨道节点"});
        if(mode[0]==1||mode[0]==2) {
            if(mode[0]==1) {
                ImGui.textWrapped("钢笔点为切线交点，圆弧不经过中间交点。拖动交点时保持各自半径；高度由坡段确定。");
                int count=Math.max(1,Math.min(14,controlCount-2));
                selected[0]=Math.clamp(selected[0],1,count);
                if(ImGui.sliderInt("编辑第几个转弯",selected,1,count)){selectedCache=-1;changed=true;}
                while(radii.size()<count)radii.add((double)radius[0]);
                if(selectedCache!=selected[0]){radius[0]=radii.get(Math.clamp(selected[0]-1,0,radii.size()-1)).floatValue();selectedCache=selected[0];}
                if(ImGui.sliderFloat("定线半径（米）",radius,100,3000)){radii.set(selected[0]-1,(double)radius[0]);changed=true;}
                if(ImGui.button("所有转弯使用此半径")){Collections.fill(radii,(double)radius[0]);changed=true;}
                if(ImGui.checkbox("切线方向投影到 RailX 1.40625° 档位",quantize)){quantize=!quantize;changed=true;}
                if(quantize)ImGui.textWrapped("按每段原长投影切线方向，末端可能与最后一个钢笔点略有偏移。精确接线时关闭此项或使用逐段延伸。");
                changed|=ImGui.sliderFloat("每侧缓和曲线长度（米，0 关闭）",transition,0,500);
            } else {
                changed|=ImGui.sliderInt("初始方向档位（0～255）",heading,0,255);
                if(ImGui.checkbox("圆弧终向对齐 RailX 档位（保持半径，微调转角）",quantize)){quantize=!quantize;changed=true;}
                ImGui.textWrapped(String.format(Locale.ROOT,"初始方向 %.5f°；0° 朝 +Z，90° 朝 +X。转角后后续直线保持相切方向。",heading[0]*1.40625));
                changed|=ImGui.sliderFloat("新增直线长度（米）",straightLength,1,4000);
                if(ImGui.button("添加直线")&&legs.size()<64){legs.add(new Leg(false,straightLength[0],300,0,0));changed=true;}
                changed|=ImGui.sliderFloat("圆弧半径（米）",radius,100,3000);
                changed|=ImGui.sliderFloat("转角（°，正向 +X／负向 -X）",angle,-170,170);
                changed|=ImGui.sliderFloat("每侧缓和曲线长度（米，0 关闭）",transition,0,500);
                if(ImGui.button("添加圆弧")&&legs.size()<64&&Math.abs(angle[0])>=.1){legs.add(new Leg(true,0,radius[0],angle[0],transition[0]));changed=true;}
                if(!legs.isEmpty()) {
                    ImGui.sliderInt("编辑线路段",legIndex,1,legs.size());legIndex[0]=Math.clamp(legIndex[0],1,legs.size());
                    if(ImGui.button("用当前参数替换选中段")){var old=legs.get(legIndex[0]-1);if(!old.arc()||Math.abs(angle[0])>=.1)legs.set(legIndex[0]-1,new Leg(old.arc(),straightLength[0],radius[0],angle[0],transition[0]));changed=true;}
                    if(ImGui.button("删除选中段")){legs.remove(legIndex[0]-1);changed=true;}
                }
                for(int i=0;i<legs.size();i++){var a=legs.get(i);ImGui.textWrapped(String.format(Locale.ROOT,a.arc()?"%d. 圆弧 R%.1f / %.2f° / 缓和 %.1fm":"%d. 直线 %.1fm",i+1,a.arc()?a.radius():a.length(),a.angle(),a.transition()));}
                ImGui.textWrapped("第一个钢笔点确定起点；第二个点仅启动预览。初始直线可取任意 RailX 档位，后续圆弧保持指定半径。");
            }
            ImGui.textWrapped("纵断面按水平里程定义，钢笔点高度只取起点。全线坡度为首段坡度，变坡点用竖曲线平滑连接。");
            changed|=ImGui.sliderFloat("变坡点里程（米）",gradeStation,1,4000);
            changed|=ImGui.sliderFloat("变坡后的坡度（‰）",nextGrade,-70,70);
            changed|=ImGui.sliderFloat("竖曲线长度（米）",vertical,2,1000);
            if(ImGui.button("添加／更新此里程变坡点")&&grades.size()<31){grades.removeIf(g->Math.abs(g.station()-gradeStation[0])<.01);grades.add(new Grade(gradeStation[0],nextGrade[0],vertical[0]));grades.sort(Comparator.comparingDouble(Grade::station));changed=true;}
            if(!grades.isEmpty()) {
                ImGui.sliderInt("编辑变坡点",gradeIndex,1,grades.size());gradeIndex[0]=Math.clamp(gradeIndex[0],1,grades.size());
                if(ImGui.button("替换变坡点")){grades.remove(gradeIndex[0]-1);grades.removeIf(g->Math.abs(g.station()-gradeStation[0])<.01);grades.add(new Grade(gradeStation[0],nextGrade[0],vertical[0]));grades.sort(Comparator.comparingDouble(Grade::station));changed=true;}
                if(ImGui.button("删除变坡点")&&!grades.isEmpty()){grades.remove(Math.clamp(gradeIndex[0]-1,0,grades.size()-1));changed=true;}
            }
            for(var g:grades)ImGui.textWrapped(String.format(Locale.ROOT,"里程 %.1fm → %.2f‰，竖曲线 %.1fm",g.station(),g.perMille(),g.verticalLength()));
            if(ImGui.button("保存线路参数与钢笔点"))saveRequested=true;
            ImGui.sameLine();if(ImGui.button("重开保存的线路"))loadRequested=true;
        }
        if(ImGui.checkbox("超高自动朝弯道内侧（角度只填大小）",autoCant)){autoCant=!autoCant;changed=true;}
        if(autoCant) {
            changed|=ImGui.sliderFloat(mode[0]==0?"贝塞尔直线／反向弯超高过渡（米）":"无缓和圆弧的超高过渡长度（米）",cantRamp,1,500);
            ImGui.textWrapped("角度为弯道目标值，不按半径缩小；直线为零，过渡段逐渐变化。过渡长度大于短弯可用长度时，局部角度会小于目标值。");
        }
        return changed;
    }
    Spec spec(double initialGrade) {
        var gs=new ArrayList<Grade>();if(!grades.isEmpty()){gs.add(new Grade(0,initialGrade,0));gs.addAll(grades);}
        return new Spec(mode[0],radii,radius[0],transition[0],heading[0],quantize,legs,gs,autoCant,cantRamp[0],straightMask,mode[0]==3?spans:Map.of(),shiftX,shiftZ);
    }
    void load(Spec s) {
        spans=s.spans();shiftX=s.shiftX();shiftZ=s.shiftZ();
        straightMask=s.straightMask();mode[0]=s.mode();radius[0]=(float)s.radius();transition[0]=(float)s.transition();heading[0]=s.headingStep();quantize=s.quantize();autoCant=s.autoCant();cantRamp[0]=(float)s.cantRamp();
        radii.clear();radii.addAll(s.radii());legs.clear();legs.addAll(s.legs());grades.clear();if(s.grades().size()>1)grades.addAll(s.grades().subList(1,s.grades().size()));selectedCache=-1;
    }
    void summary(cn.axiomroads.loft.core.RailPath path,RailTemplate base) {
        var a=path.alignment();if(a==null)return;
        ImGui.textWrapped(String.format(Locale.ROOT,"水平里程 %.2fm，终点高程 %.3f；设计最小圆曲线 R%.1f",a.length(),a.height(a.length()),a.marks().stream().filter(m->m.radius()>0).mapToDouble(Mark::radius).min().orElse(0)));
        var offsets=base.seeds().stream().filter(s->s.state().getBlock() instanceof com.simibubi.create.content.trains.track.ITrackBlock).map(s->s.x()+s.offsetX()-base.pivot()).distinct().sorted().toList();
        for(double d:offsets)ImGui.textWrapped(String.format(Locale.ROOT,"轨道偏置 %+.2fm，水平长 %.2fm",d,a.offsetLength(d)));
    }
}
