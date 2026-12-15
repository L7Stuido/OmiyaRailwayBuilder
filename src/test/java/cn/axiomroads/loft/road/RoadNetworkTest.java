package cn.axiomroads.loft.road;

import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.core.RoadConnections;
import cn.axiomroads.loft.core.RoadPlan.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static cn.axiomroads.loft.road.RoadProject.*;
import static org.junit.jupiter.api.Assertions.*;

class RoadNetworkTest {
    static V p(double x,double z){return new V(x+.5,64,z+.5);}
    static Route route(int id,V... points){return new Route(id,List.of(points),Profile.standard(11,2,false),Flow.BOTH,false,false,false,0);}
    static Plan build(Route... routes){return RoadPlanner.plan(new Design(List.of(routes),Map.of(),false,true,5));}
    static Block at(Plan plan,int x,int z){
        return plan.blocks().stream().filter(b->b.x()==x&&b.z()==z).findFirst().orElseThrow(()->new AssertionError("hole "+x+","+z));
    }
    static Route main(){return route(1,p(-80,0),p(80,0));}
    @Test void extendingBeforeP1PreservesDirectionAndExistingJunctionSettings(){
        var first=route(1,p(0,0),p(90,0)).options(Flow.REVERSE,false,false);
        var other=route(2,p(-40,60),p(-40,-60),p(40,-60),p(40,60));
        var custom=new Settings(Join.CROSS,6,20,16,3,false,Map.of(new ArmKey(1,1),Turn.RESERVED));
        var design=new Design(List.of(first,other),Map.of(new Key(1,2,0),custom),false,true,5);
        var changed=design.extend(0,p(-90,0),true).extend(0,p(-120,0),true).extend(0,p(120,0),false);
        assertEquals(List.of(p(-120,0),p(-90,0),p(0,0),p(90,0),p(120,0)),changed.roads().getFirst().points());
        assertEquals(Flow.REVERSE,changed.roads().getFirst().flow());
        assertEquals(Map.of(new Key(1,2,1),custom),changed.options());
        var nodes=RoadPlanner.plan(changed).nodes();
        assertEquals(Settings.defaults(),nodes.getFirst().settings());
        assertEquals(custom,nodes.getLast().settings());
        assertEquals(2,design.roads().getFirst().points().size());
    }
    @Test void renumberAndDeletePreserveJunctionsOnSurvivingRoads(){
        var original=new Design(List.of(route(3,p(-60,0),p(60,0)),route(4,p(0,0),p(0,50)),
            route(5,p(30,-40),p(30,40))),Map.of(
                new Key(3,4,0),Settings.defaults(),
                new Key(3,5,2),new Settings(Join.CROSS,6,18,22,3,false,
                    Map.of(new ArmKey(5,-1),Turn.ISLAND,new ArmKey(3,1),Turn.RESERVED))),
            true,false,6.5);
        var restored=original.renumber();
        assertEquals(List.of(1,2,3),restored.roads().stream().map(Route::id).toList());
        assertEquals(Turn.ISLAND,restored.options().get(new Key(1,3,2)).turn(new ArmKey(3,-1)));
        var edited=restored.deleteRoad(1);
        assertEquals(original.roads().getLast().points(),edited.roads().getLast().points());
        assertEquals(Map.of(new Key(1,2,2),new Settings(Join.CROSS,6,18,22,3,false,
            Map.of(new ArmKey(2,-1),Turn.ISLAND,new ArmKey(1,1),Turn.RESERVED))),edited.options());
        assertEquals(2,restored.options().size());
        assertEquals(3,original.roads().getFirst().id());
        assertEquals(1,edited.deleteRoad(0).roads().getFirst().id());
    }
    @Test void deletingLastRoadStartsAnEditableRouteOneWithTheSameTemplate(){
        var profile=Profile.standard(7,1,true);
        var last=new Route(4,List.of(p(1,2),p(4,6)),profile,Flow.FORWARD,false,true,true,3);
        var original=new Design(List.of(last),Map.of(),true,false,6.5);
        var reset=original.deleteRoad(0);
        var first=new Route(1,List.of(),profile,Flow.BOTH,true,false,false,3);
        assertEquals(new Design(List.of(first),Map.of(),true,false,6.5),reset);
        assertEquals(List.of(last),original.roads());
    }
    @Test void crossAndWalk(){
        var result=build(main(),route(2,p(0,-64),p(0,64)));
        assertTrue(result.issues().isEmpty(),result.issues().toString());
        assertEquals(Join.CROSS,result.nodes().getFirst().kind());
        assertEquals(0,at(result,0,0).material());
        assertTrue(at(result,6,32).walk());
        assertFalse(at(result,6,0).walk());
        for(int n=-60;n<=60;n++)for(int m=-5;m<=5;m++)assertFalse(at(result,n,m).walk());
        assertTrue(result.blocks().stream().anyMatch(b->b.material()==105));
        assertTrue(result.blocks().stream().anyMatch(b->b.material()==118));
    }
    @Test void tee(){
        var result=build(main(),route(2,p(0,60),p(0,4)));
        assertEquals(3,result.nodes().getFirst().arms().size());
        assertTrue(at(result,0,-6).walk());
        assertFalse(at(result,0,6).walk());
    }
    @Test void stopBarClosesTheInboundLanesAndKeepsCornersUnpainted(){
        var dashes=List.of(0,0,0,125,125,125);
        var profile=new Profile(17,5,5,false,List.of(new Stripe(-8,List.of(125)),new Stripe(-4,dashes),
            new Stripe(0,List.of(113)),new Stripe(4,dashes),new Stripe(8,List.of(125))));
        var roads=List.of(main().profile(profile,0),route(2,p(0,-64),p(0,64)).profile(profile,0));
        for(boolean left:new boolean[]{false,true}){
            var plan=RoadPlanner.plan(new Design(roads,Map.of(),left,true,5));
            assertTrue(plan.issues().isEmpty());
            assertEquals(32,plan.blocks().stream().filter(b->b.material()==118).count());
            for(int side:new int[]{-1,1}){
                int inbound=left?-side:side;
                for(int i=0;i<=7;i++){
                    Block stop=at(plan,inbound*i,side*17);
                    assertEquals(118,stop.material());
                    assertEquals(side==1?0:2,stop.rotation());
                }
                assertEquals(113,at(plan,0,side*18).material());
                assertEquals(125,at(plan,inbound*4,side*18).material());
                assertEquals(125,at(plan,inbound*8,side*16).material());
                assertEquals(0,at(plan,inbound*8,side*15).material());
            }
            for(Block b:plan.blocks()){
                if(Math.abs(b.x())<=15&&Math.abs(b.z())<=15)
                    assertTrue(b.material()==0||b.material()==105,b.toString());
            }
        }
    }
    @Test void changingOnlyTheMiddlePointHeightRebuildsBothSlopes(){
        var path=route(1,p(-40,0),p(0,0),p(40,0)).options(Flow.BOTH,true,false);
        var design=new Design(List.of(path),Map.of(),false,true,5);
        var raised=design.move(0,1,new V(.5,66.5,.5));
        var plan=RoadPlanner.plan(raised);
        assertTrue(plan.issues().isEmpty());
        assertEquals(133,at(plan,0,0).top());
        for(int side:new int[]{-1,1}){
            assertEquals(128,at(plan,side*40,0).top());
            assertTrue(at(plan,side*20,0).top()>128&&at(plan,side*20,0).top()<133);
        }
        assertEquals(64,design.roads().getFirst().points().get(1).y());
    }
    @Test void diagonal(){
        for(int angle:new int[]{35,55,70,90}){
            double r=Math.toRadians(angle);
            var result=build(route(1,p(-72,-24),p(72,24)),route(2,p(-72*Math.cos(r),-72*Math.sin(r)),p(72*Math.cos(r),72*Math.sin(r))));
            assertEquals(Join.CROSS,result.nodes().getFirst().kind());
            assertFalse(at(result,0,0).walk());
            assertTrue(result.issues().isEmpty(),result.issues().toString());
        }
    }
    @Test void bridge(){
        var result=build(main(),route(2,new V(.5,71,-60),new V(.5,71,60)));
        assertEquals(Join.OVERPASS,result.nodes().getFirst().kind());
        assertEquals(2,result.blocks().stream().filter(b->b.x()==0&&b.z()==0).count());
    }
    @Test void slopes(){
        var result=build(route(1,new V(0,64.5,0),new V(0,67,50),new V(0,61,120)));
        assertTrue(result.issues().isEmpty());
        assertTrue(result.blocks().stream().anyMatch(Block::half));
        for(int z=0;z<120;z++)assertEquals(at(result,0,z).top(),at(result,4,z).top());
    }
    @Test void mergeAndExit(){
        for(int direction:new int[]{1,-1}){
            var branch=new Route(2,direction==1?List.of(p(-60,24),p(0,6)):List.of(p(0,6),p(60,24)),
                Profile.standard(5,0,false),Flow.FORWARD,false,false,false,0);
            var result=build(main(),branch);
            assertEquals(direction==1?Join.MERGE:Join.EXIT,result.nodes().getFirst().kind());
            assertTrue(result.issues().isEmpty(),result.issues().toString());
            assertTrue(result.blocks().stream().anyMatch(b->b.material()==120||b.material()==121));
            assertFalse(at(result,direction*10,8).walk());
            for(int x=-77;x<77;x++)for(int z=-5;z<=5;z++)assertFalse(at(result,x,z).walk());
        }
    }
    @Test void gradeChangeBeforeMerge(){
        var branch=new Route(2,List.of(new V(-59.5,62,24.5),p(0,6)),Profile.standard(5,0,false),Flow.FORWARD,false,false,false,0);
        var result=build(main(),branch);
        assertTrue(result.issues().isEmpty(),result.issues().toString());
        assertEquals(128,at(result,80,0).top());
        assertEquals(128,at(result,-80,0).top());
    }
    @Test void opposingSidesRebuildOnlyTheirOwnRampMarkings(){
        var profile=Profile.standard(5,1,false);
        var merge=route(2,p(-60,24),p(0,6)).profile(profile,0).options(Flow.FORWARD,false,true);
        var exit=route(3,p(-10,-6),p(-70,-24)).profile(profile,0).options(Flow.FORWARD,false,true);
        var plan=build(main(),merge,exit);
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        for(int x=1;x<14;x++){
            assertEquals(113,at(plan,x,0).material());
            for(int side:new int[]{-1,1}){
                assertEquals(125,at(plan,x,side*9).material());
                assertTrue(at(plan,x,side*10).walk());
                assertFalse(at(plan,x,side*8).walk());
            }
        }
        for(int z:new int[]{-5,5})
            assertTrue(java.util.stream.IntStream.range(0,14).anyMatch(x->at(plan,x,z).material()==0));
    }
    @Test void adjacentMergeAndExitShareOneAuxiliaryLane(){
        var profile=Profile.standard(5,1,false);
        var merge=route(2,p(-93,24),p(-33,6)).profile(profile,0).options(Flow.FORWARD,false,true);
        var exit=route(3,p(33,6),p(93,24)).profile(profile,0).options(Flow.FORWARD,false,true);
        var plan=build(main(),merge,exit);
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        for(int x=-32;x<=32;x++){
            assertEquals(125,at(plan,x,9).material());
            assertTrue(at(plan,x,10).walk());
            // The gore's corner tile projects one cell beyond each nose.
            for(int z=6;z<=8;z++){
                var b=at(plan,x,z);
                assertFalse(b.walk());
                if(Math.abs(x)<32||z>6)assertEquals(0,b.material(),b.toString());
            }
        }
        var other=exit.points(List.of(p(-75,24),p(-15,6)));
        assertTrue(build(main(),merge,other).issues().stream().anyMatch(i->i.reason().contains("同侧匝道")));
    }
    @Test void dualRampGoresJoinAtAllThreeEndsAndCloseTheWideEnd(){
        var profile=Profile.standard(5,1,false);
        var merge=route(2,p(-60,24),p(0,6)).profile(profile,0).options(Flow.FORWARD,false,true);
        var exit=route(3,p(-10,-6),p(-70,-24)).profile(profile,0).options(Flow.FORWARD,false,true);
        var plan=build(main(),merge,exit);
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        for(int side:new int[]{-1,1}){
            var tips=plan.blocks().stream().filter(b->b.z()*side>0&&(b.material()==122||b.material()==123)).toList();
            assertEquals(3,tips.size(),tips.toString());
            for(var tip:tips){
                var facing=Facing.values()[tip.rotation()];
                var next=at(plan,tip.x()+facing.dx,tip.z()+facing.dz);
                assertTrue(next.material()==125||next.material()==106,next.toString());
                var tile=new Tile(Kind.WHITE,next.material()==106,Facing.values()[next.rotation()],next.half());
                assertTrue(RoadConnections.exits(tile).contains(RoadConnections.opposite(facing)));
            }
            for(int d=6;d<=9;d++){
                int z=d*side;
                int first=plan.blocks().stream().filter(b->b.z()==z&&b.material()>0&&b.material()!=125&&b.material()!=106)
                    .mapToInt(Block::x).min().orElseThrow();
                assertTrue(at(plan,first-1,z).walk(),"unprotected edge "+first+","+z);
            }
        }
    }
    @Test void flippingAnEditedProfilePreservesTravelAndRouteHistory(){
        var line=new Stripe(2,List.of(125,0,125));
        var original=main().profile(new Profile(7,1,3,false,List.of(line)),2).options(Flow.REVERSE,true,true);
        var flipped=original.flipTemplate();
        assertTrue(flipped.mirrored());
        assertEquals(new Profile(7,3,1,false,List.of(new Stripe(-2,line.pattern()))),flipped.profile());
        assertEquals(original.points(),flipped.points());
        assertEquals(original.flow(),flipped.flow());
        assertEquals(original,flipped.flipTemplate());
        assertTrue(flipped.points(original.points()).profile(flipped.profile(),2).mirrored());
        assertFalse(flipped.profile(Profile.standard(5,0,false),3).mirrored());
    }
    @Test void slopingDiagonalGoreIsContinuousAndPavedThroughTheNose(){
        for(int angle:new int[]{-12,0,20,40,90,151,221,301}){
            double theta=Math.toRadians(angle);
            V along=new V(Math.cos(theta),0,Math.sin(theta));
            V out=side(along).mul(-1);
            V center=new V(.5,-55.5,.5);
            var main=route(1,center.sub(along.mul(80)),center.add(along.mul(80)))
                .profile(Profile.standard(17,1,false),0);
            for(int offset:new int[]{20,24,32}){
                var ramp=route(2,atY(center.sub(along.mul(60)).add(out.mul(offset)),-57.5),center.add(out.mul(9)))
                    .profile(Profile.standard(5,1,false),0).options(Flow.FORWARD,false,true);
                Plan plan=build(main,ramp);
                assertTrue(plan.issues().isEmpty(),plan.issues().toString());
                Map<Long,Block> cells=new HashMap<>();
                Set<Long> paint=new HashSet<>();
                for(var b:plan.blocks()){
                    long k=key(b.x(),b.z());
                    cells.put(k,b);
                    if(b.material()!=0&&b.material()!=106&&b.material()!=125&&b.material()!=113&&b.material()!=117)
                        paint.add(k);
                }
                assertTrue(paint.size()>36,"short gore at "+angle);
                var queue=new ArrayDeque<Long>();
                queue.add(paint.iterator().next());
                while(!queue.isEmpty()){
                    long k=queue.remove();
                    if(!paint.remove(k))continue;
                    Block b=cells.get(k);
                    for(var direction:Facing.values())queue.add(key(b.x()+direction.dx,b.z()+direction.dz));
                }
                assertTrue(paint.isEmpty(),"detached gore at "+angle);
                for(int i=0;i<=20;i++){
                    for(double distance=7;distance<=10;distance+=.25){
                        var at=center.sub(along.mul(i)).add(out.mul(distance));
                        var block=cells.get(key(grid(at.x()),grid(at.z())));
                        assertNotNull(block,"hole at "+at);
                        assertFalse(block.walk(),"curb at "+at);
                    }
                }
            }
        }
    }
    @Test void mergePreservesTemplateDashesAcrossTheRebuiltMainRoad(){
        Stripe dashes=new Stripe(2,List.of(125,125,125,0,0));
        var profile=new Profile(11,2,2,false,List.of(dashes));
        Route branch=route(2,p(-60,24),p(0,6)).options(Flow.FORWARD,false,false)
            .profile(Profile.standard(5,0,false),0);
        var plan=build(main().profile(profile,0),branch);
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        for(int x=-65;x<=65;x++){
            assertEquals(dashes.at(x+80),at(plan,x,-2).material(),"main road at x="+x);
        }
    }
    @Test void eachOuterRampTileMeetsTheNextTexture(){
        for(int angle:new int[]{0,15,30,45,60,90,180,270}){
            double radians=Math.toRadians(angle);
            V along=new V(Math.cos(radians),0,Math.sin(radians));
            for(int direction:new int[]{1,-1})for(int side:new int[]{1,-1}){
                for(int width:new int[]{4,5,6})for(int offset:new int[]{20,24,28,34}){
                    checkOuterEdge(along,direction,side,width,offset,64);
                    checkOuterEdge(along,direction,side,width,offset,62);
                }
            }
        }
    }
    private void checkOuterEdge(V axis,int direction,int side,int width,int offset,int y){
        V origin=p(0,0);
        V outward=side(axis).mul(-side);
        V forward=axis.mul(direction);
        Route main=route(1,origin.sub(axis.mul(80)),origin.add(axis.mul(80)));
        V far=atY(origin.sub(forward.mul(60)).add(outward.mul(offset)),y);
        V tip=origin.add(outward.mul(6));
        var branch=new Route(2,direction==1?List.of(far,tip):List.of(tip,far),
            Profile.standard(width,0,false),Flow.FORWARD,false,false,false,0);
        var plan=RoadPlanner.plan(new Design(List.of(main,branch),Map.of(),side<0,true,5));
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        assertEquals(direction==1?Join.MERGE:Join.EXIT,plan.nodes().getFirst().kind());
        Map<Long,Block> cells=new HashMap<>();
        Block current=null;
        for(Block block:plan.blocks()){
            cells.put(key(block.x(),block.z()),block);
            V pos=new V(block.x(),0,block.z());
            if(pos.dot(forward)>48&&pos.dot(forward)<62&&Math.abs(pos.dot(outward)-5)<1
                    &&(block.material()==125||block.material()==106))current=block;
        }
        // Follow the actual white texture ports backwards from the main road,
        // across the taper and the connector, then well into the normal branch.
        Facing entry=null;
        for(int step=0;step<200;step++){
            assertNotNull(current,"gap in ramp pavement");
            assertTrue(current.material()==125||current.material()==106,"missing edge "+current);
            var tile=new Tile(Kind.WHITE,current.material()==106,Facing.values()[current.rotation()],current.half());
            Set<Facing> ports=RoadConnections.exits(tile);
            if(entry!=null)assertTrue(ports.contains(entry),"wrong port "+entry+" at "+current);
            V pos=new V(current.x(),0,current.z());
            if(pos.dot(forward)<-45&&pos.dot(outward)>14)return;
            Facing exit=null;
            for(Facing port:ports){
                if(port==entry)continue;
                if(entry!=null||port.dx*forward.x()+port.dz*forward.z() < -1e-6)exit=port;
            }
            assertNotNull(exit);
            entry=RoadConnections.opposite(exit);
            current=cells.get(key(current.x()+exit.dx,current.z()+exit.dz));
        }
        fail("outer edge did not reach the branch");
    }
    @Test void separateTurnLanes(){
        for(boolean left:new boolean[]{false,true})for(Turn turn:List.of(Turn.WIDEN,Turn.ISLAND)){
            Route branch=route(2,p(0,-64),p(0,64));
            Settings options=new Settings(Join.CROSS,5,24,20,4,true,Map.of(new ArmKey(2,1),turn));
            var plan=RoadPlanner.plan(new Design(List.of(main(),branch),Map.of(new Key(1,2,0),options),left,true,5));
            assertTrue(plan.issues().isEmpty(),plan.issues().toString());
            assertFalse(at(plan,left?-8:8,17).walk());
            assertTrue(at(plan,left?-10:10,17).walk());
            assertTrue(at(plan,6,46).walk());
        }
    }
    @Test void parallelAndUnderpass(){
        assertTrue(build(main(),route(2,p(-80,20),p(80,20))).nodes().isEmpty());
        var underpass=build(main(),route(2,new V(0,67,-64),new V(0,67,64)));
        assertFalse(underpass.issues().isEmpty());
    }
    @Test void noChangeToUnconnectedExisting(){
        var old=main();
        var scan=new Route(1,old.points(),old.profile(),Flow.BOTH,false,false,true,0);
        assertTrue(build(scan).blocks().isEmpty());
    }
    @Test void throughCrossingOnSlope(){
        var plan=build(route(1,new V(-60,61,0),new V(60,67,0)),route(2,p(0,-60),p(0,60)));
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
    }
    @Test void branchRemainsAttachedWhenMovingMain(){
        var d=new Design(List.of(main(),route(2,p(0,0),p(0,50))),Map.of(),false,true,5);
        var moved=d.move(0,1,p(80,20));
        assertEquals(p(0,10),moved.roads().get(1).points().getFirst());
        assertEquals(3,RoadPlanner.plan(moved).nodes().getFirst().arms().size());
    }
    @Test void curvedRoadWithTwoJunctions(){
        Route road=route(1,p(-96,0),p(0,-20),p(96,0)).options(Flow.BOTH,true,false);
        var plan=build(road,route(2,p(-42,-60),p(-42,60)),route(3,p(42,-60),p(42,60)));
        assertTrue(plan.issues().isEmpty(),plan.issues().toString());
        assertEquals(2,plan.nodes().size());
    }
}
