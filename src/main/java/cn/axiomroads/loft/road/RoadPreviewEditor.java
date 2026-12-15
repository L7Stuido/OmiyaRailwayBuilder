package cn.axiomroads.loft.road;

import cn.axiomroads.loft.AxiomRenderCompat;
import cn.axiomroads.loft.PreviewLines;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.moulberry.axiom.render.VertexConsumerProvider;
import cn.axiomroads.loft.core.RailPath.V;
import cn.axiomroads.loft.road.RoadProject.Design;
import cn.axiomroads.loft.road.RoadProject.Plan;
import com.moulberry.axiom.UserAction;
import com.moulberry.axiom.gizmo.Gizmo;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.modelling.GizmoList;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.world.phys.Vec3;

/** A separate set of Axiom handles keeps pen points and road control points independent. */
final class RoadPreviewEditor {
    private record Handle(int road, int point) {
        V position(Design design) { return design.roads().get(road).points().get(point); }
    }

    private final RoadClient client;
    private final ChunkedBlockRegion region;
    private final GizmoList tools = new GizmoList();
    private final List<Handle> handles = new ArrayList<>();
    private Design dragStart, displayed, calculating;
    private CompletableFuture<Plan> pending;
    private int undoCount, redoCount;
    private long nextRefresh;
    private boolean cancelled;

    RoadPreviewEditor(RoadClient client, ChunkedBlockRegion region) {
        this.client = client;
        this.region = region;
        displayed = client.design;
        for (int i = 0; i < displayed.roads().size(); i++) {
            var route = displayed.roads().get(i);
            if (route.existing()) continue;
            for (int j = 0; j < route.points().size(); j++) {
                var gizmo = new Gizmo(anchor(route.points().get(j)));
                gizmo.enableAxes = false;
                gizmo.translationSnapping = displayed.halves() ? 2 : 1;
                handles.add(new Handle(i, j));
                tools.getGizmos().add(gizmo);
                if (client.index == i && client.point == j) tools.setActiveGizmo(handles.size() - 1);
            }
        }
    }

    // Put the handle half a block above the road, clear of the preview surface.
    private static Vec3 anchor(V p) { return new Vec3(p.x(), p.y() + .5, p.z()); }

    boolean canSubmit() {
        return displayed == client.design && pending == null && dragStart == null
            && !tools.hasGrabbedGizmo() && client.conflicts().isEmpty();
    }

    String label() {
        if (!tools.hasActiveGizmo()) return "左键选点，拖动三轴调整位置和顶高";
        Handle handle = handles.get(tools.getActiveGizmoIndex());
        return "路线 " + (handle.road + 1) + " · P" + (handle.point + 1)
            + "  Y " + Math.round(handle.position(client.design).y() * 100) / 100.0 + "  拖动轴箭头调节";
    }

    UserAction.ActionResult action(UserAction action, boolean editable) {
        if (!editable) return UserAction.ActionResult.NOT_HANDLED;
        if (action == UserAction.LEFT_MOUSE && tools.leftClick()) {
            Handle active = handles.get(tools.getActiveGizmoIndex());
            client.index = active.road;
            client.point = active.point;
        } else if (action == UserAction.ESCAPE && dragStart != null) {
            client.design = dragStart;
            dragStart = null;
            cancelled = true;
            syncHandles();
        } else if (action == UserAction.ESCAPE && tools.hasActiveGizmo()) {
            tools.deselectActiveGizmo();
        } else if (action == UserAction.UNDO && undoCount > 0 && dragStart == null) {
            client.redo.push(client.design);
            client.design = client.undo.pop();
            undoCount--;
            redoCount++;
            syncHandles();
        } else if (action == UserAction.REDO && redoCount > 0 && dragStart == null) {
            client.undo.push(client.design);
            client.design = client.redo.pop();
            undoCount++;
            redoCount--;
            syncHandles();
        } else return UserAction.ActionResult.NOT_HANDLED;
        return UserAction.ActionResult.USED_STOP;
    }

    private void syncHandles() {
        for (int i = 0; i < handles.size(); i++) {
            Vec3 target = anchor(handles.get(i).position(client.design));
            var gizmo = tools.getGizmos().get(i);
            if (!target.equals(gizmo.getTargetVec())) gizmo.moveToVecInstantly(target);
        }
    }

    private void moveActive() {
        int selected = tools.getActiveGizmoIndex();
        if (selected < 0) return;
        Handle handle = handles.get(selected);
        Vec3 target = tools.getGizmos().get(selected).getTargetVec();
        if (dragStart == null) dragStart = client.design;
        double step = dragStart.halves() ? .5 : 1;
        double originalY = handle.position(dragStart).y();
        double y = target.y == originalY + .5 ? originalY : Math.round((target.y - .5) / step) * step;
        V point = new V(target.x, y, target.z);
        try {
            if (!point.equals(handle.position(client.design)))
                client.design = dragStart.move(handle.road, handle.point, point);
        } catch (IllegalArgumentException ex) {
            client.message = ex.getMessage();
        }
        syncHandles();
    }

    private void finishDrag() {
        if (dragStart == null) return;
        if (!dragStart.equals(client.design)) {
            client.remember(dragStart);
            undoCount = Math.min(undoCount + 1, client.undo.size());
            redoCount = 0;
        }
        dragStart = null;
    }

    void render(AxiomWorldRenderContext context, boolean editable) {
        if (editable) {
            boolean moved = tools.updateGizmos(context);
            if (cancelled) syncHandles();
            else if (moved) moveActive();
            if (!tools.hasGrabbedGizmo()) {
                cancelled = false;
                finishDrag();
            }
            refresh();
        }
        region.render(context, Vec3.ZERO, .9f, .2f);
        if (!client.conflicts().isEmpty()) drawConflicts(context);
        if (editable) tools.renderGizmos(context);
    }

    private void drawConflicts(AxiomWorldRenderContext context) {
        var pose = context.poseStack();
        pose.pushPose();
        try {
            pose.translate(-context.x(), -context.y(), -context.z());
            var provider = VertexConsumerProvider.shared();
            var builder = provider.begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
            for (var issue : client.conflicts()) {
                V p = issue.at();
                PreviewLines.box(builder, pose.last(), new Vec3(Math.floor(p.x()), Math.floor(p.y()), Math.floor(p.z())));
                PreviewLines.line(builder, pose.last(), anchor(p), anchor(p).add(0, 4, 0));
            }
            AxiomRenderCompat.lines(provider.build(), 1, .15f, .1f, true);
        } finally {
            pose.popPose();
        }
    }

    // Keep at most one geometry calculation in flight. Only the client thread
    // may read the level, resolve mod states or replace the Axiom preview.
    private void refresh() {
        if (pending != null && pending.isDone()) {
            displayed = calculating;
            if (displayed == client.design) {
                try {
                    client.applyPreview(pending.join(), displayed, region);
                } catch (RuntimeException ex) {
                    Throwable reason = ex instanceof CompletionException ? ex.getCause() : ex;
                    client.invalidate(region);
                    client.message = Objects.toString(reason.getMessage(), "请调整控制点");
                }
            }
            pending = null;
        }
        if (pending != null || displayed == client.design) return;
        client.message = "更新公路预览…";
        long now = System.nanoTime();
        if (dragStart != null && now < nextRefresh) return;
        nextRefresh = now + 100_000_000L;
        Design snapshot = client.design;
        calculating = snapshot;
        pending = CompletableFuture.supplyAsync(() -> RoadPlanner.plan(snapshot));
    }

    void close() {
        finishDrag();
        if (pending != null) pending.cancel(false);
    }
}
