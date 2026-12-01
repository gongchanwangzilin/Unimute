package dev.unimute.host;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * 「按给定的 pose 与尺寸求眼高」这一个入口（给 {@code Size#setNewSize} 一类改尺寸的垫片用）。
 *
 * <p><b>为什么必须单列一个入口</b>：原版 {@code Entity#getEyeHeight(Pose, EntityDimensions)} 是
 * {@code protected}，模组侧（Pehkui 那族）要的是「**新尺寸下**的眼高」。能拿到的公开入口只有
 * {@code getEyeHeight(Pose)}（= 按**当前尺寸**算）与 {@code getEyeHeight()}。
 * 用后者冒充前者，在改尺寸之后会**静默算错**：不崩、不报错，碰撞箱眼睛位置偏了，最后记到模组头上。
 * 所以这里直接调原版那条三参方法，不另写一份公式，也不拿当前尺寸顶替。
 *
 * <p><b>为什么它在本包里用 {@code Object} 收参</b>：本类是应用加载器一侧的宿主代码，运行期
 * 原版类型只存在于宿主加载器（{@code HostLoaderHandle}），所以形参写 {@code Object}，
 * 方法本身用反射在**实体自己的类**上找。这不是「规避类型检查」，是把加载器边界放在签名之外——
 * 签名里出现 {@code class_1297} 就等于要求原版类出现在应用加载器的常量池里，那会让游戏类被装成第二份。
 *
 * <p>失败形态（都不许静默给一个数）：
 * <ul>
 *   <li>{@code entity} 不是 {@code class_1297} 的实例 → {@link IllegalArgumentException}，写明收到什么类；</li>
 *   <li>实体类链上找不到 {@code method_18378(Pose, EntityDimensions)} → {@link IllegalStateException}，
 *       写明「我们的 intermediary 名与这份客户端 jar 对不上」——那是我们的缺陷，不是模组的。</li>
 * </ul>
 */
public final class EntityMetrics {

    /** 原版实体基类（mojmap {@code net.minecraft.world.entity.Entity}）。 */
    static final String VANILLA_ENTITY = "net.minecraft.class_1297";

    /** 原版姿态（mojmap {@code net.minecraft.world.entity.Pose}）。 */
    static final String VANILLA_POSE = "net.minecraft.class_4050";

    /** 原版实体尺寸（mojmap {@code net.minecraft.world.entity.EntityDimensions}）。 */
    static final String VANILLA_DIMENSIONS = "net.minecraft.class_4048";

    /**
     * {@code Entity#getEyeHeight(Pose, EntityDimensions)} 的 intermediary 名：
     * {@code protected float method_18378(net.minecraft.class_4050, net.minecraft.class_4048)}。
     *
     * <p>同名的三参/两参/零参三条按「成员表位次」区分：mojmap 成员表第 320/321/322 行分别是
     * 三参/单参/零参，对应 intermediary 的 {@code method_18378}/{@code method_18381}/{@code method_5751}。
     */
    static final String EYE_HEIGHT_METHOD = "method_18378";

    private EntityMetrics() {}

    /**
     * 给定 pose 与尺寸下的眼高。
     *
     * @param entity     原版实体实例（{@code class_1297} 的子类）
     * @param pose       原版姿态（{@code class_4050}）
     * @param dimensions 要算的那份尺寸（{@code class_4048}）——**不是**实体当前尺寸
     * @return 原版方法按这两个形参算出的值
     */
    public static float eyeHeight(Object entity, Object pose, Object dimensions) {
        if (entity == null || pose == null || dimensions == null) {
            throw new IllegalArgumentException("EntityMetrics.eyeHeight 需要实体、姿态、尺寸三样都不为空（收到 "
                    + (entity == null ? "entity=null " : "")
                    + (pose == null ? "pose=null " : "")
                    + (dimensions == null ? "dimensions=null" : "") + "）");
        }
        ClassLoader loader = entity.getClass().getClassLoader();
        Class<?> entityType = load(loader, VANILLA_ENTITY);
        if (!entityType.isInstance(entity)) {
            throw new IllegalArgumentException("EntityMetrics.eyeHeight 收到的不是原版实体（"
                    + entity.getClass().getName() + " 不是 " + VANILLA_ENTITY + " 的实例）——"
                    + "这条查询不能对非实体对象作答，也不会退回一个常数");
        }
        Method eyeHeight = findInHierarchy(entity.getClass(), EYE_HEIGHT_METHOD, load(loader, VANILLA_POSE),
                load(loader, VANILLA_DIMENSIONS));
        eyeHeight.setAccessible(true);
        Object result;
        try {
            result = eyeHeight.invoke(entity, pose, dimensions);
        } catch (IllegalAccessException blocked) {
            throw new IllegalStateException("取不到 " + EYE_HEIGHT_METHOD
                    + "(Pose, EntityDimensions) 的访问权（" + blocked.getMessage() + "）：原版方法按规范是 protected，"
                    + "我们的垫片在不具名模块里，这条边界不该被拦——拦了就是我们加载器的缺陷", blocked);
        } catch (InvocationTargetException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            throw new IllegalStateException("原版 " + EYE_HEIGHT_METHOD + " 抛了（"
                    + cause.getClass().getName() + ": " + cause.getMessage() + "）：这是实体自己的计算抛出的，"
                    + "不是我们编的默认值", cause);
        }
        if (!(result instanceof Float height)) {
            throw new IllegalStateException(EYE_HEIGHT_METHOD + " 返回的不是 float（拿到 "
                    + (result == null ? "null" : result.getClass().getName())
                    + "）：我们的 intermediary 名与这份客户端 jar 对不上");
        }
        return height;
    }

    /**
     * 在类链上按「名字 + 形参类型 + 非 static」找：{@code getMethod} 只认 public，
     * 而这条方法按原版规范是 protected，用 {@code getMethod} 会永远找不到，
     * 那种「永远找不到」的判据会被误读成「原版没有这个方法」。
     */
    private static Method findInHierarchy(Class<?> type, String name, Class<?> first, Class<?> second) {
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
            for (Method candidate : cursor.getDeclaredMethods()) {
                if (candidate.getName().equals(name)
                        && candidate.getParameterCount() == 2
                        && candidate.getParameterTypes()[0] == first
                        && candidate.getParameterTypes()[1] == second
                        && !Modifier.isStatic(candidate.getModifiers())) {
                    return candidate;
                }
            }
        }
        throw new IllegalStateException("实体类链上没有 " + name
                + "(Pose, EntityDimensions)：我们的 intermediary 名与这份客户端 jar 对不上（这条是我们自己的缺陷）");
    }

    private static Class<?> load(ClassLoader loader, String name) {
        if (loader == null) {
            throw new IllegalStateException("实体是由引导加载器加载的（ClassLoader 为空），"
                    + "本入口只在宿主加载器里会话；那说明这个对象不是我们加载的实体");
        }
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException("实体所在的加载器里没有 " + name
                    + "：这份运行时的命名空间不是 intermediary，或者实体来自别的加载器", absent);
        }
    }
}
