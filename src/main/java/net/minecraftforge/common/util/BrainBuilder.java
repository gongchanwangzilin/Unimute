package net.minecraftforge.common.util;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Dynamic;

import net.minecraft.class_1309;
import net.minecraft.class_4095;
import net.minecraft.class_4140;
import net.minecraft.class_4141;
import net.minecraft.class_4148;
import net.minecraft.class_4149;
import net.minecraft.class_4168;
import net.minecraft.class_4170;
import net.minecraft.class_7893;

/**
 * 活体 AI 的「可改写脑子」构建器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.util.BrainBuilder}）。
 *
 * <p>模组在 {@code LivingMakeBrainEvent} 里拿到它，往里塞活动、行为、记忆类型与传感器，再让事件把结果交回给实体。
 *
 * <p><b>依据</b>：上游 universal jar 的 {@code javap -p -s -c}。字段的初始容器、两个默认值、以及
 * {@link #makeBrain(Dynamic)} 的三步全部照字节码原文：
 * <ul>
 *   <li>{@code memoryTypes}/{@code sensorTypes} 是 {@code new HashSet<>()}，两份互不共享；</li>
 *   <li>{@code availableBehaviorsByPriority} 是 {@code Maps.newTreeMap()}——**按优先级的自然序**，不是哈希序；</li>
 *   <li>{@code activityRequirements}/{@code activityMemoriesToEraseWhenStopped} 是 {@code Maps.newHashMap()}；</li>
 *   <li>{@code coreActivities}/{@code activeActivites} 是 {@code Sets.newHashSet()}
 *       （字段名 {@code activeActivites} 少一个 i，那是上游的拼写，照抄，模组按这个名字链接）；</li>
 *   <li>默认 {@code schedule} 是 {@code Schedule.EMPTY}、默认活动是 {@code Activity.CORE}
 *       （字节码 {@code getstatic f_38012_ / f_37979_}，映射到 intermediary 分别是
 *       {@code class_4170.field_18603} 与 {@code class_4168.field_18594}）。</li>
 * </ul>
 *
 * <p><b>一个成员是缺口，不是实现</b>：{@link #makeBrain(Dynamic)} 上游最后一步是
 * {@code brain.copyFromBuilder(this)}，而 {@code copyFromBuilder} 不是原版成员，是 Forge 补丁**加在
 * {@code Brain} 类上**的方法（本仓登记在 {@code inject/patch/ForgeVanillaPatchTable}）。编译期类路径上不存在它，
 * 所以这里用反射调用：**补丁在就照上游语义执行，补丁不在就抛 {@code UnsupportedOperationException}
 * 并带缺口码与成员名**，绝不在「脑子没装进去」的情况下返回一个看起来成功的 Brain。
 */
public class BrainBuilder<E extends class_1309> {

    private final Collection<class_4140<?>> memoryTypes;

    private final Collection<class_4149<? extends class_4148<? super E>>> sensorTypes;

    private final Map<Integer, Map<class_4168, Set<class_7893<? super E>>>> availableBehaviorsByPriority;

    private class_4170 schedule;

    private final Map<class_4168, Set<Pair<class_4140<?>, class_4141>>> activityRequirements;

    private final Map<class_4168, Set<class_4140<?>>> activityMemoriesToEraseWhenStopped;

    private final Set<class_4168> coreActivities;

    private final Set<class_4168> activeActivites;

    private class_4168 defaultActivity;

    public BrainBuilder(class_4095<E> brain) {
        this.memoryTypes = new HashSet<>();
        this.sensorTypes = new HashSet<>();
        this.availableBehaviorsByPriority = Maps.newTreeMap();
        this.schedule = class_4170.field_18603;
        this.activityRequirements = Maps.newHashMap();
        this.activityMemoriesToEraseWhenStopped = Maps.newHashMap();
        this.coreActivities = Sets.newHashSet();
        this.activeActivites = Sets.newHashSet();
        this.defaultActivity = class_4168.field_18594;
    }

    public class_4095.class_5303<E> provider() {
        return class_4095.method_28311(this.memoryTypes, this.sensorTypes);
    }

    public Collection<class_4140<?>> getMemoryTypes() {
        return this.memoryTypes;
    }

    public Collection<class_4149<? extends class_4148<? super E>>> getSensorTypes() {
        return this.sensorTypes;
    }

    public Map<Integer, Map<class_4168, Set<class_7893<? super E>>>> getAvailableBehaviorsByPriority() {
        return this.availableBehaviorsByPriority;
    }

    public class_4170 getSchedule() {
        return this.schedule;
    }

    public void setSchedule(class_4170 schedule) {
        this.schedule = schedule;
    }

    public Map<class_4168, Set<Pair<class_4140<?>, class_4141>>> getActivityRequirements() {
        return this.activityRequirements;
    }

    public Map<class_4168, Set<class_4140<?>>> getActivityMemoriesToEraseWhenStopped() {
        return this.activityMemoriesToEraseWhenStopped;
    }

    public Set<class_4168> getCoreActivities() {
        return this.coreActivities;
    }

