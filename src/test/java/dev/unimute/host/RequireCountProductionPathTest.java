package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 配置级 {@code injectors.defaultRequire} 必须真的起作用：产品入口跑一件 {@code defaultRequire: 2}、
 * 实际只匹配到 1 处的制品，结局是**带码拒绝**，不是「静默少做」。
 *
 * <p>这条用例存在的理由，是它此前不可能存在：装配层一直调两参 {@code InjectionEngine.apply}，
 * 引擎内部把下界写死成 {@code DEFAULT_REQUIRE = 0}，于是配置里写什么、注解里写什么，产品路上都不生效——
 * <b>一个字段怎么填都无所谓，所以没人发现它填错了</b>。下界改成按配置逐个带进 {@code MixinSource}
 * 之后，这条路径第一次有可能产出拒绝，也就第一次测得出来。
 *
 * <p>夹具是**合成制品**（{@code ModJarBuilder} 现场写出的 jar），只证明判据路径，不参与真实通过率，
 * 也不证明任何真实下载制品的结局。语料里没有任何一件声明非零 {@code defaultRequire}——这条路径至今
 * 没有真实制品覆盖，这是事实，不是省略。
 *
 * <p>这里走的是 {@link LoaderMain#run}（生产入口），不是直接调 {@code InjectionWiring}：同一个能力两个入口时，
 * 测试必须走产品走的那条。
 */
class RequireCountProductionPathTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String MIXIN_ENTRY = "com/example/mixin/RequireTwoMixin.class";
    private static final String MIXIN_CONFIG_ENTRY = "require2.mixins.json";

    @Test
    void configuredCountRequirementAboveOneIsRefusedThroughTheProductionEntry(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = requireTwoMod(directory.resolve("mods"));

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        // 证据原样进 CI 日志：这条路径的 print 面此前没有任何人见过。
        for (String line : captured.out().split("\\R")) {
            if (line.contains("REQUIRE") || line.startsWith("injection ") || line.startsWith("refusal ")) {
                System.out.println("REQUIRE-COUNT-EVIDENCE exit=" + captured.exitCode() + " " + line);
            }
        }

        assertEquals(LoaderMain.EXIT_REFUSED, captured.exitCode(),
                () -> "下界 2 只匹配到 1 处是硬失败（上游对计数不符就是硬失败）: " + captured.out());
        assertTrue(captured.out().contains("MIXIN_REQUIRE_COUNT_UNMET"),
                () -> "码必须是 MIXIN_REQUIRE_COUNT_UNMET，不是定位期的零匹配码: " + captured.out());
        assertTrue(everything(captured, directory).contains("require=2 matched=1"),
                () -> "拒绝理由必须带 `require=2 matched=1`——只写「没满足」的话，"
                        + "读的人分不清是要求写高了还是我们少匹配了: " + captured.out());
    }

    /**
     * 判决行与报告里任一处出现该片段即可：这条用例钉的是「这个事实有没有被印出来」，
     * 不钉它印在哪一节——那是打印面的口径，改一节不该让这条断言改。
     */
    private static String everything(Captured captured, Path directory) {
        StringBuilder all = new StringBuilder(captured.out()).append('\n').append(captured.err());
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                byte[] bytes = Files.readAllBytes(file);
                all.append('\n').append(new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return all.toString();
    }

    private static Path hostJar(Path directory) throws IOException {
        Files.createDirectories(directory);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    private static Path requireTwoMod(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "require2",
                  "version": "1.0.0",
                  "mixins": ["require2.mixins.json"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CONFIG_ENTRY, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["RequireTwoMixin"],
                  "injectors": {"defaultRequire": 2}
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_ENTRY, requireTwoMixin());
        return ModJarBuilder.write(directory, "require-two.jar", entries);
    }

    /** {@code @Mixin(MinecraftClient.class)} + {@code @Inject(method="tick()V", at=@At("RETURN"))}。 */
    private static byte[] requireTwoMixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                "com/example/mixin/RequireTwoMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType("net/minecraft/client/MinecraftClient"));
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onReturn", "()V", null, null);
        AnnotationVisitor inject = body.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        inject.visit("method", "tick()V");
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "RETURN");
        at.visitEnd();
        inject.visitEnd();
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Captured runLoaderMain(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out, String err) {}
}
