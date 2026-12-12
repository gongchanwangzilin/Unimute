package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @Slice} 的携带与拒绝必须按<b>注解族</b>统一，不许只覆盖被真实语料碰巧用到的那几种。
 *
 * <p>来由：审查员用控制臂证实过两次「我们以为承载了、下游没人看」——先是 {@code @ModifyArg} 的
 * {@code @At("STORE")} 照样 {@code PASS}，修完之后 {@code @Inject} 上的 slice 又既不携带也不拒绝，
 * 被当成「没写 slice」应用到整个方法。真实语料里 17 条带 slice 的目标全是
 * {@code REDIRECT}/{@code MODIFY_ARG}/{@code MODIFY_VARIABLE}，一条 {@code @Inject} 都没有，
 * 所以真实语料的不覆盖本身就是一类风险：<b>判据必须来自夹具的全族覆盖，不是语料的运气。</b>
 *
 * <p>三种结局，按<b>我们怎么处置</b>分，不按它从哪个产出点出来：<b>承载</b>（合法且我们解释的 {@code @At}）、
 * <b>记缺口</b>（端点种类合法、我们没实现——我方债，制品照常转换，只把这一条注入整条丢下）、
 * <b>带码拒绝</b>（端点写法根本不成立——模组写坏了）。不许有第四种「忽略」：
 * 把不解释的 slice 当成「没写 slice」会把注入范围从一段放大到整个方法。
 * {@code @ModifyArgs} 属于 v1 未实现的注解族，整条注解记
 * {@code MIXIN_INJECTOR_UNSUPPORTED} 缺口——仍然是出码的可见态，不是静默。
 *
 * <p><b>为什么第二条用例从「拒绝」翻成「缺口」</b>（冻结文件的改动理由，2026-12-06 主导者裁定）：
 * 契约把这一族拆成了两个码——缺口码 {@code CapabilityGapCodes.Code.MIXIN_SLICE_UNSUPPORTED}
 * （「我们不解释这个端点形态」）与拒绝码 {@code MIXIN_SLICE_MALFORMED}（「模组把 slice 写坏了」）。
 * 拆的理由是处置不同：前者是我们没做到，记债、继续加载、台账里点名；后者谁都读不懂，整件停。
 * {@code @At("STORE")} 属于前者（{@code STORE}/{@code LOAD} 是上游 {@code @ModifyVariable} 的合法简写），
 * 所以这条用例原来钉的「拒绝」正是要退役的那一档：断言从「整件被拒」翻到「转成 IR + 出缺口码 +
 * 这条注入不落地」。判据没放松——它多了两条：转换必须继续，且不解释的端点**不许**退回全方法注入。
 * 端点写法不成立的拒绝那一档由 {@code SliceEndpointDispositionTest} 的三条反例钉住。
 */
class MixinSliceFamilyTest {

    /** 由 {@code SelectorCollector} 读选择器的四类注解：slice 必须承载或拒绝。 */
    @ParameterizedTest
    @ValueSource(strings = {"Inject", "Redirect", "ModifyArg", "ModifyVariable"})
    void legalSliceIsCarriedForEverySelectorDrivenAnnotation(String annotation, @TempDir Path directory)
            throws IOException {
        Path jar = write(directory, annotation, "FIELD");

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        long slices = converted.ir().mixins().stream()
                .flatMap(config -> config.mixins().stream())
                .flatMap(mixin -> mixin.injectionTargets().stream())
                .filter(target -> target.slice() != null)
                .count();
        assertEquals(1, slices, "@" + annotation + " 上的合法 @Slice 必须进 IR，而不是被当成没写");
        // 官方名（mojmap）选择器不再记「形态认不出」：预检的注册表实测能把 MC 类上的官方名解析到
        // 真实声明，照旧记账是把正常模组的落点记成我们的债。所以这条样本现在一条缺口都不该有，
        // 而且承载的证据要落在**新的位置**上——memberNamespace 必须是 MOJMAP，
        // 否则「没缺口」可能只是因为这条注入被整条丢掉了。
        assertEquals(List.of(), converted.gaps(),
                "@" + annotation + " 的官方名选择器已按承载处理，不该再有形态缺口: " + converted.gaps());
        assertEquals(
                dev.unimute.ir.UmIr.MemberNamespace.MOJMAP,
                converted.ir().mixins().get(0).mixins().get(0).injectionTargets().get(0).memberNamespace(),
                "@" + annotation + " 的官方名选择器必须带着 MOJMAP 命名空间进 IR，而不是被当成没写");
    }