    public class_4168 getDefaultActivity() {
        return this.defaultActivity;
    }

    public void setDefaultActivity(class_4168 defaultActivity) {
        this.defaultActivity = defaultActivity;
    }

    public Set<class_4168> getActiveActivites() {
        return this.activeActivites;
    }

    public void setActiveActivites(Set<class_4168> activeActivites) {
        this.activeActivites.clear();
        this.activeActivites.addAll(activeActivites);
    }

    public void addBehaviorToActivityByPriority(Integer priority, class_4168 activity, class_7893<? super E> behavior) {
        this.availableBehaviorsByPriority
                .computeIfAbsent(priority, key -> Maps.newHashMap())
                .computeIfAbsent(activity, key -> Sets.newHashSet())
                .add(behavior);
    }

    public void addRequirementsToActivity(class_4168 activity,
            Collection<Pair<class_4140<?>, class_4141>> requirements) {
        addRequirementsToActivityInternal(this.activityRequirements, activity, requirements);
    }

    public void addMemoriesToEraseWhenActivityStopped(class_4168 activity,
            Collection<class_4140<?>> memoryTypes) {
        addMemoriesToEraseWhenActivityStoppedInternal(this.activityMemoriesToEraseWhenStopped, activity, memoryTypes);
    }

    public void addAvailableBehaviorsByPriorityFrom(Map<Integer, Map<class_4168, Set<class_7893<? super E>>>> from) {
        from.forEach((priority, byActivity) -> byActivity
                .forEach((activity, behaviors) -> behaviors
                        .forEach(behavior -> addBehaviorToActivityByPriority(priority, activity, behavior))));
    }

    public void addAvailableBehaviorsByPriorityTo(Map<Integer, Map<class_4168, Set<class_7893<? super E>>>> to) {
        this.availableBehaviorsByPriority.forEach((priority, byActivity) -> byActivity
                .forEach((activity, behaviors) -> to
                        .computeIfAbsent(priority, key -> Maps.newHashMap())
                        .computeIfAbsent(activity, key -> Sets.newHashSet())
                        .addAll(behaviors)));
    }

    public void addActivityRequirementsFrom(
            Map<class_4168, Set<Pair<class_4140<?>, class_4141>>> from) {
        from.forEach((activity, requirements) -> addRequirementsToActivity(activity, requirements));
    }

    public void addActivityRequirementsTo(
            Map<class_4168, Set<Pair<class_4140<?>, class_4141>>> to) {
        this.activityRequirements.forEach((activity, requirements) -> to
                .computeIfAbsent(activity, key -> Sets.newHashSet())
                .addAll(requirements));
    }

    public void addActivityMemoriesToEraseWhenStoppedFrom(Map<class_4168, Set<class_4140<?>>> from) {
        from.forEach((activity, memories) -> addMemoriesToEraseWhenActivityStopped(activity, memories));
    }

    public void addActivityMemoriesToEraseWhenStoppedTo(Map<class_4168, Set<class_4140<?>>> to) {
        this.activityMemoriesToEraseWhenStopped.forEach((activity, memories) -> to
                .computeIfAbsent(activity, key -> Sets.newHashSet())
                .addAll(memories));
    }

    /**
     * 把当前内容装进一个新建的脑并返回。
     *
     * <p>三步照上游字节码：{@code Brain.provider(memoryTypes, sensorTypes)} →
     * {@code provider.makeBrain(dynamic)} → {@code brain.copyFromBuilder(this)}。
     * 第三步是本仓**没有类级补丁**时唯一会失败的一步，失败带码，不返回半成品。
     */
    public class_4095<E> makeBrain(Dynamic<?> dynamic) {
        class_4095<E> brain = this.provider().method_28335(dynamic);
        try {
            class_4095.class.getMethod("copyFromBuilder", BrainBuilder.class).invoke(brain, this);
        } catch (NoSuchMethodException missing) {
            throw new UnsupportedOperationException("SHIM_MEMBER_UNIMPLEMENTED BrainBuilder.makeBrain: 缺 "
                    + "class_4095#copyFromBuilder(Lnet/minecraftforge/common/util/BrainBuilder;)V —— 它是 Forge 补丁"
                    + "加在 Brain 类上的方法，本仓登记在 inject/patch/ForgeVanillaPatchTable，未落地时无法把构建内容装进脑",
                    missing);
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException("调用 class_4095#copyFromBuilder 失败：补丁存在但调用不成立", failed);
        }
        return brain;
    }

    private static void addMemoriesToEraseWhenActivityStoppedInternal(
            Map<class_4168, Set<class_4140<?>>> target, class_4168 activity,
            Collection<class_4140<?>> memoryTypes) {
        target.computeIfAbsent(activity, key -> Sets.newHashSet()).addAll(memoryTypes);
    }

    private static void addRequirementsToActivityInternal(
            Map<class_4168, Set<Pair<class_4140<?>, class_4141>>> target, class_4168 activity,
            Collection<Pair<class_4140<?>, class_4141>> requirements) {
        target.computeIfAbsent(activity, key -> Sets.newHashSet()).addAll(requirements);
    }
}
