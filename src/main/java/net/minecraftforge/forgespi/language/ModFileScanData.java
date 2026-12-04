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
 * <h2>语料用到的是哪几项</h2>
 *
 * <p>45 件里 4 件引用本类、6 处成员调用：{@link #getAnnotations()} 5 次、{@link #getClasses()} 1 次；
 * 另一个高频类型是嵌套的 {@link AnnotationData}（15 处，含一次 {@code new}）。也就是说：
 * **注解表必须能交出去，类表与目标表今天没有真值可交。**
 *
 * <h2>答得出 / 答不出</h2>
 *
 * <ul>
 *   <li>{@link #getAnnotations()}：真实记账——这个对象自己持有的集合，谁往里加就有什么。**不返回空集冒充
 *       「没有注解」**：空集的意义是「扫描过、确实没有」，而我们还没把扫描结果灌进这份数据。</li>
 *   <li>{@link #getClasses()}、{@link #getTargets()}、{@link #getIModInfoData()}、{@link #interestingAnnotations()}：
 *       抛 {@link UnsupportedOperationException}。理由同上——返回空集合/空表会被读成「这个文件里没有类」。</li>
 *   <li>{@link #addLanguageLoader(Map)}、{@link #addModFileInfo(IModFileInfo)}：真实追加，上游就是两个 setter。</li>
 * </ul>
 *
 * <p><b>本宿主今天不产出本类的实例</b>（没有人调上面两个 setter 把扫描结果填进来），所以这几条判据现在
 * 只在「将来谁建了实例」时生效；写在这里是为了让那个产出方照做，而不是让它自己挑一种语意。
 */
public final class ModFileScanData {

    private final Set<AnnotationData> annotations = new LinkedHashSet<>();
    private final Map<String, Object> languageLoaders = new LinkedHashMap<>();
    private final List<IModFileInfo> modFileInfos = new java.util.ArrayList<>();

    /** 上游的扫描期注解记录：类型、目标种类、所在类、成员名、注解值。 */
    public record AnnotationData(
            Type annotationType, ElementType targetType, Type clazz, String memberName, Map<String, Object> annotationData) {}

    public ModFileScanData() {}

    /** 扫描到的注解（真实记账：谁加了就有，没加就是空）。 */
    public Set<AnnotationData> getAnnotations() {
        return annotations;
    }

    /**
     * 扫描到的类表。
     *
     * @throws UnsupportedOperationException 恒抛：本宿主还没有把扫描结果灌进这份数据，
     *         返回空集会被读成「这个文件里没有类」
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
