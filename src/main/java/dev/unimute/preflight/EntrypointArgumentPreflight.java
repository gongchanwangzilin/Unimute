package dev.unimute.preflight;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.host.EntrypointArgumentProvider;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import org.objectweb.asm.Type;

/**
 * 入口点参数预检：把每个模组的每个入口点描述符对着宿主的能力声明逐参数判定，结论只有「明确通过」与「明确拒绝」。
 *
 * <p>判定依据不是本类里的清单，而是 {@link EntrypointArgumentProvider#suppliedTypes()}：同一个 provider 实例
 * 在运行时负责造对象（{@link EntrypointArgumentProvider#argumentsFor}），所以预检通过等价于运行时有来源。
 * 本类不含任何类型白名单；换了 provider，判定随之改变。
 *
 * <p>两类拒绝，码与归属都定死：
 * <ol>
 *   <li><b>参数类型不受支持</b>（{@link #CODE_ARGUMENT_UNSUPPORTED}）：描述符里的某个参数类型不在
 *       {@code suppliedTypes()} 内。模组本身合法，缺的是宿主能力，因此归因 {@code LOADER_DEFECT} 的
 *       {@link Attribution.LoaderInternal} 并登记进 {@link CapabilityGapCodes}（统计里进 {@code CAPABILITY_GAP} 桶），
 *       绝不判成 {@code MOD_DEFECT}。detail 写出缺哪个类型、宿主目前能提供哪些类型。</li>
 *   <li><b>描述符本身不成立</b>（{@link #CODE_DESCRIPTOR_MALFORMED}）：不是合法方法描述符，或 {@code <init>}
 *       不返回 {@code void}，或入口点是静态初始化器。这是转换产物不可信（IR 与字节码对不上），属加载器缺陷，
 *       不登记为能力缺口。</li>
 * </ol>
 *
 * <p>构造器的<b>可见性与唯一性</b>不在本类判定范围：判定它需要制品字节码，由转换器在读取 {@code @Mod} 类时
 * 判定（零个或多个 public 构造器 ⇒ {@code NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE}）。本类只判 IR 里
 * 已经记录下来的形态与参数类型。
 *
 * <p>确定性：模组按 mod id 排序，入口点按 IR 里的固定顺序处理；拒绝记录按 code / subject / detail 排序。
 */
public final class EntrypointArgumentPreflight {

    /** 入口点参数类型不在宿主可提供清单内（能力缺口，进 CAPABILITY_GAP 桶）。 */
    public static final String CODE_ARGUMENT_UNSUPPORTED =
            CapabilityGapCodes.Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED.code();

    /** 入口点描述符不成立（加载器缺陷，不是能力缺口）。 */
    public static final String CODE_DESCRIPTOR_MALFORMED = "ENTRYPOINT_DESCRIPTOR_MALFORMED";

    private static final String CONSTRUCTOR = "<init>";
    private static final String INITIALIZER = "<clinit>";
    private static final String COMPONENT = "entrypoint-argument-preflight";
    private static final String ARGUMENT_INVARIANT = "入口点描述符里的每个参数类型都必须在宿主可提供清单内，否则默认拒绝";
    private static final String DESCRIPTOR_INVARIANT = "IR 记录的入口点描述符必须是合法方法描述符，且 <init> 返回 void";

    /** 一个明确通过的入口点：参数类型逐个落在宿主清单内。 */
    public record Admission(
            String modId, String className, String methodName, String descriptor, List<String> argumentTypes) {
        public Admission {
            argumentTypes = List.copyOf(argumentTypes);
        }
    }

    public sealed interface Result {
        /** 全部入口点的参数都可提供；admissions 按 (mod id, IR 入口点顺序) 定序。 */
        record Accepted(List<Admission> admissions) implements Result {
            public Accepted {
                admissions = List.copyOf(admissions);
            }
        }

        /** 拒绝时返回全部拒绝记录（按 code / subject / detail 排序），不给部分通过。 */
        record Refused(List<LoadRefusal> refusals) implements Result {
            public Refused {
                refusals = List.copyOf(refusals);
            }
        }
    }

