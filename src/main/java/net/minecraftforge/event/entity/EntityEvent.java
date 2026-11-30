package net.minecraftforge.event.entity;

import java.util.Objects;
import net.minecraft.class_1297;
import net.minecraft.class_4048;
import net.minecraft.class_4050;
import net.minecraft.class_4076;
import net.minecraftforge.eventbus.api.Event;

/**
 * 实体事件的基类（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.event.entity.EntityEvent}）。
 *
 * <p>上游成员：构造器 {@code (Entity)} 与 {@code getEntity(): Entity}，加四个嵌套类
 * {@code EntityConstructing} / {@code EnteringSection} / {@code Size} / {@code EyeHeight}。这里的 {@code Entity} 是运行期
 * intermediary 的 {@code net.minecraft.class_1297}——模组字节码的描述符里就是这个名字（它们按 Fabric 的
 * intermediary 视图编译后再被我们接受），所以垫片必须用同一个名字，否则 {@code getEntity()} 的描述符对不上，
 * 链接期是 {@code NoSuchMethodError}。
 */
public class EntityEvent extends Event {

    private final class_1297 entity;

    public EntityEvent(class_1297 entity) {
        this.entity = Objects.requireNonNull(entity, "entity");
    }

    public class_1297 getEntity() {
        return entity;
    }
    /** 实体构造期：模组在这里给刚建出来的实体挂能力。上游无额外成员。 */
    public static class EntityConstructing extends EntityEvent {

        public EntityConstructing(class_1297 entity) {
            super(entity);
        }
    }

    /** 实体跨越 section（16×16×16）边界。位置以打包 {@code long} 传入，读时才解成 {@code SectionPos}。 */
    public static class EnteringSection extends EntityEvent {

        private final long packedOldPos;
        private final long packedNewPos;

        public EnteringSection(class_1297 entity, long packedOldPos, long packedNewPos) {
            super(entity);
            this.packedOldPos = packedOldPos;
            this.packedNewPos = packedNewPos;
        }

        public long getPackedOldPos() {
            return packedOldPos;
        }

        public long getPackedNewPos() {
            return packedNewPos;
        }

        public class_4076 getOldPos() {
            return class_4076.method_18677(packedOldPos);
        }

        public class_4076 getNewPos() {
            return class_4076.method_18677(packedNewPos);
        }

        /** 上游就是比 x/z 两个分量（y 变了但同一列不算换 chunk）。 */
        public boolean didChunkChange() {
            return class_4076.method_18686(packedOldPos) != class_4076.method_18686(packedNewPos)
                    || class_4076.method_18690(packedOldPos) != class_4076.method_18690(packedNewPos);
        }
    }

    /**
     * 实体尺寸变更。上游 1.20.1 已标 {@code @Deprecated(forRemoval = true)}，被 {@code EyeHeight} 取代。
     *
     * <p>{@code setNewSize(EntityDimensions, boolean)} 的 {@code updateEyeHeight} 分支要靠
     * {@code Entity#getEyeHeightAccess(Pose, EntityDimensions)}——那是 Forge 给原版 {@code Entity} 打的补丁成员，
     * 我们的原版视图里只有 {@code protected getEyeHeight(Pose, EntityDimensions)}，跨包调不到。
     * 所以这个重载**声明但拒绝**（抛 {@code UnsupportedOperationException} 并写明原因），
     * 不拿「当前 pose 的眼高」冒充「新尺寸的眼高」——后者会静默算错值。语料对它的引用为 0。
     */
    @Deprecated(forRemoval = true, since = "1.20.1")
    public static class Size extends EntityEvent {

        private final class_4050 pose;
        private final class_4048 originalSize;
        private class_4048 newSize;
        private final float oldEyeHeight;
        private float newEyeHeight;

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
            return getOriginalSize();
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

        public void setNewSize(class_4048 size, boolean updateEyeHeight) {
            this.setNewSize(size);
            if (updateEyeHeight) {
                throw new UnsupportedOperationException(
                        "EntityEvent.Size#setNewSize(size, true) 需要 Entity#getEyeHeightAccess(Pose, EntityDimensions)，"
                                + "该成员是 Forge 对原版 Entity 的补丁方法，宿主尚未提供");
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

    /** 眼高变更（1.20.1 的新形态）。上游 1.20.1 同样标了 {@code @Deprecated(forRemoval = true)}。 */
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
}
