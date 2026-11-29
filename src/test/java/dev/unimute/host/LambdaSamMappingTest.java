package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * lambda 的调用点名字必须按**它实现的接口**映射：{@code invokedynamic} 里的 {@code name}
 * 就是 SAM 方法名，改接口方法名却不动这个名字，lambda 类就一个 SAM 都没实现到，
 * 调用方按改名后的名字去调 → {@code AbstractMethodError}。
 *
 * <p>为什么不能按宿主类查：同一个混淆名 {@code a}、同一个描述符 {@code (Lacq;)Ljava/util/Optional;}，
 * 在 {@code ajo}（{@code class_3268}）名下是 {@code method_45188}，在 {@code ala}（{@code class_5912}）
 * 名下是 {@code method_14486}——那是两个方法。拿错一个，等于凭空造出一个不存在的方法。
 *
 * <p>用例打真实客户端 jar 字节：对每个含 lambda 的类，逐条断言改写后的名字等于
 * 「返回类型那个接口」在表里的 SAM 名；再断言至少有一条真的被改过（判据不是恒真的）。
 */
class LambdaSamMappingTest {

    private static final Path CLIENT_JAR = Path.of(
            "D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar");
    private static final Path MAPPINGS = Path.of(
            "C:/Users/Administrator/.capy/work/host-jar/maps/intermediary/mappings/mappings.tiny");
    private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";

    /** 扫多少个含 lambda 的类：真实 jar 里足够多，几十个就够证明判据而不是抽样运气。 */
    private static final int SAMPLE_CLASSES = 120;

    @Test
    void everyLambdaCallsTheMappedSamName() throws IOException {
        assumeRealJar();
        IntermediaryNames names = names();
        IntermediaryClassRewriter rewriter = new IntermediaryClassRewriter(names);

        List<String> evidence = new ArrayList<>();
        int checked = 0;
        int renamed = 0;
        for (Map.Entry<String, byte[]> entry : lambdas().entrySet()) {
            byte[] rewritten = rewriter.rewrite(entry.getValue());
            List<Site> before = sites(entry.getValue());
            List<Site> after = sites(rewritten);
            assertEquals(before.size(), after.size(),
                    "改写不许增删调用点: " + entry.getKey() + " " + before.size() + " → " + after.size());
            for (int index = 0; index < before.size(); index++) {
                Site original = before.get(index);
                Site mapped = after.get(index);
                String expected = names.mapMethod(
                        original.interfaceInternalName(), original.name(), original.samDescriptor());
                assertEquals(expected, mapped.name(),
                        "lambda 的 SAM 名必须按它实现的接口映射: " + entry.getKey() + "#" + original.where()
                                + " " + original.name() + original.samDescriptor()
                                + "（接口 " + original.interfaceInternalName() + "）");
                checked++;
                if (!original.name().equals(mapped.name())) {
                    renamed++;
                    if (evidence.size() < 3) {
                        evidence.add(entry.getKey() + "#" + original.where() + " → "
                                + original.interfaceInternalName() + "." + original.name()
                                + original.samDescriptor() + " 映射为 " + mapped.name());
                    }
                }
                assertNotEquals(null, mapped.interfaceInternalName());
                assertEquals(names.mapClass(original.interfaceInternalName()), mapped.interfaceInternalName(),
                        "调用点的返回类型（那个函数式接口）也必须一起映射: " + entry.getKey());
            }
        }
        assertTrue(checked > 0, "真实 jar 里一条 lambda 都没扫到，判据没有输入");
        assertTrue(renamed > 0,
                "一条都没被改过说明判据是恒真的（或映射没生效）: 检查了 " + checked + " 条");
        for (String line : evidence) {
            System.out.println("lambda-sam " + line);
        }
        System.out.println("lambda-sam checked=" + checked + " renamed=" + renamed);
    }

    /** 没有 lambda 的类里，其它引导方法的调用点名不许被改——这条是「不动」那半边的判据。 */
    @Test
    void nonLambdaCallSitesKeepTheirNames() throws IOException {
        assumeRealJar();
        IntermediaryNames names = names();
        IntermediaryClassRewriter rewriter = new IntermediaryClassRewriter(names);

        int checked = 0;
        for (Map.Entry<String, byte[]> entry : allClasses().entrySet()) {
            List<Site> before = otherCallSites(entry.getValue());
            if (before.isEmpty()) {
                continue;
            }
            List<Site> after = otherCallSites(rewriter.rewrite(entry.getValue()));
            assertEquals(before.size(), after.size(), "改写不许增删调用点: " + entry.getKey());
            for (int index = 0; index < before.size(); index++) {
                assertEquals(before.get(index).name(), after.get(index).name(),
                        "非 lambda 的引导方法里，调用点名不是成员名，不许改: " + entry.getKey()
                                + "#" + before.get(index).where() + " bootstrap=" + before.get(index).bootstrap());
                checked++;
            }
            if (checked > 50) {
                return;
            }
        }
        assertTrue(checked > 0, "一个非 lambda 的自定义调用点都没扫到");
    }

    private static List<Site> sites(byte[] bytes) {
        return collect(bytes, true);
    }

    private static List<Site> otherCallSites(byte[] bytes) {
        return collect(bytes, false);
    }

    private static List<Site> collect(byte[] bytes, boolean lambda) {
        List<Site> found = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInvokeDynamicInsn(
                            String callSite, String text, Handle bootstrap, Object... arguments) {
                        boolean isLambda = LAMBDA_METAFACTORY.equals(bootstrap.getOwner());
                        if (isLambda != lambda) {
                            return;
                        }
                        Type retour = Type.getReturnType(text);
                        String samDescriptor = arguments.length > 0
                                        && arguments[0] instanceof Type type
                                        && type.getSort() == Type.METHOD
                                ? type.getDescriptor()
                                : text;
                        found.add(new Site(
                                name,
                                callSite,
                                retour.getSort() == Type.OBJECT ? retour.getInternalName() : "",
                                samDescriptor,
                                bootstrap.getOwner()));
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);
        return found;
    }

    /** 真实 jar 里前 {@value #SAMPLE_CLASSES} 个含 lambda 的类：混淆名 → 原始字节。 */
    private static Map<String, byte[]> lambdas() throws IOException {
        Map<String, byte[]> chosen = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : allClasses().entrySet()) {
            if (!collect(entry.getValue(), true).isEmpty()) {
                chosen.put(entry.getKey(), entry.getValue());
                if (chosen.size() >= SAMPLE_CLASSES) {
                    return chosen;
                }
            }
        }
        return chosen;
    }

    private static Map<String, byte[]> allClasses;

    private static Map<String, byte[]> allClasses() throws IOException {
        if (allClasses == null) {
            allClasses = HostClassLoader.readClasses(CLIENT_JAR);
        }
        return allClasses;
    }

    private static IntermediaryNames names() throws IOException {
        return IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
    }

    private static void assumeRealJar() {
        assumeTrue(Files.isRegularFile(CLIENT_JAR) && Files.isRegularFile(MAPPINGS),
                "本机缺少真实客户端 jar 或映射表，跳过（这条是验收项，不许在这里假装通过）");
    }

    /** 一条调用点：在哪个方法里、调用点名、它实现的接口、SAM 的描述符、引导方法 owner。 */
    private record Site(String where, String name, String interfaceInternalName, String samDescriptor, String bootstrap) {}
}
