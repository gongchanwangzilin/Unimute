package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 只写成员名的注入目标（Mixin 允许这么写）必须落在三态之一，没有第四态。
 *
 * <p>以前裸名直接判 `MIXIN_TARGET_MEMBER_MALFORMED`，把 sodium / lithium / iris / create 这类主流模组的
 * 注入目标整件拒掉——而它们本来就是合法写法。这里的判据是：**名字在目标类的继承链上唯一即定**；
 * 同名多载才拒绝，且候选全列（不许取第一个）；一个都没有才谈得上「不存在」。
 *
 * <p>和「我没探到 ≠ 它不存在」同一个原则：**「我没要求你写描述符」也不等于「我无法确定」**。
 */
class JarInjectionTargetBareNameTest {

    @Test
    void bareNameThatMatchesExactlyOneMemberResolvesWithItsRealDescriptor(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V", "other:I"}, new String[0]));

        JarInjectionTargetRegistry.Resolution.Resolved resolved = resolved(registry.resolve("net/minecraft/Entity", "tick"));

        assertEquals("tick()V", resolved.member(), "唯一命中就把真实的 name+descriptor 带出去，不猜");
        assertEquals("net.minecraft.Entity", resolved.declaredBy());
    }

    @Test
    void bareFieldNameResolvesToo(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", "java/lang/Object", new String[0], new String[] {"count:I"}));

        assertEquals("count:I", resolved(registry.resolve("net/minecraft/Holder", "count")).member());
    }

    @Test
    void bareNameOnAnInterfaceDefaultMethodResolves(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/Tickable", "java/lang/Object", new String[] {"tick:()V"}, new String[0]);
        writeClass(classes, "net/minecraft/Entity", "java/lang/Object", new String[0], new String[0]);
        rewriteWithInterface(classes, "net/minecraft/Entity", "net/minecraft/Tickable");

        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
        JarInjectionTargetRegistry.Resolution.Resolved resolved =
                resolved(registry.resolve("net/minecraft/Entity", "tick"));

        assertEquals("tick()V", resolved.member());
        assertEquals("net.minecraft.Tickable", resolved.declaredBy(), "声明者是接口，接口必须在继承链上");
    }

    @Test
    void interfaceDefaultAndImplementorOverrideCountAsOneMemberNotTwo(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/Tickable", "java/lang/Object", new String[] {"tick:()V"}, new String[0]);
        // 实现类自己也声明了同签名方法（覆写）：这在字节码里是真的两条声明，但**逻辑上是一个成员**。
        writeClass(
                classes, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V"}, new String[0], "net/minecraft/Tickable");
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));

        JarInjectionTargetRegistry.Resolution.Resolved resolved =
                resolved(registry.resolve("net/minecraft/Entity", "tick"));

