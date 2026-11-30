package net.minecraftforge.event;

import java.util.function.Supplier;
import net.minecraft.class_1761;
import net.minecraft.class_1799;
import net.minecraft.class_1935;
import net.minecraft.class_5321;
import net.minecraft.class_7699;
import net.minecraftforge.common.util.MutableHashedLinkedMap;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 某个创造模式物品栏正在填充内容时发出的事件（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.event.BuildCreativeModeTabContentsEvent}）。
 *
 * <p><b>它是 Create 那次入口点失败的直接原因</b>（{@code create-eae0ce949.log:820}：
 * {@code MOD_CLASS_UNRESOLVED … 缺少的类 net.minecraftforge.event.BuildCreativeModeTabContentsEvent}）——
 * 模组的入口点方法签名里带着这个类，类不在，整个入口点就没人调，玩家看到的是「模组装了但什么都没加」。
 *
 * <p>上游原文逐条对照，成员描述符逐字相同。三个实现要点：
 * <ul>
 *   <li><b>{@code implements class_1761.class_7704}（{@code CreativeModeTab.Output}）</b>：这条接口在我们的客户端
 *       jar 里的抽象方法是 {@code method_45417(ItemStack, TabVisibility)}（{@code javap} 核对过，
 *       {@code class_1761$class_7704}），上游源码里那个 {@code m_246267_} 是它的 <b>SRG</b> 名。
 *       垫片一律写 intermediary 名——模组字节里的 {@code m_246267_} 由 {@code host/ModByteProjection} 投影到
 *       {@code method_45417}；反过来只声明 SRG 名的话，javac 会直接报「未覆盖抽象方法 method_45417」。</li>
 *   <li><b>{@code getEntries()} 返回的是真表</b>：{@code MutableHashedLinkedMap} 已按上游实现，
 *       {@code accept(...)} 写进去的东西能按插入序被 {@code iterator()} 读出来。这是玩家看得见的那条链。</li>
 *   <li><b>{@code accept(Supplier, …)} 走接口的默认方法</b>：上游那两条调的是
 *       {@code Output#accept(ItemLike, TabVisibility)} / {@code Output#accept(ItemLike)}
 *       （SRG：{@code m_245282_} / {@code m_246326_}，intermediary：{@code method_45422} / {@code method_45421}），
 *       它们把 {@code ItemLike} 包成 {@code ItemStack} 后最终落到本类的 {@code method_45417}——所以两条路
 *       写的是同一张表，不会出现「一条生效一条静默」。</li>
 * </ul>
 *
 * <p>上游声明本类为 {@code final}、不 {@code @Cancelable}、没有 {@code @HasResult}：取消它没有意义（内容已经写进表了）。
 *
 * <p><b>编译依赖 {@code build/at-view}（L5 {@code host/CompileView} + 主接线）；接线前 {@code javac} 会因
 * {@code class_1761$class_7705} 的 protected 标志报错，这不是代码缺陷。</b>
 * 依据就在本仓自己的 AT 数据里：{@code src/main/resources/dev/unimute/host/at/forge-47.4.28.cfg} 第 261 行
 * {@code public net.minecraft.world.item.CreativeModeTab$TabVisibility}（同段第 260 行是 {@code $Output}），
 * 而 {@code libs/} 索引 jar 记的是**原版真相**（InnerClasses 标志 {@code 0x401c} = FINAL|STATIC|PROTECTED）。
 * 手工把这两处标志改成 {@code 0x4019}（等价于那条 AT 规则）之后，{@code javac --release 21} 零诊断——
 * 加宽视图接上之前，本分支的编译红只在此 5 处。
 */
public final class BuildCreativeModeTabContentsEvent extends Event implements IModBusEvent, class_1761.class_7704 {

    private final class_1761 tab;
    private final class_1761.class_8128 parameters;
    private final MutableHashedLinkedMap<class_1799, class_1761.class_7705> entries;
    private final class_5321<class_1761> tabKey;

    public BuildCreativeModeTabContentsEvent(class_1761 tab, class_5321<class_1761> tabKey,
            class_1761.class_8128 parameters,
            MutableHashedLinkedMap<class_1799, class_1761.class_7705> entries) {
        this.tab = tab;
        this.tabKey = tabKey;
        this.parameters = parameters;
        this.entries = entries;
    }

    /** 正在填充内容的那个创造模式物品栏。 */
    public class_1761 getTab() {
        return this.tab;
    }

    /** 该物品栏的键。 */
    public class_5321<class_1761> getTabKey() {
        return this.tabKey;
    }

    /** 本次填充生效的特性开关集合（{@code ItemDisplayParameters} 的 {@code enabledFeatures} 分量）。 */
    public class_7699 getFlags() {
        return this.parameters.comp_1251();
    }

    public class_1761.class_8128 getParameters() {
        return parameters;
    }

    /** 本地玩家是否有权限（{@code ItemDisplayParameters} 的 {@code hasPermissions} 分量）。 */
    public boolean hasPermissions() {
        return this.parameters.comp_1252();
    }

    /** 正在被填充的条目表：**可写**，且按插入序迭代。 */
    public MutableHashedLinkedMap<class_1799, class_1761.class_7705> getEntries() {
        return this.entries;
    }

    @Override
    public void method_45417(class_1799 stack, class_1761.class_7705 visibility) {
        getEntries().put(stack, visibility);
    }

    public void accept(Supplier<? extends class_1935> item, class_1761.class_7705 visibility) {
        this.method_45422(item.get(), visibility);
    }

    public void accept(Supplier<? extends class_1935> item) {
        this.method_45421(item.get());
    }
}
