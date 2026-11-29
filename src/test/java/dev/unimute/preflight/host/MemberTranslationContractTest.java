package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主装配方要用的最小形态：两份映射文档进，一个能把成员坐标翻译过去的投影出。
 *
 * <p>这条用例钉住的是「装配方只调一处」：{@code fromMappings} + {@code resolve}。
 * 解析器怎么接、两层映射怎么联结、描述符要翻几遍，都不该由装配方重新拼一遍——
 * 每拼一次就多一套判据，两套判据迟早给出不同答案。
 */
class MemberTranslationContractTest {

    @Test
    void fromMappingsGivesATranslatorThatFindsAnIntermediaryMemberOnAMojmapIndexedHost(@TempDir Path dir)
            throws IOException {
        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(hostJar(dir))));
        HostMemberProjection projection = HostMemberProjection.fromMappings(proguard(dir), tiny(dir));

        HostMemberProjection.Resolution resolution =
                projection.resolve(index, "intermediary", "net/minecraft/class_340", "method_15398()V");

        HostMemberProjection.Resolution.Resolved resolved =
                assertInstanceOf(HostMemberProjection.Resolution.Resolved.class, resolution, () -> "翻译失败: " + resolution);
        assertEquals("tick()V", resolved.member(), "成员名必须翻到宿主那份名字上");
        assertEquals(
                "net.minecraft.world.entity.Entity",
                resolved.declaredBy(),
                "真实声明者要落到宿主索引里的类上，而不是留在 intermediary 名里");
        assertEquals("mojmap", resolved.toNamespace(), "翻译产物必须落在宿主的命名空间里");
    }

    @Test
    void namespaceSpellingsGivesTheThreeWaysToNameAClass(@TempDir Path dir) throws IOException {
        HostMemberProjection projection = HostMemberProjection.fromMappings(proguard(dir), tiny(dir));

        Map<String, String> spellings = projection.namespaceSpellings("net.minecraft.class_340");

        assertEquals("epq", spellings.get("official"), "官方（混淆）写法: " + spellings);
        assertEquals("net.minecraft.world.entity.Entity", spellings.get("mojmap"), "宿主命名空间写法: " + spellings);
        assertEquals("net.minecraft.class_340", spellings.get("intermediary"), "制品写法: " + spellings);
    }

    @Test
    void aMemberThatTheHostDoesNotDeclareIsReportedAsUnresolvedNotAsSilence(@TempDir Path dir) throws IOException {
        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(hostJar(dir))));
        HostMemberProjection projection = HostMemberProjection.fromMappings(proguard(dir), tiny(dir));

        HostMemberProjection.Resolution resolution =
                projection.resolve(index, "intermediary", "net/minecraft/class_340", "method_99999()V");

        HostMemberProjection.Resolution.Unresolved unresolved = assertInstanceOf(
                HostMemberProjection.Resolution.Unresolved.class, resolution, () -> "不存在的成员不许当成解析成功: " + resolution);
        assertTrue(
                unresolved.detail().contains("method_99999"),
                "理由要点名是哪个成员没解析到: " + unresolved.detail());
    }

    private static Path proguard(Path dir) throws IOException {
        Path file = dir.resolve("client-mappings.txt");
        Files.writeString(
                file,
                "net.minecraft.world.entity.Entity -> epq:\n"
                        + "    void tick() -> a\n",
                StandardCharsets.UTF_8);
        return file;
    }

    private static Path tiny(Path dir) throws IOException {
        Path file = dir.resolve("mappings.tiny");
        Files.writeString(
                file,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tepq\tnet/minecraft/class_340\n"
                        + "\tm\t()V\ta\tmethod_15398\n",
                StandardCharsets.UTF_8);
        return file;
    }

    private static Path hostJar(Path dir) throws IOException {
        Path jar = dir.resolve("host.jar");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                "net/minecraft/world/entity/Entity",
                null,
                "java/lang/Object",
                null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        try (OutputStream raw = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(raw)) {
            zip.putNextEntry(new ZipEntry("net/minecraft/world/entity/Entity.class"));
            zip.write(writer.toByteArray());
            zip.closeEntry();
        }
        return jar;
    }
}
