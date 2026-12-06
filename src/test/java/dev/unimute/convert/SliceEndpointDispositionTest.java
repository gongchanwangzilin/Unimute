package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.forge.ForgeConverter;
import dev.unimute.convert.forge.ForgeTomlFixtures;
import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 三个转换器在「不解释的 {@code @Slice} 端点」上必须给出<b>同一种处置</b>：这个事实不许因为制品写成
 * Fabric / Forge / NeoForge 三族而分成三种结论。
 *
 * <p>每个转换器两条，唯一变量是端点种类词写成了什么：
 *
 * <ul>
 *   <li><b>正例</b>：{@code @At("STORE")} —— 上游合法种类词、我们没实现 ⇒ 记缺口、<b>继续转换</b>，
 *       这一条注入整条不落地（绝不按全方法注入）；</li>
 *   <li><b>反例</b>：{@code @At("HEAD TAIL")} —— 种类词根本不是一个注入点 id ⇒ 模组写坏了，
 *       整件按 {@code MOD_DEFECT} 拒绝，码是 {@code MIXIN_SLICE_MALFORMED}（今天由
 *       {@link Refusals#MIXIN_SLICE_UNSUPPORTED} 这个别名印出，L1 改名那笔合入后同一个常量印新码）。</li>
 * </ul>
 *
 * <p>为什么反例必须存在：只做正例那一半，等于「凡是不认识就记债继续跑」——模组把 slice 写坏时我们
 * 会带着一段读不懂的范围往下走，最后崩在别人身上；只做反例那一半，就是我方债记到模组头上的老病。
 */
class SliceEndpointDispositionTest {

    private static final String FABRIC_METADATA = """
            {
              "schemaVersion": 1,
              "id": "slicemod",
              "version": "1.0.0",
              "entrypoints": {"main": ["com.example.SliceMod"]},
              "mixins": ["slicemod.mixins.json"],
              "depends": {"minecraft": "1.20.1"}
            }
            """;

    private static final String MIXIN_CONFIG = """
            {"package": "com.example.mixin", "mixins": ["SliceMixin"]}
            """;

    private static final String MALFORMED_AT = "HEAD TAIL";

    // ------------------------------------------------------------ 正例：记缺口、继续转换

    @Test
    void fabricConverterRecordsUnimplementedEndpointAsAGap(@TempDir Path directory) throws IOException {
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(fabricJar(directory, "STORE")));

        assertGapRecorded(converted.gaps(), "STORE");
        assertNothingCarried(converted.ir(), "FABRIC");
    }

    @Test
    void forgeConverterRecordsUnimplementedEndpointAsAGap(@TempDir Path directory) throws IOException {
        ForgeConverter.Outcome.Converted converted = assertInstanceOf(
                ForgeConverter.Outcome.Converted.class,
                new ForgeConverter().convert(forgeJar(directory, "STORE")));

        assertGapRecorded(converted.gaps(), "STORE");
        List<UmIr.Mod> irs = converted.irs();
        assertEquals(1, irs.size(), "单模组制品应当出一份 IR: " + irs);
        assertNothingCarried(irs.get(0), "FORGE");
    }

    @Test
    void neoForgeConverterRecordsUnimplementedEndpointAsAGap(@TempDir Path directory) throws IOException {
        NeoForgeConverter.Outcome.Converted converted = assertInstanceOf(
                NeoForgeConverter.Outcome.Converted.class,
                new NeoForgeConverter().convert(neoForgeJar(directory, "STORE")));

        assertGapRecorded(converted.gaps(), "STORE");
        assertNothingCarried(converted.ir(), "NEOFORGE");
    }

    // ------------------------------------------------------------ 反例：端点写法不成立 ⇒ 整件拒绝

    @Test
    void fabricConverterRefusesEndpointThatIsNotAKindToken(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = assertInstanceOf(
                        FabricConverter.Outcome.Refused.class,
                        new FabricConverter().convert(fabricJar(directory, MALFORMED_AT)))
                .refusal();

        assertMalformedEndpointRefused(refusal);
    }

    @Test
    void forgeConverterRefusesEndpointThatIsNotAKindToken(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = assertInstanceOf(
                        ForgeConverter.Outcome.Refused.class,
                        new ForgeConverter().convert(forgeJar(directory, MALFORMED_AT)))
                .refusal();

        assertMalformedEndpointRefused(refusal);
    }

    @Test
    void neoForgeConverterRefusesEndpointThatIsNotAKindToken(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = assertInstanceOf(
                        NeoForgeConverter.Outcome.Refused.class,
                        new NeoForgeConverter().convert(neoForgeJar(directory, MALFORMED_AT)))
                .refusal();

        assertMalformedEndpointRefused(refusal);
    }

    // ------------------------------------------------------------ 断言（三个转换器共用同一套判据）

    private static void assertGapRecorded(List<CapabilityGap> gaps, String kind) {
        List<String> codes = gaps.stream().map(CapabilityGap::code).toList();
        assertTrue(
                codes.contains(CapabilityGapCodes.Code.MIXIN_SLICE_UNSUPPORTED.code()),
                "不解释的端点种类必须记成缺口码，实际缺口码: " + codes);
        assertTrue(
                gaps.stream().anyMatch(gap -> gap.reason().contains("@At(\"" + kind + "\")")),
                "缺口理由必须点名端点种类，实际: " + gaps);
    }

    /** 不解释的端点既不许当成「没写 slice」，也不许换个边界落地：这一条注入必须整条不在 IR 里。 */
    private static void assertNothingCarried(UmIr.Mod ir, String loader) {
        long carried = ir.mixins().stream()
                .flatMap(config -> config.mixins().stream())
                .flatMap(mixin -> mixin.injectionTargets().stream())
                .count();
        assertEquals(0, carried, loader + " 的不解释端点必须让这条注入整条不落地，实际承载: " + carried);
    }

    private static void assertMalformedEndpointRefused(LoadRefusal refusal) {
        assertEquals(
                Refusals.MIXIN_SLICE_UNSUPPORTED,
                refusal.code(),
                "端点种类词不成形是模组把 slice 写坏了，必须是那一档拒绝码（L1 改名后同一常量印 MIXIN_SLICE_MALFORMED）");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "归因必须是模组缺陷，不是我方债: " + refusal);
        assertTrue(
                refusal.detail().contains("@At(\"" + MALFORMED_AT + "\")"),
                "理由必须点名端点原文，实际: " + refusal.detail());
    }

    // ------------------------------------------------------------ 夹具

    private static Path fabricJar(Path directory, String atKind) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8(FABRIC_METADATA));
        entries.put("slicemod.mixins.json", utf8(MIXIN_CONFIG));
        entries.put("com/example/SliceMod.class", plainClass("com/example/SliceMod"));
        entries.put("com/example/mixin/SliceMixin.class", mixinClass(atKind));
        return zip(directory, "slicemod-fabric.jar", entries);
    }

    private static Path forgeJar(Path directory, String atKind) throws IOException {
        return ForgeTomlFixtures.minimal("slicemod-forge.jar")
                .classBytes("com.example.mixin.ExampleMixin", mixinClass(atKind))
                .write(directory);
    }

    private static Path neoForgeJar(Path directory, String atKind) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/neoforge.mods.toml", utf8(ModJarBuilder.NEOFORGE_METADATA.replace("neomod.mixins.json",
                "slicemod.mixins.json")));
        entries.put("slicemod.mixins.json", utf8(MIXIN_CONFIG));
        entries.put("com/example/neoforge/NeoExampleMod.class", modAnnotatedClass("com/example/neoforge/NeoExampleMod"));
        entries.put("com/example/mixin/SliceMixin.class", mixinClass(atKind));
        return zip(directory, "slicemod-neoforge.jar", entries);
    }

    private static byte[] plainClass(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 带 {@code @Mod("neomod")} 与 public 无参构造器：NeoForge 没有这个类就整件拒绝，与 slice 无关。
     *
     * <p>{@code @Mod} 的值必须与 {@code neoforge.mods.toml} 的 {@code modId} 一致——否则转换器先按身份
     * 不匹配拒绝，测的就不是 slice 那一档了（第一版夹具正是这么红的）。
     */
    private static byte[] modAnnotatedClass(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        AnnotationVisitor mod = writer.visitAnnotation("Lnet/neoforged/fml/common/Mod;", true);
        mod.visit("value", "neomod");
        mod.visitEnd();
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一条 {@code @Inject(method = "tick()V", slice = @Slice(from = @At(kind)))} 的处理器。 */
    private static byte[] mixinClass(String atKind) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/mixin/SliceMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType("net/minecraft/client/Minecraft"));
        targets.visitEnd();
        mixin.visitEnd();

        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PUBLIC, "handler", "()V", null, null);
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 1);
        AnnotationVisitor injection =
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        injection.visit("method", "tick()V");
        AnnotationVisitor slice = injection.visitAnnotation("slice", "Lorg/spongepowered/asm/mixin/injection/Slice;");
        AnnotationVisitor from = slice.visitAnnotation("from", "Lorg/spongepowered/asm/mixin/injection/At;");
        from.visit("value", atKind);
        from.visitEnd();
        slice.visitEnd();
        injection.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static Path zip(Path directory, String fileName, Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Path jar = directory.resolve(fileName);
        Files.write(jar, bytes.toByteArray());
        return jar;
    }
}
