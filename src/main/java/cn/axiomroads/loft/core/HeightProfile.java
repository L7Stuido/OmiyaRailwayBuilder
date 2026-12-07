package cn.axiomroads.loft.core;

import java.util.*;

/** Shared chainage-based half-height mask for every lane and asphalt column. */
public final class HeightProfile {
    public record Run(double start, double end, int y) {}
    private final List<Run> runs = new ArrayList<>();

    public void segment(ConnectedLoft.Frame a, ConnectedLoft.Frame b) {
        if(b.s()<=a.s())return;
        double y0=a.center().y(),dy=b.center().y()-y0;
        double t=0;
        while(t<1-1e-12) {
            double value=y0+dy*t;
            int y=(int)Math.floor(value+(dy<0?-1e-9:1e-9));
            double next=dy==0?1:Math.min(1,((dy>0?y+1:y)-y0)/dy);
            if(next<=t+1e-12)next=1;
            append(a.s()+(b.s()-a.s())*t,a.s()+(b.s()-a.s())*next,y);
            t=next;
        }
    }
    private void append(double start,double end,int y) {
        if(end-start<1e-10)return;
        if(!runs.isEmpty() && runs.getLast().y==y) {
            Run last=runs.removeLast();runs.add(new Run(last.start,end,y));
        } else runs.add(new Run(start,end,y));
    }
    public boolean half(double station,int baseY) {
        if(runs.isEmpty())return false;
        int lo=0,hi=runs.size()-1;
        while(lo<hi){int mid=(lo+hi)/2;if(station>runs.get(mid).end)lo=mid+1;else hi=mid;}
        int index=lo;
        // A vertical grid transition can assign an upper cell to the boundary station.
        if(runs.get(index).y!=baseY) {
            if(index+1<runs.size() && runs.get(index+1).y==baseY)index++;
            else if(index>0 && runs.get(index-1).y==baseY)index--;
            else return false;
        }
        Run r=runs.get(index);double middle=(r.start+r.end)/2;
        boolean lowerBefore=index>0&&runs.get(index-1).y<r.y;
        boolean lowerAfter=index+1<runs.size()&&runs.get(index+1).y<r.y;
        // A crest has two downhill edges: split the half-height allocation between
        // both ends, leaving the central half at full height.
        if(lowerBefore && lowerAfter) {
            double quarter=(r.end-r.start)/4;
            return station<=r.start+quarter+1e-9 || station>=r.end-quarter-1e-9;
        }
        return lowerBefore&&station<=middle+1e-9 || lowerAfter&&station>=middle-1e-9;
    }
    public List<Run> runs(){return List.copyOf(runs);}
}