    /**
     * 端点种类合法、我们没实现：<b>记缺口 + 继续转换</b>，且这条注入整条不落地。
     *
     * <p>两条断言缺一不可：只要求「出缺口码」会放过「顺手按全方法注入了」的实现（那才是最贵的形态——
     * 玩家少功能变成玩家功能错位）；只要求「这条注入不落地」会放过「静默丢掉、台账里什么都没有」。
     */
    @ParameterizedTest
    @ValueSource(strings = {"Inject", "Redirect", "ModifyArg", "ModifyVariable"})
    void unsupportedSliceAtIsRecordedAsAGapForEverySelectorDrivenAnnotation(
            String annotation, @TempDir Path directory) throws IOException {
        Path jar = write(directory, annotation, "STORE");

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> codes = converted.gaps().stream().map(CapabilityGap::code).toList();
        assertTrue(
                codes.contains("MIXIN_SLICE_UNSUPPORTED"),
                "@" + annotation + " 用了我们不解释的端点种类，必须出缺口码而不是整件拒绝，实际缺口码: " + codes);

        long carried = converted.ir().mixins().stream()
                .flatMap(config -> config.mixins().stream())
                .flatMap(mixin -> mixin.injectionTargets().stream())
                .filter(target -> target.slice() != null)
                .count();
        assertEquals(0, carried, "@" + annotation + " 的不解释端点不许当成「没写 slice」而按全方法注入");

        long targets = converted.ir().mixins().stream()
                .flatMap(config -> config.mixins().stream())
                .flatMap(mixin -> mixin.injectionTargets().stream())
                .count();
        assertEquals(0, targets, "@" + annotation + " 这一条注入必须整条不落地，而不是换个边界落地");

        assertTrue(
                converted.gaps().stream()
                        .anyMatch(gap -> gap.reason().contains("@At(\"STORE\")")),
                "@" + annotation + " 的缺口理由必须点名端点种类，实际: " + converted.gaps());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ModifyArgs"})
    void unimplementedInjectorFamilyIsRecordedAsACodedGap(String annotation, @TempDir Path directory)
            throws IOException {
        Path jar = write(directory, annotation, "STORE");

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> codes = converted.gaps().stream().map(CapabilityGap::code).toList();
        assertTrue(
                codes.contains("MIXIN_INJECTOR_UNSUPPORTED"),
                "@" + annotation + " 整条注解属于 v1 未实现的注入器族，必须出码进台账，实际缺口码: " + codes);
    }

    /**
     * {@code @ModifyConstant} 已经落地，转换期不许再把它记成注入器缺口。
     *
     * <p>它此前是上面那条参数化用例的一支。改判的凭据不是「注入层有同名类」，而是产品入口上的实证：
     * {@code host/ModifyConstantThroughWiringTest} 让 {@code InjectionWiring#apply} 跑一个
     * IR 里一条注入都不携带的 mixin，台账给 {@code APPLIED}，改写后的宿主方法返回值从 {@code 1+41}
     * 变成 {@code 1+82}。既然运行期真改字节，账上再记「没承载」就是同一处注入被记两次，
     * 而那一次重复记账正把这件制品从 PASS 挪进 PARTIAL。
     */
    @Test
    void modifyConstantIsCarriedSoItMustNotBeRecordedAsAnInjectorGap(@TempDir Path directory) throws IOException {
        Path jar = write(directory, "ModifyConstant", "NONE");

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> codes = converted.gaps().stream().map(CapabilityGap::code).toList();
        assertFalse(
                codes.contains("MIXIN_INJECTOR_UNSUPPORTED"),
                "@ModifyConstant 的字节码变换已实现，不许再记注入器缺口（重复记账会让实做通过的制品按我方债计），"
                        + "实际缺口码: " + codes);

        // 「不记缺口」必须与新位置上的承载一起出现：只断言缺口消失，等于允许把这条注入整条丢掉
        // （那种实现同样不会出缺口，玩家却少一个功能）。
        assertEquals(
                List.of(dev.unimute.ir.UmIr.InjectionStrategy.MODIFY_CONSTANT),
                converted.ir().mixins().stream()
                        .flatMap(config -> config.mixins().stream())
                        .flatMap(mixin -> mixin.injectionTargets().stream())
                        .map(dev.unimute.ir.UmIr.InjectionTarget::strategy)
                        .toList(),
                "@ModifyConstant 必须带着 MODIFY_CONSTANT 策略进 IR，而不是被当成「没有这条注入」");
    }

    private static Path write(Path directory, String annotation, String atKind) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "slicemod",
                  "version": "1.0.0",
                  "entrypoints": {"main": ["com.example.SliceMod"]},
                  "mixins": ["slicemod.mixins.json"],
                  "depends": {"minecraft": "1.20.1"}
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("slicemod.mixins.json", """
                {"package": "com.example.mixin", "mixins": ["SliceMixin"]}
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/SliceMod.class", plainClass());
        entries.put(
                "com/example/mixin/SliceMixin.class",
                "NONE".equals(atKind) ? mixinClassWithoutSlice(annotation) : mixinClass(annotation, atKind));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Path jar = directory.resolve(annotation + "-" + atKind + ".jar");
        Files.write(jar, bytes.toByteArray());
        return jar;
    }

    private static byte[] plainClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/SliceMod", null, "java/lang/Object", null);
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

    private static byte[] mixinClass(String annotation, String atKind) {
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
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/" + annotation + ";", true);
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

    /**
     * 一条只写 {@code method}、不写 slice 也不写 {@code @At} 的注入注解。
     *
     * <p>{@code @ModifyConstant} 的注入点固定是 {@code CONSTANT}，上游根本没有 {@code at} 元素；
     * 用带 {@code @At} 的夹具去测它，测到的是「夹具写错了注解形态」，与「这条注解是否被记成缺口」无关。
     */
    private static byte[] mixinClassWithoutSlice(String annotation) {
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
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/" + annotation + ";", true);
        injection.visit("method", "tick()V");
        injection.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
