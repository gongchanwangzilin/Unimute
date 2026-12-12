package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 官方名目标（Forge 线混入类的写法）在有 mojmap↔intermediary 表时必须被投影到索引的拼写里去查，
 * 没那张表时必须仍判「名字没投过去」——两个方向都要钉住。
 *
 * <p>来由是真实制品：{@code architectury-9.2.14-forge} 的混入类写
 * {@code @Mixin(value = net.minecraft.world.level.chunk.storage.ChunkSerializer)}、
 * {@code @Inject(method = "read")}，全是官方名；而宿主索引里那个类叫 {@code net.minecraft.class_2852}。
 * 索引是 intermediary、目标是官方名，中间只差一次名字换算。此前 {@code LoaderMain} 在
 * {@code --target-namespace} 取默认值（intermediary）时**不建这张投影表**，于是这类目标一律落
 * {@code MIXIN_TARGET_NAME_NOT_PROJECTED} —— 把我们缺表写成制品的问题。
 *
 * <p>第二个用例是「不许放宽」那一面：表里没有官方名列时，同样的输入**必须仍然拒绝**，
 * 而且仍是那枚码。只做第一个方向，会把「查不到也放行」这种误判放进来。
 */
class OfficialNameTargetProjectionTest {

    private static final String INTERMEDIARY_CLASS = "net/minecraft/class_2852";
    /** 解析结果给出的类名是点分形态（索引里存的是内部名，出口统一成点分）。 */
    private static final String INTERMEDIARY_DOTTED = INTERMEDIARY_CLASS.replace('/', '.');
    private static final String OFFICIAL_CLASS = "net/minecraft/world/level/chunk/storage/ChunkSerializer";
    private static final String MEMBER = "read()V";

    @Test
    void officialNameTargetResolvesWhenTheTableHasAMojmapColumn(@TempDir Path dir) throws IOException {
        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(hostJar(dir))));
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(index, projection(dir, true));

        InjectionTargetRegistry.Resolution resolution = registry.resolve(OFFICIAL_CLASS, MEMBER);

        InjectionTargetRegistry.Resolution.Resolved resolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Resolved.class, resolution,
                        "官方名必须被投影到索引的拼写里再查，而不是判成「名字没投过去」");
        assertEquals(
                INTERMEDIARY_DOTTED + "#" + MEMBER,
                resolved.targetClass() + "#" + resolved.member(),
                "命中的必须是索引里那个 intermediary 类");
    }

    @Test
    void officialNameTargetIsStillRefusedWhenTheTableCarriesNoMojmapColumn(@TempDir Path dir) throws IOException {
        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(hostJar(dir))));
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(index, projection(dir, false));

        InjectionTargetRegistry.Resolution resolution = registry.resolve(OFFICIAL_CLASS, MEMBER);

        LoadRefusal refusal = assertInstanceOf(
                        InjectionTargetRegistry.Resolution.Unresolved.class, resolution)
                .refusal();
        assertEquals(
                "MIXIN_TARGET_NAME_NOT_PROJECTED",
                refusal.code(),
                "没有官方名列时我们确实判不了：这枚码必须还在，不许为了数好看把它去掉");
        assertTrue(
                refusal.detail().contains("投影"),
                "理由要点名缺的是投影表，不是制品写错：" + refusal.detail());
    }

    /** 三列（官方/mojmap/intermediary）与两列（官方/intermediary）两种真实表头。 */
    private static HostMemberProjection projection(Path dir, boolean withMojmap) throws IOException {
        Path tiny = dir.resolve(withMojmap ? "mappings3.tiny" : "mappings2.tiny");
        String header = withMojmap
                ? "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                : "tiny\t2\t0\tofficial\tintermediary\n";
        String classes = withMojmap
                ? "c\tdey\tnet/minecraft/world/level/chunk/storage/ChunkSerializer\t" + INTERMEDIARY_CLASS + "\n"
                : "c\tdey\t" + INTERMEDIARY_CLASS + "\n";
        Files.writeString(tiny, header + classes, StandardCharsets.UTF_8);
        HostNameMappings.NamespaceViews views = HostNameMappings.fromTinyV2AllPairs(tiny);
        if (!withMojmap) {
            return null;
        }
        assertTrue(
                views.knowsNamespace("mojmap"),
                "夹具必须自证表里有 mojmap 列，否则这条用例测的是别的东西: " + views.namespaces());
        return HostMemberProjection.join(
                HostNameMappings.fromTinyV2("mojmap", tiny), HostNameMappings.fromTinyV2("intermediary", tiny));
    }

    /** 索引里的那个类（intermediary 拼写）声明了 {@code read()V}。 */
    private static Path hostJar(Path dir) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, INTERMEDIARY_CLASS, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "read", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        Path jar = dir.resolve("host.jar");
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(INTERMEDIARY_CLASS + ".class"));
            zip.write(writer.toByteArray());
            zip.closeEntry();
        }
        return jar;
    }
}
