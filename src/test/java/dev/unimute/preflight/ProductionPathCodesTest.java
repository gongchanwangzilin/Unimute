package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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
 * 两个插槽解析码在生产入口 {@link LoaderPipeline#loadAgainstHostJar} 上的可达性。
 *
 * <p>此前两个码只在注册表的直接调用上被测过；本类判定它们能否从"真实制品"一路走到拒绝记录，
 * 结论写进 {@code docs/refusal-tally-rules.md} 的「生产可达性」一节。制品用 ASM 现场合成：
 * {@code @Mixin}/{@code @Inject} 以真实注解字节码出现，{@code @Inject.method} 选择器原样写进注解，
 * 与真实模组制品里转换器读到的是同一形态（差别只在于真实 {@code @Inject} 还带 {@code at}，
 * 而转换器当前不读 {@code at}，见该文档的能力边界一节）。
 */
class ProductionPathCodesTest {

    private static final String HOST_CLASS = "net.minecraft.client.MinecraftClient";
    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String MIXIN_CLASS = "com.example.production.ProductionMixin";
    private static final String MIXIN_PACKAGE = "com.example.production";
    private static final String MIXIN_SIMPLE = "ProductionMixin";
    private static final String MIXIN_CONFIG = "productionmod.mixins.json";

    /**
     * 构造器选择器：转换阶段接受（含括号即视为完整选择器），预检给出范围限制码，且**落在能力缺口桶**。
     *
     * <p>归桶不是「现在代码这么写」，而是上游事实的推论：{@code @Inject(method = "<init>")} 是构造器注入的
     * 主流写法（{@code @At("TAIL")} 打在构造器尾部是最常见的一处），所以我们不做它属于<b>我方债务</b>。
     * 一条我方债落进 {@code MOD_DEFECT}，读报表的人会以为模组写错了——那是本仓库记过多次的最坏误判方向。
     */
    @Test
    void constructorSelectorReachesScopeUnsupportedThroughThePipeline(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = singleRefusal(directory, "<init>()V");

        assertEquals("MIXIN_TARGET_SCOPE_UNSUPPORTED", refusal.code(), "缺口码本身必须原样出来，不许折成聚合码");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "我方的债记加载器缺陷");
        assertTrue(refusal.detail().contains("构造函数"), "detail 必须写明成员角色");
        assertTrue(refusal.detail().contains("<init>()V"), "detail 必须写出被拒绝的选择器");
        assertTrue(refusal.detail().contains(MIXIN_CLASS), "detail 必须写出声明位置");
    }

    @Test
    void staticInitializerSelectorReachesScopeUnsupportedThroughThePipeline(@TempDir Path directory)
            throws IOException {
        LoadRefusal refusal = singleRefusal(directory, "<clinit>()V");

        assertEquals("MIXIN_TARGET_SCOPE_UNSUPPORTED", refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("静态初始化器"), "detail 必须写明成员角色");
    }

    /**
     * 派生统计口径按<b>归因</b>分桶，而不是按「required=true」一个条件折成一桶：
     *
     * <ul>
     *   <li>初始化器目标：上游支持而我们不做 → {@link RefusalTally.Bucket#CAPABILITY_GAP}（我方债）；</li>
     *   <li>选择器文本不成形（{@code (I)V} 没有方法名）：模组写坏了 → {@link RefusalTally.Bucket#MOD_DEFECT}。</li>
     * </ul>
     *
     * <p>这条用例原先对两者都断言 {@code MOD_DEFECT}，即把我方的债算成模组的错。它成立于
     * 「所有 required 失败都是同一个聚合码」的那一版；内层码分桶（{@code 10add6da}）之后，
     * {{@code MIXIN_TARGET_MEMBER_MALFORMED}} 也被移出缺口表，两类就分开了。
     */
    @Test
    void productionRefusalsAreBucketedByAttributionNotByRequirement(@TempDir Path directory) throws IOException {
        for (String selector : List.of("<init>()V", "<clinit>()V")) {
            RefusalTally tally = refused(directory, selector).tally();

            assertEquals(1, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), selector);
            assertEquals(0, tally.count(RefusalTally.Bucket.MOD_DEFECT), selector);
            assertEquals(1, tally.total(), selector);
        }
        // (I)V 这类「没方法名」的文本按判据该记模组的事，但它与 L2 借用的 named-without-refmap
        // 共用一个码（convert/GapLedger:193），所以眼下仍落能力缺口桶。这条断言的形状跟着码走，
        // 等 L2 把那处映射改到 MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN、MALFORMED 移出缺口表，
        // 这里才改成 MOD_DEFECT——先改断言会让「我们的债」在报表上变成「模组写错」。
        RefusalTally malformed = refused(directory, "(I)V").tally();
        assertEquals(1, malformed.count(RefusalTally.Bucket.CAPABILITY_GAP), "(I)V 眼下仍走缺口桶，理由见上");
        assertEquals(0, malformed.count(RefusalTally.Bucket.MOD_DEFECT), "(I)V 眼下仍走缺口桶，理由见上");
        assertEquals(1, malformed.total());
    }

    /**
     * 分层拦截的可执行证据：选择器<b>缺少方法描述符括号</b>时，{@code MixinClassReader} 先在转换阶段
     * 把它记成未映射声明，生产路径给出 {@code UNMAPPED_DECLARATIONS} 而不是
     * {@code MIXIN_TARGET_MEMBER_MALFORMED}。这条分层不是缺陷，是"要么完整要么拒绝"的既定顺序；
     * 本用例锁住它，防止将来有人为了让 MALFORMED 可达而放宽转换阶段的校验。
     */
    @Test
    void selectorWithoutParenthesisIsInterceptedBeforePreflight(@TempDir Path directory) throws IOException {
        LoaderPipeline.Verdict.Refused refused = refused(directory, "tick");

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains("injection-selector-without-descriptor"));
        assertTrue(
                refused.refusals().stream().noneMatch(refusal -> "MIXIN_TARGET_MEMBER_MALFORMED".equals(refusal.code())),
                "无括号选择器在转换阶段就被拦下，不应走到注册表的畸形判定");
    }

    /**
     * 带括号但其余部分畸形的选择器仍然走生产路径并被判为 {@code MIXIN_TARGET_MEMBER_MALFORMED}：
     * 转换阶段的检查只要求"含括号"，因此这些形态能通过转换、由注册表给出具体码。
     */
    @Test
    void malformedSelectorWithParenthesisReachesMalformedThroughThePipeline(@TempDir Path directory)
            throws IOException {
        LoadRefusal missingName = singleRefusal(directory, "(I)V");
        LoadRefusal trailingGarbage = singleRefusal(directory, "tick()Vgarbage");

        assertRequired(missingName, "MIXIN_TARGET_MEMBER_MALFORMED");
        assertTrue(missingName.detail().contains("缺少方法名"), missingName.detail());
        assertRequired(trailingGarbage, "MIXIN_TARGET_MEMBER_MALFORMED");
        assertTrue(trailingGarbage.detail().contains("描述符含多余内容"), trailingGarbage.detail());
    }

    /**
     * 复核项 25：截断到没有返回类型的描述符（{@code "tick("}、{@code "tick(I)"}、{@code "tick()"}）
     * 必须在生产入口上得到 {@code MIXIN_TARGET_MEMBER_MALFORMED} 拒绝记录，而不是让 ASM 的
     * {@link StringIndexOutOfBoundsException} 逃出去。
     *
     * <p>此前本条断言的是「运行时异常从生产入口逃逸」，那是把缺陷写成了期望。判定依据相同：截断的描述符
     * 不构成 name+descriptor，注册表无法在不猜测的前提下解析宿主成员。异常与拒绝码的边界见
     * {@code docs/refusal-tally-rules.md} 的「生产可达性」一节：输入来自制品内容时一律是拒绝记录，
     * 只有环境故障（IO）才允许以异常终止。
     */
    @Test
    void truncatedDescriptorIsRefusedWithMalformedCode(@TempDir Path directory) throws IOException {
        for (String selector : List.of("tick(", "tick(I)", "tick()")) {
            LoadRefusal refusal = singleRefusal(directory, selector);

            assertRequired(refusal, "MIXIN_TARGET_MEMBER_MALFORMED");
            assertTrue(refusal.detail().contains("描述符不合法"), selector + " -> " + refusal.detail());
            assertTrue(refusal.detail().contains(selector), "detail 必须写出被拒绝的选择器: " + refusal.detail());
        }
    }

    private static void assertRequired(LoadRefusal refusal, String specificCode) {
        assertEquals("MIXIN_REQUIRED_TARGET_UNRESOLVED", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains(specificCode), "detail 必须保留具体解析码: " + specificCode);
    }

    private static LoadRefusal singleRefusal(Path directory, String selector) throws IOException {
        List<LoadRefusal> refusals = refused(directory, selector).refusals();
        assertEquals(1, refusals.size(), "单条选择器只应产生一条拒绝记录: " + refusals);
        return refusals.get(0);
    }

    private static LoaderPipeline.Verdict.Refused refused(Path directory, String selector) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = modJar(directory.resolve("mods"), selector);
        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);
        return assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, verdict, "期望被拒绝，实际给出: " + verdict);
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes(HOST_CLASS));
        return writeJar(directory, "host.jar", entries);
    }

    private static Path modJar(Path directory, String selector) throws IOException {
        String metadata = "{\n"
                + "  \"schemaVersion\": 1,\n"
                + "  \"id\": \"productionmod\",\n"
                + "  \"version\": \"1.0.0\",\n"
                + "  \"mixins\": [\"" + MIXIN_CONFIG + "\"]\n"
                + "}\n";
        String mixinConfig = "{\n"
                + "  \"package\": \"" + MIXIN_PACKAGE + "\",\n"
                + "  \"mixins\": [\"" + MIXIN_SIMPLE + "\"]\n"
                + "}\n";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", metadata.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CONFIG, mixinConfig.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CLASS.replace('.', '/') + ".class", mixinClassBytes(selector));
        return writeJar(directory, "productionmod-1.0.0.jar", entries);
    }

    /** 真实注解字节码：{@code @Mixin(MinecraftClient.class)} + {@code @Inject(method = {selector})}。 */
    private static byte[] mixinClassBytes(String selector) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                MIXIN_CLASS.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        mixin.visit("value", Type.getObjectType(HOST_CLASS.replace('.', '/')));
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "onTick", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor selectors = inject.visitArray("method");
        selectors.visit(null, selector);
        selectors.visitEnd();
        inject.visitEnd();
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 条目时间固定，制品字节确定（AGENTS.md 第 6 条：转换输出与输入内容无关的时钟无关）。 */
    private static Path writeJar(Path directory, String fileName, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve(fileName);
        long fixedTime = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(fixedTime);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }
}
