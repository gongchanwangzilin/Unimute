package dev.unimute.preflight.selector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 无描述符选择器两步处理的最小用例：宿主里唯一命中即放行并给出真实描述符，
 * 同名多候选给 {@code SELECTOR_AMBIGUOUS} 并列出候选，无候选给 {@code SELECTOR_UNRESOLVED}。
 */
class SelectorResolverTest {

    private static final String TARGET = "com.example.host.Widget";
    private static final String PARENT = "com.example.host.Base";

    @Test
    void uniquelyNamedMethodResolvesToTheHostDescriptor(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        SelectorResolver.Resolution resolution = SelectorResolver.resolve(index, TARGET, "renderChar");

        SelectorResolver.Resolution.Unique unique =
                assertInstanceOf(SelectorResolver.Resolution.Unique.class, resolution, () -> "唯一命中必须放行: " + resolution);
        assertEquals("renderChar(La/b/C;)V", unique.member(), "必须给出宿主字节码里的真实参数形态");
        assertEquals(TARGET, unique.declaredBy());
    }

    @Test
    void overloadedNameIsAmbiguousAndListsEveryCandidate(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        SelectorResolver.Resolution resolution = SelectorResolver.resolve(index, TARGET, "accept");

        SelectorResolver.Resolution.Ambiguous ambiguous =
                assertInstanceOf(SelectorResolver.Resolution.Ambiguous.class, resolution, () -> "多候选必须拒绝而不是猜: " + resolution);
        assertEquals(SelectorResolver.Code.SELECTOR_AMBIGUOUS, ambiguous.code());
        assertEquals(List.of("accept(I)V", "accept(Ljava/lang/String;)V"), ambiguous.candidates());
        assertTrue(
                ambiguous.detail().contains("accept(I)V") && ambiguous.detail().contains("accept(Ljava/lang/String;)V"),
                () -> "拒绝理由必须列出全部候选: " + ambiguous.detail());
    }

    @Test
    void nameMissingFromTheExploredHierarchyIsUnresolved(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        SelectorResolver.Resolution resolution = SelectorResolver.resolve(index, TARGET, "notThere");

        SelectorResolver.Resolution.Unresolved unresolved =
                assertInstanceOf(SelectorResolver.Resolution.Unresolved.class, resolution, () -> "无候选必须明确拒绝: " + resolution);
        assertEquals(SelectorResolver.Code.SELECTOR_UNRESOLVED, unresolved.code());
        assertTrue(unresolved.detail().contains("继承推断只做一层"), () -> "能力边界必须写进理由: " + unresolved.detail());
    }

    @Test
    void methodDeclaredByTheDirectParentResolves(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        SelectorResolver.Resolution resolution = SelectorResolver.resolve(index, TARGET, "placeNewPlayer");

        SelectorResolver.Resolution.Unique unique =
                assertInstanceOf(SelectorResolver.Resolution.Unique.class, resolution, () -> "父类声明必须能解析: " + resolution);
        assertEquals("placeNewPlayer(La/b/ServerPlayer;)V", unique.member());
        assertEquals(PARENT, unique.declaredBy(), "必须带出真实声明者");
    }

    @Test
    void explicitDescriptorPassesThroughAndRegexStaysUnexplained(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        assertInstanceOf(
                SelectorResolver.Resolution.Unique.class,
                SelectorResolver.resolve(index, TARGET, "renderChar(La/b/C;)V"));
        assertInstanceOf(SelectorResolver.Parsed.Regex.class, SelectorResolver.parse("/<init>/"));
        SelectorResolver.Resolution regex = SelectorResolver.resolve(index, TARGET, "/<init>/");
        assertEquals(SelectorResolver.Code.SELECTOR_UNRESOLVED, ((SelectorResolver.Resolution.Unresolved) regex).code());
        assertInstanceOf(SelectorResolver.Parsed.Malformed.class, SelectorResolver.parse("tick("));
    }

    // ------------------------------------------------------------------ 夹具

    private static HostClassIndex hostIndex(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                PARENT.replace('.', '/') + ".class",
                hostClass(
                        PARENT,
                        "java/lang/Object",
                        List.of("placeNewPlayer(La/b/ServerPlayer;)V", "tick()V")));
        entries.put(
                TARGET.replace('.', '/') + ".class",
                hostClass(
                        TARGET,
                        PARENT.replace('.', '/'),
                        List.of("renderChar(La/b/C;)V", "accept(I)V", "accept(Ljava/lang/String;)V", "withLabel(Ljava/lang/String;)V")));
        return HostClassIndex.ofJar(ModJarBuilder.write(directory, "host.jar", entries));
    }

    private static byte[] hostClass(String className, String superName, List<String> methods) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, className.replace('.', '/'), null, superName, null);
        for (String method : methods) {
            int paren = method.indexOf('(');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, method.substring(0, paren), method.substring(paren), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 0);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