        assertEquals("tick()V", resolved.member());
        assertEquals(
                "net.minecraft.Entity",
                resolved.declaredBy(),
                "两边都声明时落在目标类自己的声明上；把接口与覆写算成两个候选会让这条合法目标被误拒");
    }

    @Test
    void descriptorlessShapesFromRefmapAreNotMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V"}, new String[] {"flag:Z"}));

        assertEquals("tick()V", resolved(registry.resolve("net/minecraft/Entity", "tick()")).member(),
                "name() 是空参数表，不是畸形");
        assertEquals("tick()V", resolved(registry.resolve("net/minecraft/Entity", "tick:")).member(),
                "name: 是空字段描述符，不是畸形");
        assertEquals("flag:Z", resolved(registry.resolve("net/minecraft/Entity", "flag:")).member(),
                "空描述符的字段名要按名字唯一解析");
    }

    @Test
    void bareNameWithTwoOverloadsTakesTheFirstAndRecordsEveryCandidate(@TempDir Path directory) throws IOException {
        // 上游 @Inject 的 Quantifier.DEFAULT 夹成 1：裸名命中多个**同种**成员时取第一条即停，
        // 不是拒绝。拒绝只留给跨命名空间歧义（同名既是方法又是字段）——那种情况我们不知道调用方要哪一种。
        // 取第一条不等于「其余候选不要了」：它们必须出现在 choices() 里，由计划装配方全部展开，
        // 否则静态计划报一个插槽、实际注入 N 处，自述与事实不一致。
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Dup", "java/lang/Object", new String[] {"tick:()V", "tick:(I)V"}, new String[0]));

        // 裸名命中多个**同种**成员：上游语义是**全部命中、全部注入**，所以解析结果是 Multiple，
        // 不是「取第一条」。旧理解（Quantifier.DEFAULT 夹成 1）在 L3 的 0608e186 之后不成立：
        // 产品答的是「几条、分别是哪几条」，由调用方全部展开。这条用例的价值在于证明多命中
        // 不会被折成 Unresolved —— 那等于把上游的宽容翻成我们的拒绝。
        JarInjectionTargetRegistry.Resolution.Multiple multiple = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Multiple.class,
                registry.resolve("net/minecraft/Dup", "tick"),
                "裸名多命中必须是 Multiple：全部命中、全部注入");
        assertEquals(2, multiple.count(), "命中几条要如实报：" + multiple);
        assertEquals("tick()V",
                multiple.matches().get(0).name() + multiple.matches().get(0).descriptor(),
                "顺序固定（name、descriptor、access）：第一条是 tick()V");
        assertEquals("tick(I)V",
                multiple.matches().get(1).name() + multiple.matches().get(1).descriptor(),
                "第二条是 tick(I)V");
        JarInjectionTargetRegistry.Choice choice = registry.choices().stream()
                .filter(candidate -> candidate.target().contains("tick"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("取第一条必须记一行台账: " + registry.choices()));
        assertEquals(2, choice.candidates(), "候选条数要写出来，才看得出这是「多候选取了第一条」而不是「只有一个」: " + choice);
        assertTrue(
                choice.expanded().contains("tick()V") && choice.expanded().contains("tick(I)V"),
                "两个重载都要在展开表里：实际注入是全部展开: " + choice);

        // 不变式（两条，比注释能扛）：`chosen` 是「保留第一个」的兼容字段，`expanded` 才是权威。
        // 今天它们由注释分工，而注释不会被检查——哪天有人按 `chosen` 装配计划，裸名多候选就会少注入
        // N-1 处，症状是 APPLIED 正常、功能静默缺失。所以把这条关系钉成断言：
        // ① 被选中的那条必须出现在展开表里（否则台账自相矛盾）；
        // ② 展开条数必须等于候选条数（否则「选过 N 条只展开 M 条」这种事没人发现）。
        //
        // ①的比较口径：两栏**故意不同域**——`chosen` 给人读，带 ` @declaredBy`（落点是哪个类）；
        // `expanded` 是计划面，只有纯 `name+desc`。所以比的是签名那一段，不是整串。
        // 拿整串去比会让「chosen 是否在 expanded 里」永远为假，而看起来像产品错了。
        String chosenSignature = choice.chosen().indexOf(' ') < 0
                ? choice.chosen()
                : choice.chosen().substring(0, choice.chosen().indexOf(' '));
        assertTrue(
                choice.expanded().contains(chosenSignature),
                "被选中的那条（签名部分）必须在 expanded 里：chosen 带 declaredBy 供人读，expanded 才是装配面: "
                        + choice);
        assertEquals(
                choice.candidates(),
                choice.expandCount(),
                "展开条数必须等于候选条数，否则计划与实际注入不是同一个数: " + choice);
    }

    @Test
    void sameNameAsMethodAndFieldStaysAmbiguous(@TempDir Path directory) throws IOException {
        // 5cfbefc11 之后「同种成员多候选」与「跨命名空间歧义」是两个方向的分支：
        // 前者取第一条（上游 Quantifier.DEFAULT 夹成 1），后者仍然拒绝——`@Inject(method=)` 只能落方法、
        // `@Shadow` 只能落字段，而拿 ANY 来问的时候我们不知道调用方要哪一种，替它挑等于替它决定语义。
        // 这条负例的存在意义是让那个分支至少分过一次类，而不是只写在注释里。
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Both", "java/lang/Object", new String[] {"tick:()V"}, new String[] {"tick:Z"}));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                unresolved(registry.resolve("net/minecraft/Both", "tick"));

        assertEquals(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS.code(),
                unresolved.refusal().code(),
                "同名既是方法又是字段：跨命名空间歧义必须拒绝，不取第一条");
        assertTrue(
                unresolved.refusal().detail().contains("tick()V") && unresolved.refusal().detail().contains("tick:Z"),
                "detail 要把两个候选都列出来: " + unresolved.refusal().detail());
    }

    @Test
    void bareNameThatMatchesNothingIsNotReportedAsMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V"}, new String[0]));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                unresolved(registry.resolve("net/minecraft/Entity", "nope"));

        assertTrue(
                !unresolved.refusal().detail().contains("不是合法的 name+descriptor"),
                "裸名是合法写法，结局不该是「形态不合法」: " + unresolved.refusal().detail());
    }

    private static JarInjectionTargetRegistry registry(Path directory, Path classes) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
    }

    private static Path classWith(
            Path directory, String name, String superName, String[] methods, String[] fields) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, name, superName, methods, fields);
        return classes;
    }

    private static JarInjectionTargetRegistry.Resolution.Resolved resolved(
            JarInjectionTargetRegistry.Resolution resolution) {
        return (JarInjectionTargetRegistry.Resolution.Resolved) resolution;
    }

    private static JarInjectionTargetRegistry.Resolution.Unresolved unresolved(
            JarInjectionTargetRegistry.Resolution resolution) {
        return (JarInjectionTargetRegistry.Resolution.Unresolved) resolution;
    }

    private static void writeClass(
            Path root, String name, String superName, String[] methods, String[] fields) throws IOException {
        writeClass(root, name, superName, methods, fields, null);
    }

    private static void rewriteWithInterface(Path root, String name, String declaredInterface) throws IOException {
        writeClass(root, name, "java/lang/Object", new String[0], new String[0], declaredInterface);
    }

    private static void writeClass(
            Path root,
            String name,
            String superName,
            String[] methods,
            String[] fields,
            String declaredInterface)
            throws IOException {
        ClassWriter writer = new ClassWriter(0);
        String[] interfaces = declaredInterface == null ? null : new String[] {declaredInterface};
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName, interfaces);
        for (String method : methods) {
            int separator = method.indexOf(':');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, method.substring(0, separator), method.substring(separator + 1), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        for (String field : fields) {
            int separator = field.indexOf(':');
            FieldVisitor visitor = writer.visitField(
                    Opcodes.ACC_PUBLIC, field.substring(0, separator), field.substring(separator + 1), null, null);
            visitor.visitEnd();
        }
        writer.visitEnd();
        Path target = root.resolve(name + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
