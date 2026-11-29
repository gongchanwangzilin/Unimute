package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「本次加载的全部类」这个集合的两条判据，缺一条就会长出假缺口：
 *
 * <ol>
 *   <li>注入目标声明在<b>同制品的另一个模块</b>（嵌套 jar）里：必须解析成功。c2me 的
 *       {@code c2me.…ChunkDataSerializer} 就是这种，静态模型只装外层 jar 时它被报成「类不存在」，
 *       而那是一条把责任推给模组的结论。</li>
 *   <li>目标哪儿都没有：仍然要报，并且<b>点出名字</b>；同时「我们没索引到」与「三个命名空间都没有」
 *       必须是两个值——只有一条判据时，通常是从没触发过的那个方向。</li>
 * </ol>
 */
class LoadedClassSetTest {

    private static final String HOST = "com/example/host/Host";
    private static final String NESTED = "com/example/nested/ChunkDataSerializer";

    @Test
    void classFromNestedModuleOfTheSameArtifactResolves(@TempDir Path directory) {
        Map<String, byte[]> classes = new LinkedHashMap<>();
        classes.put(HOST, classWith(HOST, "tick", "()V"));
        classes.put(NESTED, classWith(NESTED, "save", "(I)V"));

        LoadedHostClasses view = view(directory, classes);

        HostClassView.Lookup.Hit hit = assertInstanceOf(
                HostClassView.Lookup.Hit.class, view.resolve("com.example.nested.ChunkDataSerializer"));
        assertEquals(NESTED, hit.internalName(), "同制品另一模块的类必须命中，且答的是内部名");

        HostClassView.MemberLookup.Hit member = assertInstanceOf(
                HostClassView.MemberLookup.Hit.class,
                view.resolveMember("com.example.nested.ChunkDataSerializer", "save", "(I)V"));
        assertEquals(NESTED, member.ref().owner());
        assertEquals("save", member.ref().name());
    }

    @Test
    void classThatExistsNowhereIsNamedAndUncoveredStaysDistinct(@TempDir Path directory) {
        Map<String, byte[]> classes = new LinkedHashMap<>();
        classes.put(HOST, classWith(HOST, "tick", "()V"));

        LoadedHostClasses view = view(directory, classes);
        HostClassView.Lookup.Absent absent = assertInstanceOf(
                HostClassView.Lookup.Absent.class, view.resolve("com.example.absent.Thing"));
        assertEquals("com.example.absent.Thing", absent.anyName(), "报不存在时必须点名");

        HostClassIndex blindIndex =
                HostClassIndex.ofLoadedClasses("blind", directory.resolve("blind.jar"), Set.of(), name -> null);
        LoadedHostClasses blind = LoadedHostClasses.of(Map.of(), blindIndex, Optional.empty());

        HostClassView.Lookup.Uncovered uncovered = assertInstanceOf(
                HostClassView.Lookup.Uncovered.class, blind.resolve("com.example.absent.Thing"));
        assertEquals("com.example.absent.Thing", uncovered.anyName());
        assertEquals(false, uncovered.reason().isBlank(), "答不了的时候必须说清为什么答不了");
    }

    private static LoadedHostClasses view(Path directory, Map<String, byte[]> classes) {
        HostClassIndex index = HostClassIndex.ofLoadedClasses(
                "probe", directory.resolve("probe.jar"), classes.keySet(), classes::get);
        return LoadedHostClasses.of(classes, index, Optional.empty());
    }

    private static byte[] classWith(String internalName, String method, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        visitor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
