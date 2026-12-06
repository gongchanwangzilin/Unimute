package net.minecraftforge.registries;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import net.minecraft.class_2960;

/**
 * 建表参数（对标 Forge 1.20.1-47.4.28 的 {@code net.minecraftforge.registries.RegistryBuilder}，
 * 公开面逐条按 {@code javap -p -s} 对齐；默认值按上游 {@code <init>} 的字节码逐条抄）。
 *
 * <p>模组的固定写法是
 * {@code new RegistryBuilder<X>().setName(new ResourceLocation(MODID, "x")).setDefaultKey(...).disableSaving()}，
 * 然后交给 {@code NewRegistryEvent#create(...)}。所以这批 setter 必须<b>真的把值存下来</b>——存不下来的话，
 * {@code getSaveToDisc()} 这类 getter 会答一个与设置相反的值，而调用方按它决定要不要落盘。
 *
 * <p><b>没声明的成员</b>：五个回调接口 {@code add/onAdd/onClear/onCreate/onValidate/onBake}
 * 与 {@code set/missing}（形参是 {@code IForgeRegistry$AddCallback} 一族）、{@code getAdd/getClear/getCreate/
 * getValidate/getBake}（返回值是它们）、{@code intrusiveHolderCallback}、{@code create()}。
 * 前两组要的六个接口我们没实现（那是装填期的钩子，我们不做装填），硬声明就是链接不到的空壳；
 * {@code create()} 是包内方法、上游靠它造真表，我们造表的入口在 {@link NewRegistryEvent}。
 */
public class RegistryBuilder<T> {

    /**
     * 上游 {@code MAX_ID = Integer.MAX_VALUE - 1}（字节码 {@code 2147483646}）。
     *
     * <p>为什么不是 {@code MAX_VALUE}：上游把 -1 与 {@code MAX_VALUE} 留作哨兵（{@code IdMappingEvent} 两侧
     * 的边界），注册项可用区间是 {@code [0, MAX_ID]}。
     */
    private static final int MAX_ID = Integer.MAX_VALUE - 1;

    private class_2960 registryName;

    private class_2960 optionalDefaultKey;

    private int minId = 0;

    private int maxId = MAX_ID;

    private final Set<class_2960> legacyNames = new LinkedHashSet<>();

    private boolean saveToDisc = true;

    private boolean sync = true;

    /** 上游默认是 {@code true}：允许注册项覆盖同 id 的旧项，除非显式 {@code disableOverrides()}。 */
    private boolean allowOverrides = true;

    private boolean allowModifications = false;

    private boolean hasWrapper = false;

    public RegistryBuilder() {}

    /** 上游 {@code of()}：不设名字的构造器（随后由 {@code setName} 补）。 */
    public static <T> RegistryBuilder<T> of() {
        return new RegistryBuilder<>();
    }

    /** 上游 {@code of(String)}：把整串当 {@code namespace:path} 解析。 */
    public static <T> RegistryBuilder<T> of(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        return new RegistryBuilder<T>().setName(new class_2960(registryName));
    }

    /** 上游 {@code of(ResourceLocation)}。 */
    public static <T> RegistryBuilder<T> of(class_2960 registryName) {
        return new RegistryBuilder<T>().setName(registryName);
    }

    /** 表名；上游同名 setter。 */
    public RegistryBuilder<T> setName(class_2960 name) {
        this.registryName = Objects.requireNonNull(name, "name");
        return this;
    }

    /** 可用 id 区间；上游在这里做 {@code max(min,0)} 与 {@code min(max, MAX_ID)} 的收口。 */
    public RegistryBuilder<T> setIDRange(int min, int max) {
        this.minId = Math.max(min, 0);
        this.maxId = Math.min(max, MAX_ID);
        return this;
    }

    /** 上游实现就是 {@code setIDRange(0, max)}。 */
    public RegistryBuilder<T> setMaxID(int max) {
        return setIDRange(0, max);
    }

    /** 默认项（上游只在特定表上用；我们的句柄按 {@code getDefaultKey()} 回答）。 */
    public RegistryBuilder<T> setDefaultKey(class_2960 key) {
        this.optionalDefaultKey = key;
        return this;
    }

    public RegistryBuilder<T> disableSaving() {
        this.saveToDisc = false;
        return this;
    }

    public RegistryBuilder<T> disableSync() {
        this.sync = false;
        return this;
    }

    public RegistryBuilder<T> disableOverrides() {
        this.allowOverrides = false;
        return this;
    }

    public RegistryBuilder<T> allowModification() {
        this.allowModifications = true;
        return this;
    }

    /** 上游：登记一个历史名（旧版本用过的表名）。 */
    public RegistryBuilder<T> legacyName(String name) {
        Objects.requireNonNull(name, "name");
        return legacyName(new class_2960(name));
    }

    /** 同 {@link #legacyName(String)}，标识符由调用方给。 */
    public RegistryBuilder<T> legacyName(class_2960 name) {
        this.legacyNames.add(Objects.requireNonNull(name, "name"));
        return this;
    }

    /** 上游：标记「这张表要带包装注册表」（同时置位 {@code hasWrapper}）。 */
    public RegistryBuilder<T> hasTags() {
        return hasWrapper();
    }

    /** 上游包内方法：置位 {@code hasWrapper}。 */
    RegistryBuilder<T> hasWrapper() {
        this.hasWrapper = true;
        return this;
    }

    /** 默认项的标识符；没设过时是 {@code null}（上游同样如此）。 */
    public class_2960 getDefault() {
        return this.optionalDefaultKey;
    }

    public int getMinId() {
        return this.minId;
    }

    public int getMaxId() {
        return this.maxId;
    }

    public boolean getAllowOverrides() {
        return this.allowOverrides;
    }

    public boolean getAllowModifications() {
        return this.allowModifications;
    }

    public boolean getSaveToDisc() {
        return this.saveToDisc;
    }

    public boolean getSync() {
        return this.sync;
    }

    /** 历史名（上游返回可读集合；这里给不可变副本，模组改它不会改到本对象）。 */
    public Set<class_2960> getLegacyNames() {
        return Set.copyOf(this.legacyNames);
    }

    /** 这张表要带包装注册表（上游包内 getter）。 */
    boolean getHasWrapper() {
        return this.hasWrapper;
    }

    /**
     * 表名（上游没有这个 getter：它是包内字段，装填期由 {@code NewRegistryEvent} 直接读）。
     *
     * <p>我们把它做成包内方法，让 {@link NewRegistryEvent} 不必复制字段；对外仍不可见。
     */
    class_2960 name() {
        return this.registryName;
    }

    @Override
    public String toString() {
        return "RegistryBuilder[" + this.registryName + " min=" + this.minId + " max=" + this.maxId
                + " save=" + this.saveToDisc + " sync=" + this.sync + " overrides=" + this.allowOverrides
                + " modifications=" + this.allowModifications + " legacy=" + this.legacyNames + "]";
    }
}