    public Result check(List<UmIr.Mod> mods, EntrypointArgumentProvider provider) {
        List<UmIr.Mod> ordered = new ArrayList<>(mods);
        ordered.sort(Comparator.comparing(mod -> mod.mod().id()));
        List<Admission> admissions = new ArrayList<>();
        List<LoadRefusal> refusals = new ArrayList<>();
        for (UmIr.Mod mod : ordered) {
            for (UmIr.Entrypoint entrypoint : mod.entrypoints()) {
                examine(mod, entrypoint, provider, admissions, refusals);
            }
        }
        if (!refusals.isEmpty()) {
            refusals.sort(Comparator.comparing(LoadRefusal::code)
                    .thenComparing(LoadRefusal::subject)
                    .thenComparing(LoadRefusal::detail));
            return new Result.Refused(List.copyOf(refusals));
        }
        return new Result.Accepted(List.copyOf(admissions));
    }

    private void examine(
            UmIr.Mod mod,
            UmIr.Entrypoint entrypoint,
            EntrypointArgumentProvider provider,
            List<Admission> admissions,
            List<LoadRefusal> refusals) {
        String where = "模组 " + mod.mod().id() + " 的入口点 " + entrypoint.className() + "#"
                + entrypoint.methodName() + entrypoint.descriptor() + "（" + entrypoint.origin().path() + " "
                + entrypoint.origin().pointer() + "）";
        if (INITIALIZER.equals(entrypoint.methodName())) {
            refusals.add(refuseMalformed(mod, where + " 是静态初始化器 <clinit>：宿主无法把静态初始化器当作入口点调用"));
            return;
        }

        Type[] arguments;
        Type returnType;
        try {
            // ASM 对截断描述符的失败点是 getReturnType()/getArgumentTypes()，不是 getMethodType()：
            // 解析整段必须一起包住，否则畸形描述符会以运行时异常逃出预检（不是「默认拒绝」）。
            Type methodType = Type.getMethodType(entrypoint.descriptor());
            arguments = methodType.getArgumentTypes();
            returnType = methodType.getReturnType();
        } catch (RuntimeException malformed) {
            refusals.add(refuseMalformed(mod, where + " 的描述符不是合法方法描述符（"
                    + malformed.getClass().getSimpleName() + ": " + malformed.getMessage() + "）"));
            return;
        }

        if (CONSTRUCTOR.equals(entrypoint.methodName()) && returnType.getSort() != Type.VOID) {
            refusals.add(refuseMalformed(mod, where + " 声明为 <init>，但描述符返回 "
                    + returnType.getClassName() + " 而不是 void：JVM 的构造器只能返回 void"));
            return;
        }

        List<String> argumentTypes = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (Type argumentType : arguments) {
            String typeName = EntrypointArgumentProvider.typeName(argumentType);
            argumentTypes.add(typeName);
            if (!provider.supplies(typeName)) {
                missing.add(typeName);
            }
        }
        if (!missing.isEmpty()) {
            refusals.add(Refusals.capabilityGap(
                    COMPONENT,
                    ARGUMENT_INVARIANT,
                    "CLS-004",
                    CODE_ARGUMENT_UNSUPPORTED,
                    mod.mod().id(),
                    where + " 的参数类型 " + ordered(missing) + " 不在宿主可提供清单内；宿主目前只能提供 "
                            + ordered(provider.suppliedTypes()) + "。宿主没有这些类型在 INIT 阶段的对象来源，"
                            + "运行期无法调用该入口点，按默认拒绝处理——模组本身合法，缺的是宿主能力"));
            return;
        }
        admissions.add(new Admission(
                mod.mod().id(), entrypoint.className(), entrypoint.methodName(), entrypoint.descriptor(), argumentTypes));
    }

    private LoadRefusal refuseMalformed(UmIr.Mod mod, String detail) {
        return Refusals.refuse(new FailureClassifier.Draft(
                CODE_DESCRIPTOR_MALFORMED,
                mod.mod().id(),
                "CLS-006",
                detail + "；IR 记录的入口点必须与制品字节码逐字符一致，描述符不成立说明转换产物不可信，拒绝加载",
                new Attribution.LoaderInternal(COMPONENT, DESCRIPTOR_INVARIANT, true)));
    }

    private static List<String> ordered(Collection<String> types) {
        return List.copyOf(new TreeSet<>(types));
    }
}
