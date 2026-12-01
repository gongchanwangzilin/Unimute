package net.minecraftforge.client;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.class_1124;
import net.minecraft.class_1761;
import net.minecraft.class_1799;
import net.minecraft.class_310;
import net.minecraft.class_7706;
import net.minecraft.class_7923;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.CreativeModeTabSearchRegistry}（上游类与方法上带
 * {@code @ApiStatus.Internal}；本仓没有 {@code org.jetbrains.annotations} 依赖，注解省略，类注释代替）。
 *
 * <p>为每个带搜索栏的创造模式标签页准备一对 {@code SearchRegistry.Key}（名字搜索 / 标签搜索），
 * 由 {@code Minecraft#createSearchTrees}（{@code class_310#method_1546()}）在建树时取用。
 * 上游用 Forge 往原版类上补的 {@code CreativeModeTab#hasSearchBar()} 判「这个标签页要不要搜索栏」。
 *
 * <p>intermediary 名逐条用 {@code javap} 在 {@code libs/minecraft-1.20.1-intermediary.jar} 上复核：
 * {@code SearchRegistry} = {@code class_1124}、{@code SearchRegistry.Key} = {@code class_1124$class_1125}、
 * {@code CREATIVE_NAMES} = {@code field_5495}、{@code CREATIVE_TAGS} = {@code field_5494}（表
 * {@code mojmap-intermediary-a577a487} 的 {@code SearchRegistry} 块）、
 * {@code CreativeModeTabs.searchTab()} = {@code class_7706#method_47344()}、
 * {@code BuiltInRegistries.CREATIVE_MODE_TAB} = {@code class_7923#field_44687}
 * （声明为 {@code class_2378<class_1761>}）、{@code Registry#stream()} = {@code method_10220()}。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@code getNameSearchKey}/{@code getTagSearchKey}：搜索标签页直接给 {@code field_5495}/{@code field_5494}；
 *       其余按 {@code hasSearchBar()} 判定，有搜索栏的按标签页身份缓存一个 {@code new SearchRegistry.Key<>()}；
 *       没有搜索栏的回 {@code null}——这是上游 {@code @Nullable} 的语义（「这个标签页没有搜索栏」），
 *       不是我们的兜底值。</li>
 *   <li>{@code getNameSearchKeys}/{@code getTagSearchKeys}：先放搜索标签页，再遍历注册表里实际登记的全部标签页。</li>
 *   <li>{@code createSearchTrees()}：{@code class_310.method_1551().method_1546()}。原版该方法为 {@code private}，
 *       本仓编译视图 {@code build/at-view/minecraft-1.20.1-intermediary-forge-widened.jar} 里已按 Forge 的
 *       access transformer 加宽为 {@code public}（{@code javap} 已复核），这也是上游能调它的原因。</li>
 * </ul>
 *
 * <p><b>两处已知差异，都是「我们照实际数据答，不照上游的内部结构答」</b>：
 * <ol>
 *   <li>{@code getNameSearchKeys}/{@code getTagSearchKeys} 上游遍历
 *       {@code CreativeModeTabRegistry.getSortedCreativeModeTabs()}（Forge 自己的标签页排序表）。
 *       本仓没有 {@code net.minecraftforge.common.CreativeModeTabRegistry}，这里遍历
 *       {@code BuiltInRegistries.CREATIVE_MODE_TAB}（{@code class_7923#field_44687}）里<b>真的登记过</b>的标签页。
 *       集合相同有上游源码为证：{@code CreativeModeTabRegistry} 自己也是遍历
 *       {@code BuiltInRegistries.f_279662_} 建那张排序表（其源码 {@code :140}、{@code :164} 行）。
 *       差别只在顺序——而返回值是 {@code Map}，顺序不可观测。用一张空表或只放搜索标签页才是假值，这里不是。</li>
 *   <li>{@code hasSearchBar()} 是 Forge 往 {@code class_1761} 上补的 public 成员（版面上登记为
 *       {@code MEMBER_UNRESOLVED … hasSearchBar ()Z}，vanilla 里没有），我们的编译视图里也没有，所以用
 *       {@link ClientMemberProbes#publicMethod} 探测后反射调用。探测不到时<b>抛</b>，不回 {@code false}：
 *       回 {@code false} 会把带搜索栏的标签页静默判成「没有搜索栏」，玩家的搜索框失效而日志里什么都没有。</li>
 * </ol>
 *
 * <p><b>未实现</b>：无。上游 47.4.28 的成员到此为止；「取不到 Forge 补丁成员」的表现是带原因的
 * {@link UnsupportedOperationException}，不是假值。
 */
public class CreativeModeTabSearchRegistry {

    private static final Map<class_1761, class_1124.class_1125<class_1799>> NAME_SEARCH_KEYS = new IdentityHashMap<>();

    private static final Map<class_1761, class_1124.class_1125<class_1799>> TAG_SEARCH_KEYS = new IdentityHashMap<>();

    /**
     * Forge 补在 {@code class_1761} 上的 {@code public boolean hasSearchBar()}。探测一次，结果整个进程共用。
     */
    private static final Optional<Method> HAS_SEARCH_BAR = ClientMemberProbes.publicMethod(class_1761.class, "hasSearchBar");

    public static Map<class_1761, class_1124.class_1125<class_1799>> getNameSearchKeys() {
        Map<class_1761, class_1124.class_1125<class_1799>> nameSearchKeys = new IdentityHashMap<>();
        class_1761 searchTab = class_7706.method_47344();
        nameSearchKeys.put(searchTab, getNameSearchKey(searchTab));
        class_7923.field_44687.method_10220().forEach(tab -> {
            class_1124.class_1125<class_1799> nameSearchKey = getNameSearchKey(tab);
            if (nameSearchKey != null) {
                nameSearchKeys.put(tab, nameSearchKey);
            }
        });
        return nameSearchKeys;
    }

    public static Map<class_1761, class_1124.class_1125<class_1799>> getTagSearchKeys() {
        Map<class_1761, class_1124.class_1125<class_1799>> tagSearchKeys = new IdentityHashMap<>();
        class_1761 searchTab = class_7706.method_47344();
        tagSearchKeys.put(searchTab, getTagSearchKey(searchTab));
        class_7923.field_44687.method_10220().forEach(tab -> {
            class_1124.class_1125<class_1799> tagSearchKey = getTagSearchKey(tab);
            if (tagSearchKey != null) {
                tagSearchKeys.put(tab, tagSearchKey);
            }
        });
        return tagSearchKeys;
    }

    /** 上游：搜索标签页给全局的名字搜索键；没有搜索栏的标签页回 {@code null}（上游 {@code @Nullable} 语义）。 */
    public static class_1124.class_1125<class_1799> getNameSearchKey(class_1761 tab) {
        if (tab == class_7706.method_47344()) {
            return class_1124.field_5495;
        }
        if (!hasSearchBar(tab)) {
            return null;
        }
        return NAME_SEARCH_KEYS.computeIfAbsent(tab, key -> new class_1124.class_1125<>());
    }

    /** 上游：搜索标签页给全局的标签搜索键；没有搜索栏的标签页回 {@code null}（上游 {@code @Nullable} 语义）。 */
    public static class_1124.class_1125<class_1799> getTagSearchKey(class_1761 tab) {
        if (tab == class_7706.method_47344()) {
            return class_1124.field_5494;
        }
        if (!hasSearchBar(tab)) {
            return null;
        }
        return TAG_SEARCH_KEYS.computeIfAbsent(tab, key -> new class_1124.class_1125<>());
    }

    /** 上游：{@code Minecraft.getInstance().createSearchTrees()}。上游把它放在这里是为了「不提前加载那个类」。 */
    public static void createSearchTrees() {
        class_310.method_1551().method_1546();
    }

    /**
     * 反射调 Forge 补在 {@code class_1761} 上的 {@code hasSearchBar()}。
     *
     * <p>调不通（{@code IllegalAccessException} / 被调方法抛出）一律往上抛并带原因：把「读不到」折成
     * {@code false} 会让搜索框静默失效。
     */
    private static boolean hasSearchBar(class_1761 tab) {
        Method method = HAS_SEARCH_BAR.orElseThrow(() -> new UnsupportedOperationException(
                "CREATIVE_TAB_SEARCH_BAR_UNPROBED: CreativeModeTab#hasSearchBar"
                        + " —— Forge 47.4.28 补在 class_1761 上的 public 成员（vanilla 没有），宿主的补丁视图里不存在；"
                        + "回 false 会把带搜索栏的标签页静默判成没有搜索栏"));
        try {
            return (Boolean) method.invoke(tab);
        } catch (IllegalAccessException access) {
            throw new IllegalStateException(
                    "CREATIVE_TAB_SEARCH_BAR_INACCESSIBLE: CreativeModeTab#hasSearchBar 可见但调不通", access);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(
                    "CREATIVE_TAB_SEARCH_BAR_THREW: CreativeModeTab#hasSearchBar 自身抛出", thrown.getCause());
        }
    }
}
