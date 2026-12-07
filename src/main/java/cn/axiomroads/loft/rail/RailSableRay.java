package cn.axiomroads.loft.rail;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.*;
import dev.ryanhcode.sable.mixinterface.clip_overwrite.*;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;

/** Loaded only with Sable. Use the same render/interpolation pose as its native clip implementation. */
final class RailSableRay {
    private static Pose3dc pose(Level level, SubLevel plot) {
        return level instanceof LevelPoseProviderExtension provider ? provider.sable$getPose(plot) : plot.logicalPose();
    }

    static RailPickRay visible(Level level, ClipContext query, BlockHitResult nativeHit) {
        Vec3 from = query.getFrom(), to = query.getTo();
        Vec3 hit = nativeHit.getType() == HitResult.Type.MISS ? null : nativeHit.getLocation();
        if (query instanceof ClipContextExtension ext && ext.sable$doNotProject())
            return RailPickRay.bounded(from, to, hit);

        var frame = Sable.HELPER.getContaining(level, from);
        var endFrame = Sable.HELPER.getContaining(level, to);
        if (frame != endFrame) {
            if (frame != null) from = JOMLConversion.toMojang(pose(level, frame).transformPosition(JOMLConversion.toJOML(from)));
            if (endFrame != null) to = JOMLConversion.toMojang(pose(level, endFrame).transformPosition(JOMLConversion.toJOML(to)));
            frame = null;
        }
        if (hit != null) {
            var hitFrame = Sable.HELPER.getContaining(level, nativeHit.getBlockPos());
            if (hitFrame != frame) {
                var point = JOMLConversion.toJOML(hit);
                if (hitFrame != null) pose(level, hitFrame).transformPosition(point);
                if (frame != null) pose(level, frame).transformPositionInverse(point);
                hit = JOMLConversion.toMojang(point);
            }
        }
        return RailPickRay.bounded(from, to, hit);
    }
}
