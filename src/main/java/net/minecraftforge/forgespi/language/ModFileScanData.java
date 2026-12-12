package net.minecraftforge.forgespi.language;

import java.lang.annotation.ElementType;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.objectweb.asm.Type;

/**
 * 一个模组文件的扫描结果，对标 {@code forgespi 7.0.1} 的 {@code ModFileScanData}。
 *
 * <h2>谁在产出这份数据</h2>
 *
 * <p>{@code net.minecraftforge.fml.loading.moddiscovery.ModFile#getScanResult()}：用 ASM 逐类读那个 jar 的
 * {@code .class} 条目（跳过 {@code META-INF/}、{@code module-info}、{@code package-info}），把类、字段、
 * 方法上的注解记进 {@link #getAnnotations()}。这与上游 {@code Scanner} 读的是同一批字节，因此
 * {@code ModList#getAllScanData()} 交给模组的是**这个制品真实声明过的注解**，不是一张空表。
 *
 * <h2>答得出 / 答不出</h2>
 *
 * <ul>
 *   <li>{@link #getAnnotations()}：真实记账，由扫描填进来。空集在这里的含义是「扫描过、确实没有」，
 *       而不是「我们没扫」。</li>
 *   <li>{@link #getClasses()}、{@link #getTargets()}、{@link #getIModInfoData()}：
 *       抛 {@link UnsupportedOperationException}。类表要整类的父类/接口表，目标表要语言加载器实例——
 *       这两栏还没有写进这份数据；返回空集合/空表会被读成「这个文件里没有类 / 没有目标」。</li>
 *   <li>{@link #addLanguageLoader(Map)}、{@link #addModFileInfo(IModFileInfo)}：真实追加，上游就是两个 setter。</li>
 *   <li>{@link ClassData}：上游的嵌套记录，模组会自己 {@code new} 它（modernfix 就构造过一批），
 *       所以类型必须在，与 {@link #getClasses()} 有没有产出方是两件事。</li>
 * </ul>
 */
public final class ModFileScanData {

    private final Set<AnnotationData> annotations = new LinkedHashSet<>();
    private final Map<String, Object> languageLoaders = new LinkedHashMap<>();
    private final List<IModFileInfo> modFileInfos = new java.util.ArrayList<>();

    /** 上游的扫描期注解记录：类型、目标种类、所在类、成员名、注解值。 */
    public record AnnotationData(
            Type annotationType, ElementType targetType, Type clazz, String memberName, Map<String, Object> annotationData) {}

    /**
     * 上游的扫描期类记录（{@code javap -p} 原文：{@code record ClassData(Type clazz, Type parent, Set<Type> interfaces)}）。
     *
     * <p>模组自己构造它（modernfix 构造过一批再传给别人的接口），所以这个嵌套类型必须在。
     */
    public record ClassData(Type clazz, Type parent, Set<Type> interfaces) {
        public ClassData {
            interfaces = Set.copyOf(interfaces);
        }
    }

    public ModFileScanData() {}

    /** 扫描到的注解（真实记账：谁加了就有，没加就是空）。 */
    public Set<AnnotationData> getAnnotations() {
        return annotations;
    }

    /**
     * 扫描到的类表。
     *
     * @throws UnsupportedOperationException 恒抛：那栏还没有写进这份数据（父类/接口表要整类的结构），
     *         返回空集会被读成「这个文件里没有类」，那是假值而不是「我们没做」
     */
    public Set<?> getClasses() {
        throw new UnsupportedOperationException(
                "ModFileScanData#getClasses: 本宿主还没有把类扫描结果灌进这份数据；"
                        + "返回空集会被读成「这个文件里没有类」，那是假值而不是「我们没做」");
    }

    /**
     * 模组目标表（上游：{@code modId → 注解集合}）。
     *
     * @throws UnsupportedOperationException 恒抛：同上
     */
    public Map<String, ?> getTargets() {
        throw new UnsupportedOperationException(
                "ModFileScanData#getTargets: 同上——目标表还没有产出方，空表会被读成「这个文件没有目标」");
    }

    /**
     * 扫描期收集到的 {@code IModInfo} 数据。
     *
     * @throws UnsupportedOperationException 恒抛：同上
     */
    public List<?> getIModInfoData() {
        throw new UnsupportedOperationException(
                "ModFileScanData#getIModInfoData: 同上——扫描期没有收集这份数据，空表会被读成「没有模组信息」");
    }

    /**
     * 上游给 {@code mods.toml} 过滤器用的「这个注解我们关心吗」。
     *
     * @throws UnsupportedOperationException 恒抛：判据依赖上游的注解白名单，我们没有那张表；
     *         返回 {@code t -> false} 会让所有注解都被当成「不关心」，比抛更坏
     */
    public Predicate<Type> interestingAnnotations() {
        throw new UnsupportedOperationException(
                "ModFileScanData#interestingAnnotations: 上游的注解白名单我们没有，"
                        + "返回恒 false 会把所有注解读成「不关心」");
    }

    /** 追加一个语言加载器（上游就是 setter）。 */
    public void addLanguageLoader(Map<String, Object> languageLoader) {
        languageLoaders.putAll(languageLoader);
    }

    /** 追加一个文件的描述符视图（上游就是 adder）。 */
    public void addModFileInfo(IModFileInfo modFileInfo) {
        modFileInfos.add(modFileInfo);
    }
}
