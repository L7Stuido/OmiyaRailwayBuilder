package cn.axiomroads.loft.core;

/** Camera-relative overlay: preserve each ray while staying inside the far plane. */
public final class FarPreview {
    private FarPreview() {}
    public static RailPath.V project(RailPath.V world,RailPath.V camera,double radius) {
        var relative=world.sub(camera);double distance=relative.length();
        return distance>radius?relative.mul(radius/distance):relative;
    }
}
