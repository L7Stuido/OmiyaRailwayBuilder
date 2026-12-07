package cn.axiomroads.loft.rail;

import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.neoforged.fml.ModList;

/** Visible portion of the input ray. The native hit keeps its original block, face and location. */
record RailPickRay(Vec3 from, Vec3 to) {
    private static final boolean SABLE = ModList.get().isLoaded("sable");

    static RailPickRay visible(Level level, ClipContext query, BlockHitResult hit) {
        if (SABLE) return RailSableRay.visible(level, query, hit);
        return bounded(query.getFrom(), query.getTo(), hit.getType() == HitResult.Type.MISS ? null : hit.getLocation());
    }

    static RailPickRay bounded(Vec3 from, Vec3 to, Vec3 obstruction) {
        var delta = to.subtract(from);
        double lengthSq = delta.lengthSqr();
        if (!(lengthSq > 0) || !Double.isFinite(lengthSq)) return new RailPickRay(from, from);
        if (obstruction == null) return new RailPickRay(from, to);
        double fraction = Math.clamp(obstruction.subtract(from).dot(delta) / lengthSq, 0, 1);
        var point = from.add(delta.scale(fraction));
        // Allow roundoff from rotated plots at large storage coordinates.
        // An unrecognised coordinate frame must never extend the ray or expose objects behind the hit.
        return new RailPickRay(from, point.distanceToSqr(obstruction) <= 1e-10 ? point : from);
    }
}
