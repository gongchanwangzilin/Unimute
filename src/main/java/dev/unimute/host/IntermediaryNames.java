package dev.unimute.host;

import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.preflight.host.HostMemberNames;
import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 「原版 jar 的混淆名 → intermediary 名」的对照与继承解析：运行期宿主的类名翻译器。
 *
 * <p>为什么需要它：注入产物与模组字节码里写的都是 intermediary 名（{@code net/minecraft/class_2378}），
 * 而 {@code D:/Minecraft/meta} 的原版 jar 里存的是混淆名（{@code hr}）。直接 {@code defineClass} 会让
 * 每一个跨类引用在链接期 {@code NoClassDefFoundError}。Fabric 的 Knot 在启动期做的正是这件事，
 * 我们自己做，因为运行时主导权必须在我们手里。
 *
 * <p>成员名必须<b>沿继承链</b>解析：tiny 表把方法登记在**声明它的类**下面，子类 override 与调用点写的是
 * 子类名。只查 {@code (owner, name, desc)} 会漏掉继承来的成员，结果就是接口改了名、实现侧没改——
 * 那正是 {@code AbstractMethodError} 的来源。这条语义<b>不在本类实现</b>：判据只有一份，在
 * {@code preflight/host/HostMemberNames}（链、声明与访问位来自同源的 {@code HostClassIndex}）。
 * 本类只留三件事：类名双向翻译、整份重写结果的缓存、以及那条**复核用**的成员判据。
 *
 * <p>它给三态：唯一答案 → 用；链上没登记 → 原样保留（合成方法、lambda 体本来就不被映射）；
 * 同层多个不同答案 → **不猜**，原样保留并把歧义记进 {@link #ambiguities()}，由接缝打出来。
 *
 * <p>范围：只翻译名字，不做任何语义判断。字节改写<b>不在这里</b>——整份 jar 交给
 * {@link GameClassRemap}（tiny-remapper）；本类的 {@link #mapMethod}/{@link #mapField} 是同一张表的
 * 独立判据（{@code HostMemberNames}），用途是复核与报告，不是重写的输入。
 */
public final class IntermediaryNames {

    private final HostNameMappings mappings;

    /**
     * 成员改名的唯一判据（{@code preflight/host/HostMemberNames}）：本类不再自己走继承链。
     *
     * <p>为什么交出去：逐类查表会把「接口那一行有名、实现类那一行没有」的覆盖实现留成原名——
     * 接口改成 {@code method_4622}、实现仍叫 {@code e}，运行期就是 {@code AbstractMethodError}。
     * 覆盖链的正确语义只该有一处实现，那处不在本层（在 {@code preflight/host}）。
     *
     * <p>重写已经整份交给 tiny-remapper，所以这条判据现在的作用是<b>复核</b>：同一条覆盖链上我们与上游
     * 给出的名字不一致时，这一边就是第一现场。产品里它被打在启动日志的歧义行上。
     */
    private final HostMemberNames memberNames;

    /** 沿覆盖链撞到多个不同答案的成员：**不猜**，逐条记下来由接缝打出去。 */
    private final List<String> ambiguities = new ArrayList<>();

    /** 映射表与它所描述的那份原版 jar：整份重写（{@link GameClassRemap}）要的就是这两条路径。 */
    private final Path mappingsPath;

    private final Path vanillaJarPath;

    /** 整份原版 jar 的重写结果；一个进程只算一次，见 {@link #remappedGameClasses}。 */
    private volatile Map<String, byte[]> remappedGameClasses;
    /** 建那份重写结果时用的库表签名：第二次以不同的库表进来要抛，不许静默返回旧答案。 */
    private String remappedLibraries;

    private IntermediaryNames(
            HostNameMappings mappings, HostMemberNames memberNames, Path mappingsPath, Path vanillaJarPath) {
        this.mappings = mappings;
        this.memberNames = memberNames;
        this.mappingsPath = mappingsPath;
        this.vanillaJarPath = vanillaJarPath;
    }

    /**
     * 读一份 Tiny v2（命名空间 {@code official} → {@code intermediary}）与原版 jar 的类结构。
     *
     * @param tiny       Fabric 的 {@code mappings.tiny}
     * @param vanillaJar 原版客户端 jar（混淆名）；只读结构与类名，不读方法体
     */
    /** 这份实例绑定的原版 jar：诊断行要并排打出两个调用各自的 jar，否则「两份 jar」与「重写不稳定」分不开。 */
    public Path vanillaJar() {
        return vanillaJarPath;
    }

    public static IntermediaryNames load(Path tiny, Path vanillaJar) throws IOException {
        // 缺输入不是「空表」，是「我们没拿到映射表」：裸 NPE 与「加载器崩了」在外部判据里分不开。
        // 接缝（HostLauncher.launch）会先按 MAPPINGS_ABSENT 拒绝；这里是直调时的守卫。
        if (tiny == null) {
            throw new IllegalArgumentException(
                    "映射表路径为空：没有 mappings 就无法把 intermediary 名解析成官方名（接缝按 MAPPINGS_ABSENT 拒绝）");
        }
        if (vanillaJar == null) {
            throw new IllegalArgumentException("原版 jar 路径为空：没有类结构可读，映射无从核对");
        }
        HostNameMappings mappings = HostNameMappings.fromTinyV2("intermediary", tiny);
        // 类结构索引必须与映射表描述的是同一份 jar：链、声明与访问位都从它读，本类不再自己扫一遍。
        HostClassIndex index = HostClassIndex.ofJar(vanillaJar);
        return new IntermediaryNames(mappings, HostMemberNames.of(mappings, index), tiny, vanillaJar);
    }

    /**
     * 已经解析好的那张 {@code official → intermediary} 表。
     *
     * <p>给 {@code ModByteProjection} 装表用：**复用这一份对象**，不为投影再读一遍同一个 tiny 文件——
     * 两次读盘会得到两个对象，而「映射到底用的是哪一份」在出问题时正是第一现场。
     */
    public dev.unimute.preflight.host.HostNameMappings parsedMappings() {
        return mappings;
    }

    /** 这套对照覆盖多少个类（报告用，不进可比输出）。 */
    public int classCount() {
        return mappings.classCount();
    }

    /** 混淆内部名 → intermediary 内部名；表里没有就原样返回（未混淆的类两边同名）。 */
    public String mapClass(String officialInternalName) {
        return mappings.classNameOrSame(officialInternalName);
    }

    /** intermediary 内部名 → 混淆内部名；表里没有就返回 {@code null}（这个类不是游戏类）。 */
    public String officialName(String intermediaryInternalName) {
        return mappings.sourceClassName(intermediaryInternalName).orElse(null);
    }

    /**
     * 整份原版 jar 重写后的类表（intermediary 内部名 → 字节）。
     *
     * <p>为什么是整份而不是逐类：重写要拿整个 jar 当 classpath 才有继承信息，按类重建等于每次重算全表。
     * 所以引擎一个进程只建一次，结果缓存在这里；**只有第一次调用的库清单生效**——产品里第一个调用方是
     * {@code HostLauncher.launch}，它带的是版本 json 声明的全部库。
     *
     * @param libraries 参与层级解析的库 jar（netty、brigadier 这类父类型只在库里）
     */
    public Map<String, byte[]> remappedGameClasses(List<Path> libraries) {
        String signature = libraries.toString();
        synchronized (this) {
            if (remappedGameClasses != null) {
                // 静默返回旧的那份是这里最贵的错：先问的人（不带库）决定全部下游，后来的人以为自己的库算进去了。
                // 真机代价：7436 个类只重写出 4562，下游报的是「类里没有这个方法」。
                if (!signature.equals(remappedLibraries)) {
                    throw new IllegalStateException("整份重写已经用另一份库表建过了：第一次 " + remappedLibraries
                            + "，这次 " + signature + "；同一个实例上「先问的人决定全部下游」不成立，"
                            + "请让调用方用同一份库表，或换一个 IntermediaryNames 实例");
                }
                return remappedGameClasses;
            }
            remappedGameClasses = GameClassRemap.apply(mappingsPath, vanillaJarPath, List.copyOf(libraries));
            remappedLibraries = signature;
            return remappedGameClasses;
        }
    }

    /**
     * 混淆方法名 -> intermediary 方法名。
     *
     * @param ownerInternal 调用点/声明处（混淆名）
     * @param descriptor    混淆描述符（与 tiny 表的登记口径一致）
     */
    public String mapMethod(String ownerInternal, String name, String descriptor) {
        return resolve(ownerInternal, name, descriptor, HostNameMappings.MemberKind.METHOD);
    }

    /** 混淆字段名 -> intermediary 字段名。 */
    public String mapField(String ownerInternal, String name, String descriptor) {
        return resolve(ownerInternal, name, descriptor, HostNameMappings.MemberKind.FIELD);
    }

    /**
     * 三态：有唯一答案就用它；链上没有登记就原样保留；**同层多个答案不猜**，记下来并原样保留。
     *
     * <p>第三种为什么原样保留而不是抛：这一层是字节改写，抛会把整次启动打断；而「挑一个」会让错误
     * 静默变成运行期的 {@code AbstractMethodError}。原样保留 + 一条可读的歧义记录，是唯一既不打断
     * 也不撒谎的处置——歧义记录由接缝打出去，玩家与复查者都看得见。
     */
    private String resolve(String ownerInternal, String name, String descriptor, HostNameMappings.MemberKind kind) {
        return switch (memberNames.resolve(ownerInternal, name, descriptor, kind)) {
            case HostMemberNames.Resolution.Mapped mapped -> mapped.name();
            case HostMemberNames.Resolution.Unmapped unmapped -> name;
            case HostMemberNames.Resolution.Ambiguous ambiguous -> {
                ambiguities.add(kind.name().toLowerCase(java.util.Locale.ROOT) + " " + ownerInternal + "."
                        + name + descriptor + " 沿覆盖链有 " + ambiguous.candidates().size()
                        + " 个不同答案 " + ambiguous.candidates() + "：不猜，原样保留");
                yield name;
            }
        };
    }

    /** 本次改写里撞到的歧义（可能为空）：一行一条，由接缝印出来，不在这里打日志。 */
    public List<String> ambiguities() {
        return List.copyOf(ambiguities);
    }

}
