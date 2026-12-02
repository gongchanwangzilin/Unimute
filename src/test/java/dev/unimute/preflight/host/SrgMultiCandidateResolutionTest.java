package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * SRG 名多候选的两档结局：全部命中就全部交出去（{@code Multiple}），只有一条命中仍是 {@code Resolved}。
 *
 * <p>为什么单独成文件：这条判据以前是「多候选就按歧义拒绝」，等于把上游语义「同名全部注入」翻成我们的拒绝。
 * 两个方向都必须钉——只钉多命中那一侧，把单命中也变成 {@code Multiple} 就成了另一头的错。
 */
class SrgMultiCandidateResolutionTest {

    private static final String OWNER = "test/host/Srg";

    @Test
    void oneSrgNameMappedToTwoOfficialMembersResolvesAsMultiple(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry =
                registry(directory, "\tm_1_ ()V tick", "\tm_1_ (I)V tock");

        InjectionTargetRegistry.Resolution.Multiple multiple = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Multiple.class,
                registry.resolve(OWNER, "m_1_"),
                "一个 SRG 名对应两个官方成员时，上游语义是全部命中，不是歧义");

        assertEquals(2, multiple.count(), "命中几条就报几条: " + multiple);
        assertEquals(
                List.of("tick", "tock"),
                multiple.matches().stream()
                        .map(InjectionTargetRegistry.Resolution.Member::name)
                        .toList(),
                "两条命中逐条给出名字，顺序由规范构造器定死: " + multiple);
        assertEquals(
                List.of("()V", "(I)V"),
                multiple.matches().stream()
                        .map(InjectionTargetRegistry.Resolution.Member::descriptor)
                        .toList(),
                "描述符也要逐条给出——注入层靠它分清重载: " + multiple);
    }

    @Test
    void oneSrgNameMappedToOneOfficialMemberStaysResolved(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, "\tm_9_ ()V tick");

        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(OWNER, "m_9_"),
                "单命中仍是 Resolved，不许把常见路径也变成 Multiple");

        assertEquals("tick()V", resolved.member(), "单命中要给出完整成员文本: " + resolved);
    }

    /**
     * 类里同时有 {@code tick()V} 与 {@code tock(I)V}，SRG 表按「左 SRG 名 + 描述符 → 右官方名」写。
     *
     * <p>两行的描述符必须不同：同一个 SRG 名带同一描述符写两遍在表里是同一行（会互相覆盖），
     * 那不是「多候选」，是表本身写重了。
     */
    private static JarInjectionTargetRegistry registry(Path directory, String... srgRows) throws IOException {
        Path classes = directory.resolve("classes");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, OWNER, null, "java/lang/Object", null);
        for (String method : List.of("tick:()V", "tock:(I)V")) {
            int separator = method.indexOf(':');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, method.substring(0, separator), method.substring(separator + 1), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        writer.visitEnd();
        Path target = classes.resolve(OWNER + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());

        StringBuilder tsrg = new StringBuilder("tsrg2 obf srg\n").append(OWNER).append(' ').append(OWNER).append('\n');
        for (String row : srgRows) {
            tsrg.append(row).append('\n');
        }
        Path table = directory.resolve("joined.tsrg");
        Files.writeString(table, tsrg.toString(), StandardCharsets.UTF_8);

        return new JarInjectionTargetRegistry(
                HostClassIndex.ofClassesDirectory(classes),
                null,
                HostSrgMappings.fromTsrg(table),
                AccessWidenerView.empty());
    }
}
