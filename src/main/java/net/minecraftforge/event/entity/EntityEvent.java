package net.minecraftforge.event.entity;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import net.minecraft.class_1297;
import net.minecraft.class_4048;
import net.minecraft.class_4050;
import net.minecraft.class_4076;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 实体事件的基类（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.event.entity.EntityEvent}）。
 *
 * <p>上游成员集合（{@code javap -p} 原文）：
 * <ul>
 *   <li>{@code EntityEvent(Entity)}、{@code getEntity(): Entity}、{@code private final Entity entity}；</li>
 *   <li>四个嵌套事件 {@link EntityConstructing}、{@link EnteringSection}、{@link Size}、{@link EyeHeight}。</li>
 * </ul>
 * 本类是 {@code LivingEvent}/{@code PlayerEvent} 的根，114 个事件类建在它之上，所以成员集合必须与上游逐条对齐。
 *
 * <p>类型映射（{@code libs/maps/mojmap-intermediary} 逐条核对）：{@code Entity} → {@code class_1297}、
 * {@code Pose} → {@code class_4050}、{@code EntityDimensions} → {@code class_4048}、
 * {@code SectionPos} → {@code class_4076}。模组字节码的描述符里就是这些 intermediary 名，
 * 换成别的名字链接期就是 {@code NoSuchMethodError}。
 *
 * <p><b>与上游唯一的行为差异</b>：上游给 {@code Entity} 打补丁加了 public 访问器
 * {@code getEyeHeightAccess(Pose, EntityDimensions)}（1.20.1 分支的补丁原文：
 * {@code return this.m_6380_(pose, size);}，即纯转发到受保护的
 * {@code Entity#getEyeHeight(Pose, EntityDimensions)}）。{@code class_1297} 不是我们的类、也不是我们的补丁目标，
 * 所以 {@link Size#setNewSize(net.minecraft.class_4048, boolean)} 用反射调用同一条
 * {@code class_1297#method_18378(Pose, EntityDimensions)}——语义与上游的访问器逐字节一致，
 * 调不通时抛异常而不是折成假值。
 */
public class EntityEvent extends Event {

    private final class_1297 entity;

    public EntityEvent(class_1297 entity) {
        this.entity = entity;
    }

    public class_1297 getEntity() {
        return entity;
    }

    /**
     * 实体正在被构造时触发——它在 {@code Entity} 的构造器里就被触发，所以实体（子类）可能还没初始化完。
     *
     * <p>上游同样不可取消（没有 {@link Cancelable}）、没有结果（没有 {@code HasResult}）。
     */
    public static class EntityConstructing extends EntityEvent {

        public EntityConstructing(class_1297 entity) {
            super(entity);
        }
    }

    /**
     * 实体进入另一个 section 时触发（客户端与服务端都会触发）。section 是 16×16×16 的方块格。
     *
     * <p>新生成的实体不触发本事件；只有从一格移动到另一格才触发。上游同样不可取消、没有结果。
     *
     * <p>上游保留的两个 {@code long} 是<b>打包后的 section 坐标</b>（{@code SectionPos} 的 long 形态），
     * 取各轴走 {@code SectionPos} 的静态方法，免得每次触发都分配一个 {@code SectionPos} 对象。
     */
    public static class EnteringSection extends EntityEvent {

        private final long packedOldPos;
        private final long packedNewPos;

        public EnteringSection(class_1297 entity, long packedOldPos, long packedNewPos) {
            super(entity);
            this.packedOldPos = packedOldPos;
            this.packedNewPos = packedNewPos;
        }

        /** 旧 section 的打包坐标。 */
        public long getPackedOldPos() {
            return packedOldPos;
        }

        /** 新 section 的打包坐标。 */
        public long getPackedNewPos() {
            return packedNewPos;
        }

        /** 旧 section 的坐标（上游是 {@code SectionPos.of(packedOldPos)}）。 */
        public class_4076 getOldPos() {
            return class_4076.method_18677(packedOldPos);
        }

        /** 新 section 的坐标（上游是 {@code SectionPos.of(packedNewPos)}）。 */
        public class_4076 getNewPos() {
            return class_4076.method_18677(packedNewPos);
        }

        /** 这次变化是否跨 chunk。为 {@code false} 时只有 section 的 Y 变了。 */
        public boolean didChunkChange() {
            return class_4076.method_18686(packedOldPos) != class_4076.method_18686(packedNewPos)
                    || class_4076.method_18690(packedOldPos) != class_4076.method_18690(packedNewPos);
        }
    }

    /**
     * 实体尺寸事件。
     *
     * <p>上游在 1.20.1 把整族 Eye/Size 钩子标了 {@code @Deprecated(forRemoval = true, since = "1.20.1")}
     * （"Remove Entity Eye/Size hooks, as they need to be redesigned"），我们照抄这个标记：
     * 仍有模组在监听它，删掉就是运行期 {@code NoSuchMethodError}。
     *
     * <p><b>注意</b>：本事件也在 {@code Entity} 的构造器里触发，此时实体可能还没初始化完。
     * 改了玩家尺寸的话，通常还要一并改 eye height——这正是
     * {@link #setNewSize(net.minecraft.class_4048, boolean)} 存在的理由。
     */
    @Deprecated(forRemoval = true, since = "1.20.1")
    public static class Size extends EntityEvent {

        private final class_4050 pose;
        private final class_4048 originalSize;
        private class_4048 newSize;
        private final float oldEyeHeight;
        private float newEyeHeight;

        /** 上游的二元兼容构造器：eye height 填 {@code 1.0f}（只为止住链接期，不参与语义）。 */
        public Size(class_1297 entity, class_4050 pose, class_4048 size) {
            this(entity, pose, size, 1.0f);
        }

        public Size(class_1297 entity, class_4050 pose, class_4048 size, float defaultEyeHeight) {
            this(entity, pose, size, size, defaultEyeHeight, defaultEyeHeight);
        }

        public Size(class_1297 entity, class_4050 pose, class_4048 oldSize, class_4048 newSize,
                    float oldEyeHeight, float newEyeHeight) {
            super(entity);
            this.pose = pose;
            this.originalSize = oldSize;
            this.newSize = newSize;
            this.oldEyeHeight = oldEyeHeight;
            this.newEyeHeight = newEyeHeight;
        }

        public class_4050 getPose() {
            return pose;
        }

        public class_4048 getOldSize() {
            return this.getOriginalSize();
        }

        public class_4048 getOriginalSize() {
            return originalSize;
        }

        public class_4048 getNewSize() {
            return newSize;
        }

        public void setNewSize(class_4048 size) {
            this.newSize = size;
        }

        /**
         * 改新尺寸；{@code updateEyeHeight} 为真时按新尺寸重算 eye height（上游调
         * {@code getEntity().getEyeHeightAccess(getPose(), newSize)}）。
         */
        public void setNewSize(class_4048 size, boolean updateEyeHeight) {
            this.setNewSize(size);
            if (updateEyeHeight) {
                this.newEyeHeight = EntityEvent.eyeHeightAccess(this.getEntity(), this.getPose(), this.newSize);
            }
        }

        public float getOldEyeHeight() {
            return oldEyeHeight;
        }

        public float getNewEyeHeight() {
            return newEyeHeight;
        }

        public void setNewEyeHeight(float eyeHeight) {
            this.newEyeHeight = eyeHeight;
        }
    }

    /**
     * 实体 eye height 事件。
     *
     * <p>上游注释：与 {@link Size} 同批被弃用，"this is no longer fired in any forge/vanilla code"——
     * 1.20.1 的 Forge 与 vanilla 都不再触发它。保留是因为 1.20.1 时期仍有模组按它编译。
     */
    @Deprecated(forRemoval = true, since = "1.20.1")
    public static class EyeHeight extends EntityEvent {

        private final class_4050 pose;
        private final class_4048 size;
        private final float originalEyeHeight;
        private float newEyeHeight;

        public EyeHeight(class_1297 entity, class_4050 pose, class_4048 size, float eyeHeight) {
            super(entity);
            this.pose = pose;
            this.size = size;
            this.originalEyeHeight = eyeHeight;
            this.newEyeHeight = eyeHeight;
        }

        public class_4050 getPose() {
            return pose;
        }

        public class_4048 getSize() {
            return size;
        }

        public float getOriginalEyeHeight() {
            return originalEyeHeight;
        }

        public float getNewEyeHeight() {
            return newEyeHeight;
        }

        public void setNewEyeHeight(float newEyeHeight) {
            this.newEyeHeight = newEyeHeight;
        }
    }

    /**
     * 上游 {@code Entity#getEyeHeightAccess(Pose, EntityDimensions)} 的落地：反射调用
     * {@code class_1297#method_18378(Pose, EntityDimensions)}。
     *
     * <p>该方法在上游的补丁里只做转发，但它在 {@code class_1297} 上是 {@code protected}
     * （{@code LivingEntity} 把它收紧成 {@code protected final}），所以只能反射调；
     * 反射按类做虚分派，实体自己的覆写照常生效。解析结果缓存在 {@link #resolvedEyeHeight}。
     *
     * <p>调不通就抛 {@link IllegalStateException}（带实体、姿态与尺寸），**不返回假值**。
     */
    private static float eyeHeightAccess(class_1297 entity, class_4050 pose, class_4048 size) {
        try {
            return (float) eyeHeightMethod().invoke(entity, pose, size);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw new IllegalStateException("class_1297#method_18378(Pose, EntityDimensions) 调用失败：实体 "
                    + entity.getClass().getName() + "，姿态 " + pose + "，尺寸 " + size,
                    failed instanceof InvocationTargetException ite ? ite.getCause() : failed);
        }
    }

    private static Method resolvedEyeHeight;

    private static Method eyeHeightMethod() {
        Method resolved = resolvedEyeHeight;
        if (resolved == null) {
            resolved = declaredEyeHeightMethod();
            resolvedEyeHeight = resolved;
        }
        return resolved;
    }

    private static Method declaredEyeHeightMethod() {
        try {
            Method method = class_1297.class.getDeclaredMethod("method_18378", class_4050.class, class_4048.class);
            method.trySetAccessible();
            return method;
        } catch (NoSuchMethodException missing) {
            throw new UnsupportedOperationException(
                    "未实现：class_1297（Entity）上找不到 method_18378(Pose, EntityDimensions)，"
                            + "Size#setNewSize(size, true) 无法重算 eye height",
                    missing);
        }
    }
}
