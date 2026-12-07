package cn.axiomroads.loft.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import cn.axiomroads.loft.core.GridLine.Point;
import cn.axiomroads.loft.core.ConnectedLoft.Frame;

class HeightProfileTest {
    @Test void risingAndFallingPlateausChooseTheDownhillHalf() {
        var rising=new HeightProfile();rising.segment(new Frame(0,new Point(0,-2.5,0),0),new Frame(24,new Point(0,.5,24),0));
        assertFalse(rising.half(2,-3));assertTrue(rising.half(5,-2));assertFalse(rising.half(11,-2));
        var falling=new HeightProfile();falling.segment(new Frame(0,new Point(0,.5,24),0),new Frame(24,new Point(0,-2.5,0),0));
        for(int i=0;i<24;i++) {
            double s=i+.25;int y=(int)Math.floor(-2.5+s/8);
            assertEquals(rising.half(s,y),falling.half(24-s,y));
        }
    }
    @Test void crestRetainsFullHeightInItsCentralHalf() {
        var profile=new HeightProfile();
        profile.segment(new Frame(0,new Point(0,.5,0),0),new Frame(8,new Point(0,1.5,8),0));
        profile.segment(new Frame(8,new Point(0,1.5,8),0),new Frame(16,new Point(0,.5,16),0));
        assertTrue(profile.half(5,1));assertFalse(profile.half(8,1));assertTrue(profile.half(11,1));
    }
    @Test void flatAndValleyAreNotLoweredAndExactNegativeBoundariesStayFinite() {
        var profile=new HeightProfile();
        profile.segment(new Frame(0,new Point(0,-1,0),0),new Frame(16,new Point(0,-1,16),0));
        assertFalse(profile.half(8,-1));
        profile.segment(new Frame(16,new Point(0,-1,16),0),new Frame(24,new Point(0,-3,24),0));
        profile.segment(new Frame(24,new Point(0,-3,24),0),new Frame(32,new Point(0,-1,32),0));
        assertFalse(profile.half(24,-3));
        assertTrue(profile.runs().stream().allMatch(r->r.end()>r.start()));
    }
    @Test void undoEncodingRetainsBothOptionsAndAcceptsVersionOneShape() {
        for(boolean roads:new boolean[]{false,true})for(boolean halves:new boolean[]{false,true}) {
            var options=new LoftOptions(true,roads,halves);assertEquals(options,LoftOptions.decodeShape(options.encodeShape(2)));
            for(int shape:new int[]{0,1,3})assertEquals(shape,options.encodeShape(shape));
        }
        assertEquals(new LoftOptions(true,false,true),LoftOptions.decodeShape(4));
        for(int shape=0;shape<4;shape++)assertFalse(LoftOptions.decodeShape(shape).enabled());
    }
}
