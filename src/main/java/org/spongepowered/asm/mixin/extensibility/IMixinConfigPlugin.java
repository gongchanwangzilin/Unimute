package org.spongepowered.asm.mixin.extensibility;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin}：
 * mixin 配置插件（**由模组实现**，语料 54 个制品——是这一族里制品数最多的一个）。
 *
 * <p>为什么必须完整：插件不是我们实现的接口，而是**模组的类实现它**，然后由 mixin 引擎回调。
 * 成员少一个，模组的插件类在我们这里就链接不上（{@code NoSuchMethodError} 指向模组，实际是我们的面不全）。
 * 所以七个成员按上游逐字声明：{@code onLoad}、{@code getRefMapperConfig}、{@code shouldApplyMixin}、
 * {@code acceptTargets}、{@code getMixins}、{@code preApply}、{@code postApply}。
 *
 * <p><b>接线现状（能力缺口）</b>：我们的注入引擎不回调这套插件——插件类能加载、能实现、能被配置点名，
 * 但 {@code shouldApplyMixin} 之类的判定不会被调用。这条与 {@code Extensions} 同源，属「扩展点未接线」，
 * 登记在我方债里；不是链接问题，也不能算成模组的问题。
 */
public interface IMixinConfigPlugin {

    /** 上游: 配置加载时一次性回调。 */
    void onLoad(String mixinPackage);

    /** 上游: 自定义 refmap 配置路径（{@code null} 表示用默认）。 */
    String getRefMapperConfig();

    /** 上游: 这条 mixin 要不要应用到目标类。 */
    boolean shouldApplyMixin(String targetClassName, String mixinClassName);

    /** 上游: 收下这一次的目标集合。 */
    void acceptTargets(Set<String> myTargets, Set<String> otherTargets);

    /** 上游: 动态追加的 mixin 类名（{@code null} 表示没有）。 */
    List<String> getMixins();

    /** 上游: mixin 应用前的回调。 */
    void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo);

    /** 上游: mixin 应用后的回调。 */
    void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo);
}
