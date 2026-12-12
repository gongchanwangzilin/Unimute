package cpw.mods.modlauncher.serviceapi;

import cpw.mods.jarhandling.SecureJar;
import cpw.mods.modlauncher.api.NamedPath;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;

/**
 * 上游 {@code modlauncher}（Forge 1.20.1 那一版）的 {@code ILaunchPluginService}。
 *
 * <h2>为什么这里逐字对齐上游（{@code javap -p -s} 原文 11 个成员 + 3 个嵌套类型）</h2>
 *
 * <p>语料里 {@code modernfix} 两件制品引用本接口的六个成员。之前这份声明是「按引用面挑着写」的，
 * 结果有两处**形态不对**，而形态错了不报编译错、只在运行期炸：
 *
 * <ul>
 *   <li>{@code offerResource(Path, String)} 上游是 <b>{@code default void}</b>，我们曾写成
 *       {@code boolean}——描述符从 {@code (…)V} 变成 {@code (…)Z}，模组按上游写的实现不会覆盖它；</li>
 *   <li>{@code addResources(List<URL>)} 上游是 {@code default void addResources(List<SecureJar>)}——
 *       擦除后同为 {@code (Ljava/util/List;)V}，但声明成 {@code URL} 会让照着上游写的实现对不上语义。</li>
 * </ul>
 *
 * <p>默认方法体也照抄上游字节码：{@code processClass} 的三参版本**直接抛**
 * {@code IllegalStateException("YOU NEED TO OVERRIDE ONE OF THE processClass methods")}，
 * {@code processClassWithFlags} 按 {@code processClass} 的返回值给 {@code SIMPLE_REWRITE}/{@code NO_REWRITE}，
 * {@code getExtension()} 返回 {@code null}，其余四个是空实现。这些是上游自己的默认值，
 * 照抄等于精确对齐，不是「编一个假值」。
 *
 * <h2>我们不会执行它</h2>
 *
 * <p>关键事实：**收下注册不等于它会跑。** 本宿主没有 modlauncher 的 launch plugin 生命周期，模组通过
 * service 声明注册进来的 transformer 一个都不会被调用。这不是静默忽略——宿主侧的扫描把每个声明了
 * 本服务的制品记成能力缺口（我方债），启动摘要逐条打印，{@code --strict} 下中止。
 */
public interface ILaunchPluginService {

    /** 插件名。 */
    String name();

    /** 这个类要不要处理，以及在哪几个阶段处理（上游唯一的抽象方法）。 */
    EnumSet<Phase> handlesClass(Type classType, boolean isEmpty);

    /** 上游默认：忽略原因，转给两参版本。 */
    default EnumSet<Phase> handlesClass(Type classType, boolean isEmpty, String reason) {
        return handlesClass(classType, isEmpty);
    }

    /** 上游默认：直接抛——实现方必须覆盖 processClass 的某一版。 */
    default boolean processClass(Phase phase, ClassNode classNode, Type classType) {
        throw new IllegalStateException("YOU NEED TO OVERRIDE ONE OF THE processClass methods");
    }

    /** 上游默认：转给三参版本。 */
    default boolean processClass(Phase phase, ClassNode classNode, Type classType, String reason) {
        return processClass(phase, classNode, classType);
    }

    /** 上游默认：改了就是 {@link ComputeFlags#SIMPLE_REWRITE}，没改就是 {@link ComputeFlags#NO_REWRITE}。 */
    default int processClassWithFlags(Phase phase, ClassNode classNode, Type classType, String reason) {
        return processClass(phase, classNode, classType, reason)
                ? ComputeFlags.SIMPLE_REWRITE
                : ComputeFlags.NO_REWRITE;
    }

    /** 上游默认：什么也不做。 */
    default void offerResource(Path resourceRoot, String resource) {
    }

    /** 上游默认：什么也不做。 */
    default void addResources(List<SecureJar> resources) {
    }

    /** 上游默认：什么也不做。 */
    default void initializeLaunch(ITransformerLoader transformerLoader, NamedPath[] specialPaths) {
    }

    /** 上游默认：返回 {@code null}（没有扩展对象）。 */
    default <T> T getExtension() {
        return null;
    }

    /** 上游默认：什么也不做。 */
    default void customAuditConsumer(String className, Consumer<String[]> auditHandler) {
    }

    /** 上游的处理阶段：字节变换发生在主线之前还是之后。 */
    enum Phase {
        BEFORE,
        AFTER
    }

    /** 上游的 {@code ComputeFlags}（{@code javap -c -constants} 原文的四个常量值）。 */
    class ComputeFlags {

        public static final int NO_REWRITE = 0;
        public static final int SIMPLE_REWRITE = 256;
        public static final int COMPUTE_MAXS = 1;
        public static final int COMPUTE_FRAMES = 2;

        public ComputeFlags() {
        }
    }

    /**
     * 上游的 transformer 加载器：模组收到它之后用它取其它类的字节。
     *
     * <p>本宿主<b>不会</b>把任何实例交出去（没有 launch plugin 生命周期），这里只为类型与成员面存在。
     */
    interface ITransformerLoader {

        byte[] buildTransformedClassNodeFor(String className) throws ClassNotFoundException;
    }
}
