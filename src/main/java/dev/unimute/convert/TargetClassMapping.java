package dev.unimute.convert;

/**
 * 目标类名 → 运行期命名空间的<b>唯一</b>投影顺序：先制品自带的 refmap 类级条目，再索引侧的
 * 命名空间投影（装配层递进来的 {@link TargetProjection}，或随仓映射表经
 * {@link ClassNamespaceProjection} 走 {@link dev.unimute.preflight.host.HostNameMappings.NamespaceViews}），
 * 都换不出来就原样返回（由预检按缺口记，不在这里猜名字）。
 *
 * <h2>为什么要有这一个入口</h2>
 *
 * <p>{@code @Mixin(targets=…)} 与选择器里自带的声明类（{@code Lowner;member(...)} 的 {@code owner}）是<b>同一个问题</b>：
 * 模组写的是 yarn / mojmap 名，宿主索引只有运行期名。此前 {@code @Mixin(targets=…)} 过了这道映射，
 * 而选择器里那个 {@code owner} 从注解原文直接进了 {@link dev.unimute.ir.UmIr.InjectionTarget#targetClass()}——
 * 于是同一份制品里同一个类，走 {@code targets} 时是 intermediary，走 {@code Lowner;} 时还是 yarn，
 * 预检把后者报成 {@code MIXIN_TARGET_NAME_NOT_PROJECTED}。两条路各写一遍必然分叉，所以合成一处。
 *
 * <p>顺序固定：refmap 优先（它是制品自己那一版的事实）；投影表只在 refmap 没有这一条时接手，
 * 且「加载器递进来的表」先于「随仓那张表」——递进来的那份是这次运行真正在用的数据。
 * 三层都落空就保持原文——「我们换不出来」不是「目标不存在」，结局留给预检按缺口报。
 *
 * <p>投影逻辑不在这里：两条来源都是索引侧的实现（{@code TargetProjection} 与
 * {@link dev.unimute.preflight.host.HostNameMappings.NamespaceViews}），本类只决定顺序。
 */
public final class TargetClassMapping {

    private TargetClassMapping() {}

    /**
     * @param refMap     当前 mixin 配置装载的那张 refmap（没有时是空表）
     * @param projection 装配层给的命名空间投影（没有表时什么都不做）
     * @param mixinClass 混合类的点分名（refmap 类级条目的键就是它）
     * @param rawTarget  注解里写的目标类名（点分或斜杠，含 {@code $} 内嵌类）
     */
    public static String toRuntime(RefMap refMap, TargetProjection projection, String mixinClass, String rawTarget) {
        String mapped = refMap.renameClass(mixinClass, rawTarget);
        return projection
                .toRuntime(mapped)
                .map(projected -> projected.replace('/', '.'))
                .or(() -> ClassNamespaceProjection.projectClass(mapped))
                .orElse(mapped);
    }

    /**
     * 同一个目标在**投影之前**的写法（官方名 / 制品自己 refmap 给出的名字）。
     *
     * <p>SRG 成员表按官方名索引（`srg_to_official` 与随仓那两张 tiny 的类列都是官方名），所以查成员
     * 必须用这一份，不能用 {@link #toRuntime} 的结果——那是 intermediary，拿去查必然整批落空，
     * 而症状会从「类名没投过去」变成「成员名投不过去」，看起来像两张不同的债。
     */
    public static String beforeProjection(RefMap refMap, String mixinClass, String rawTarget) {
        return refMap.renameClass(mixinClass, rawTarget);
    }
}
