package cn.axiomroads.loft.rail;

import static cn.axiomroads.loft.core.RailPath.require;

/** Valid editor input survives a failed plan; only complete plans may be placed. */
final class RailPreviewState {
    private RailRequest request;
    private RailPlan plan;
    private cn.axiomroads.loft.core.RailPath path;
    RailRequest request(){return request;}
    RailPlan plan(){return plan;}
    cn.axiomroads.loft.core.RailPath path(){return path;}
    void clear(){request=null;plan=null;path=null;}
    void accept(RailRequest input){clear();request=input;path=RailPlan.createPath(input);}
    void discardPlan(){plan=null;}
    RailRequest surveyRequest(){
        require(request!=null,"请保留至少两个有效控制点，并保存普通路基模板后再勘测");
        return request;
    }
    void generate(RailTerrain.Selection terrain){
        generate(terrain,null);
    }
    void generate(RailTerrain.Selection terrain,net.minecraft.world.level.Level level){
        plan=null;
        // Assignment happens only after the entire plan has succeeded.
        plan=new RailPlan(surveyRequest(),terrain,level);
    }
}
