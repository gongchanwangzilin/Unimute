package net.minecraftforge.client.event;

import net.minecraft.class_310;
import net.minecraft.class_4184;
import net.minecraft.class_5636;
import net.minecraft.class_6854;
import net.minecraft.class_757;
import net.minecraft.class_758;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ViewportEvent}
 *
 * <p>视角渲染的可调点（雾、雾色、相机角度、原始 FOV）。原版类型名按运行期 intermediary 写法：
 * {@code GameRenderer} = {@code class_757}、{@code Camera} = {@code class_4184}、
 * {@code FogRenderer.FogMode} = {@code class_758.class_4596}、
 * {@code FogType} = {@code class_5636}、{@code FogShape} = {@code class_6854}。
 *
 * <p><b>{@code RenderFog} 的取消语义是硬约束</b>：上游原话是「平面距离的改动<b>必须</b>取消事件才生效」。
 * 所以我们只存值、不替模组做决定——派发方读到「已取消」才把三个距离写回渲染器。
 *
 * <p><b>已实现</b>（成员名、描述符、嵌套层级、构造器可见性逐条对齐上游 47.4.28）：
 * {@code ViewportEvent}（{@code getRenderer()}/{@code getCamera()}/{@code getPartialTick()}）、
 * {@code RenderFog}（可取消；{@code getMode}/{@code getType}/{@code getFarPlaneDistance}/
 * {@code getNearPlaneDistance}/{@code getFogShape}/{@code setFarPlaneDistance}/{@code setNearPlaneDistance}/
 * {@code setFogShape}/{@code scaleFarPlaneDistance}/{@code scaleNearPlaneDistance}）、
 * {@code ComputeFogColor}（{@code getRed}/{@code setRed}/{@code getGreen}/{@code setGreen}/{@code getBlue}/
 * {@code setBlue}）、{@code ComputeCameraAngles}（{@code getYaw}/{@code setYaw}/{@code getPitch}/
 * {@code setPitch}/{@code getRoll}/{@code setRoll}）、{@code ComputeFog}（{@code getFOV}/{@code setFOV}/
 * {@code usedConfiguredFov}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的视角渲染钩子里）。上游 47.4.28 没有别的嵌套类与成员。
 */
public abstract class ViewportEvent extends Event {

    private final class_757 renderer;

    private final class_4184 camera;

    private final double partialTick;

    public ViewportEvent(class_757 renderer, class_4184 camera, double partialTick) {
        this.renderer = renderer;
        this.camera = camera;
        this.partialTick = partialTick;
    }

    public class_757 getRenderer() {
        return renderer;
    }

    public class_4184 getCamera() {
        return camera;
    }

    public double getPartialTick() {
        return partialTick;
    }

    /**
     * 画自定义雾（可取消：只有取消，平面距离与形状的改动才会被渲染器采纳）。
     *
     * <p>构造器的两个距离顺序是 {@code near, far}，而赋值顺序是 {@code far, near}——照抄上游，
     * 不要因为「看起来一样」而调换（调换即两个距离互换）。
     */
    @Cancelable
    public static class RenderFog extends ViewportEvent {

        private final class_758.class_4596 mode;

        private final class_5636 type;

        private float farPlaneDistance;

        private float nearPlaneDistance;

        private class_6854 fogShape;

        public RenderFog(class_758.class_4596 mode, class_5636 type, class_4184 camera, float partialTicks,
                float nearPlaneDistance, float farPlaneDistance, class_6854 fogShape) {
            super(class_310.method_1551().field_1773, camera, partialTicks);
            this.mode = mode;
            this.type = type;
            setFarPlaneDistance(farPlaneDistance);
            setNearPlaneDistance(nearPlaneDistance);
            setFogShape(fogShape);
        }

        /** 正在画的是天空雾还是地形雾。 */
        public class_758.class_4596 getMode() {
            return mode;
        }

        /** 雾的成因（水、岩浆、细雪……）。 */
        public class_5636 getType() {
            return type;
        }

        /** 雾结束处的远平面距离。 */
        public float getFarPlaneDistance() {
            return farPlaneDistance;
        }

        /** 雾开始处的近平面距离。 */
        public float getNearPlaneDistance() {
            return nearPlaneDistance;
        }

        /** 雾的形状。 */
        public class_6854 getFogShape() {
            return fogShape;
        }

        public void setFarPlaneDistance(float distance) {
            farPlaneDistance = distance;
        }

        public void setNearPlaneDistance(float distance) {
            nearPlaneDistance = distance;
        }

        /** 新形状只在事件被取消后才生效。 */
        public void setFogShape(class_6854 shape) {
            fogShape = shape;
        }

        public void scaleFarPlaneDistance(float factor) {
            farPlaneDistance *= factor;
        }

        public void scaleNearPlaneDistance(float factor) {
            nearPlaneDistance *= factor;
        }
    }

    /** 雾的颜色（不可取消：直接改三个通道）。 */
    public static class ComputeFogColor extends ViewportEvent {

        private float red;

        private float green;

        private float blue;

        public ComputeFogColor(class_4184 camera, float partialTicks, float red, float green, float blue) {
            super(class_310.method_1551().field_1773, camera, partialTicks);
            this.setRed(red);
            this.setGreen(green);
            this.setBlue(blue);
        }

        public float getRed() {
            return red;
        }

        public void setRed(float red) {
            this.red = red;
        }

        public float getGreen() {
            return green;
        }

        public void setGreen(float green) {
            this.green = green;
        }

        public float getBlue() {
            return blue;
        }

        public void setBlue(float blue) {
            this.blue = blue;
        }
    }

    /** 相机角度（可以加滚转，不可取消）。 */
    public static class ComputeCameraAngles extends ViewportEvent {

        private float yaw;

        private float pitch;

        private float roll;

        public ComputeCameraAngles(class_757 renderer, class_4184 camera, double renderPartialTicks, float yaw,
                float pitch, float roll) {
            super(renderer, camera, renderPartialTicks);
            this.setYaw(yaw);
            this.setPitch(pitch);
            this.setRoll(roll);
        }

        public float getYaw() {
            return yaw;
        }

        public void setYaw(float yaw) {
            this.yaw = yaw;
        }

        public float getPitch() {
            return pitch;
        }

        public void setPitch(float pitch) {
            this.pitch = pitch;
        }

        public float getRoll() {
            return roll;
        }

        public void setRoll(float roll) {
            this.roll = roll;
        }
    }

    /** 原始 FOV（设置项已应用、恶心效果之前那一步）。 */
    public static class ComputeFog extends ViewportEvent {

        private final boolean usedConfiguredFov;

        private double fov;

        public ComputeFog(class_757 renderer, class_4184 camera, double renderPartialTicks, double fov,
                boolean usedConfiguredFov) {
            super(renderer, camera, renderPartialTicks);
            this.usedConfiguredFov = usedConfiguredFov;
            this.setFOV(fov);
        }

        public double getFOV() {
            return fov;
        }

        public void setFOV(double fov) {
            this.fov = fov;
        }

        /** 这个基础值是从常量来的，还是从设置项里的 FOV 来的。 */
        public boolean usedConfiguredFov() {
            return usedConfiguredFov;
        }
    }
}
