package cn.axiomroads.loft.core;

import java.util.*;
import cn.axiomroads.loft.core.GridLine.Cell;

/** Sparse clipboard; zero is absent, -1 is an explicit excavation mask. */
public final class LoftTemplate {
    public final int width,height,depth;
    private final Map<Cell,Integer> states,priorities=new HashMap<>();
    private final Map<Integer,List<Cell>> slices=new HashMap<>();
    private final int empty,padding;
    public LoftTemplate(int width,int height,int depth,int[] data) {
        this(width,height,depth,dense(width,height,depth,data),0);
    }
    private static Map<Cell,Integer> dense(int w,int h,int d,int[] data) {
        if(w<1||h<1||d<1||(long)w*h>data.length||(long)w*h*d!=data.length)throw new IllegalArgumentException("Invalid clipboard dimensions");
        var result=new HashMap<Cell,Integer>();int i=0;
        for(int z=0;z<d;z++)for(int y=0;y<h;y++)for(int x=0;x<w;x++){int s=data[i++];if(s!=0)result.put(new Cell(x,y,z),s);}
        return result;
    }
    public LoftTemplate(int width,int height,int depth,Map<Cell,Integer> states,int empty) {
        this(width,height,depth,states,empty,0);
    }
    public LoftTemplate(int width,int height,int depth,Map<Cell,Integer> states,int empty,int padding) {
        this.padding=padding;
        if(width<1||height<1||depth<1)throw new IllegalArgumentException("Invalid clipboard dimensions");
        this.width=width;this.height=height;this.depth=depth;this.states=Map.copyOf(states);this.empty=empty;
        record Row(int y,int z){} record Column(int x,int y){}
        var rows=new HashMap<Row,List<Cell>>();var columns=new HashMap<Column,List<Cell>>();
        for(var e:states.entrySet()) {
            var p=e.getKey();if(p.x()<0||p.x()>=width||p.y()<0||p.y()>=height||p.z()<0||p.z()>=depth)throw new IllegalArgumentException("Invalid clipboard coordinate");
            if(e.getValue()==0||e.getValue()==empty)continue;
            slices.computeIfAbsent(p.z(),k->new ArrayList<>()).add(p);
            rows.computeIfAbsent(new Row(p.y(),p.z()),k->new ArrayList<>()).add(p);
            columns.computeIfAbsent(new Column(p.x(),p.y()),k->new ArrayList<>()).add(p);
        }
        for(var list:slices.values())list.sort(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x));
        for(var list:rows.values()) {
            list.sort(Comparator.comparingInt(Cell::x));
            for(int a=0;a<list.size();) {int b=a+1;while(b<list.size()&&list.get(b).x()==list.get(b-1).x()+1&&states.get(list.get(b)).equals(states.get(list.get(a))))b++;
                for(int i=a;i<b;i++)priorities.put(list.get(i),b-a);a=b;}
        }
        for(var list:columns.values()) {
            list.sort(Comparator.comparingInt(Cell::z));int n=list.size();
            if(n==depth&&list.stream().allMatch(p->states.get(p).equals(states.get(list.getFirst()))))continue;
            int start=0;while(start<n&&list.get(start).z()==Math.floorMod(list.get((start+n-1)%n).z()+1,depth)&&states.get(list.get(start)).equals(states.get(list.get((start+n-1)%n))))start++;
            for(int a=0;a<n;) {int b=a+1;while(b<n){var p=list.get((start+b)%n);var q=list.get((start+b-1)%n);if(p.z()!=Math.floorMod(q.z()+1,depth)||!states.get(p).equals(states.get(q)))break;b++;}
                for(int i=a;i<b;i++)priorities.merge(list.get((start+i)%n),b-a,Math::min);a=b;}
        }
    }
    public int state(int x,int y,int z){return x<0||x>=width||y<0||y>=height?0:states.getOrDefault(new Cell(x,y,Math.floorMod(z,depth)),x<padding||x>=width-padding?0:empty);}
    public int priority(int x,int y,int z){return priorities.getOrDefault(new Cell(x,y,Math.floorMod(z,depth)),width);}
    public long work(int z){return empty==0?slices.getOrDefault(Math.floorMod(z,depth),List.of()).size():(long)width*height;}
    public Iterable<Cell> cells(int z) {
        int slice=Math.floorMod(z,depth);if(empty==0)return slices.getOrDefault(slice,List.of());
        return ()->new Iterator<>(){long i;public boolean hasNext(){return i<(long)width*height;}public Cell next(){if(!hasNext())throw new NoSuchElementException();long v=i++;return new Cell((int)(v%width),(int)(v/width),slice);}};
    }
    public boolean strip(int x,int y,int z){return depth>1&&state(x,y,z)>0&&state(x,y,z-1)==0&&state(x,y,z+1)==0;}
    public int pivot(){return (width-1)/2;}
}
