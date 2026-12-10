package cn.axiomroads.loft.rail;

import cn.axiomroads.loft.core.RailPath;
import cn.axiomroads.loft.core.RailPath.V;
import com.simibubi.create.content.trains.track.ITrackBlock;

/** Map and scene geometry for a single rail column, measured from its template baseline. */
record RailMapAxis(double lateral,double height){
    static final RailMapAxis ZERO=new RailMapAxis(0,0);
    static RailMapAxis of(RailTemplate base){
        if(base==null||!base.singleTrack())return ZERO;
        var rail=base.seeds().stream().filter(s->s.state().getBlock() instanceof ITrackBlock).findFirst().orElseThrow();
        return new RailMapAxis(rail.x()+rail.offsetX()-base.pivot(),rail.y()+rail.offsetY()-.5);
    }
    V at(RailPath path,double station){
        // Equal subdivisions can miss the exact end by one ULP. Use its anchored tangent.
        if(Math.abs(station-path.length())<=1e-8)station=path.length();
        return lateral==0?path.at(station).add(new V(0,height,0)):path.offset(station,lateral,height);
    }
}
