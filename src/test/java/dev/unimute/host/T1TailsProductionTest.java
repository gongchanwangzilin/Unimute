package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.SourceJar;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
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
 * 第十二轮审查提的六条尾巴，每一条都在<b>生产入口</b>上验证：断言 stdout 的 {@code refusal} 行与拒绝码、
 * 退出码、理由里不含异常类名且不超过 {@link LoadRefusal#MAX_DETAIL_CHARS}。
 *
 * <p>审查员的判据是「制品级拒绝必须走生产入口」，所以在 {@code SourceJar} 层断言
 * {@code Outcome.Refused} 不算数：这里全部直接调 {@link LoaderMain#run(String[], PrintStream, PrintStream)}，
 * 看进程级的三样东西——退出码、stdout 的判决行、理由本身。用例按尾巴编号分组：
 *
 * <ul>
 *   <li>b1/b2/b2b/b6：制品配额与路径卫生的拒绝必须打印 {@code REFUSED + refusal + tally}，不是裸异常；</li>
 *   <li>b3：合规的 1 MiB 描述文本必须 PASS（压缩比判定的 8 MiB 地板）；</li>
 *   <li>b5：顶层 JSON 是数组时必须给形态码「根必须是对象」，不是「缺少 schemaVersion」；</li>
 *   <li>a2/a2b：{@code injectors.defaultRequire} 在 Fabric 与 NeoForge 两条路上都要真承载；</li>
 *   <li>a3：{@code verbose} 进 ignoredKeys，EXIT=0；</li>
 *   <li>b7a/b7b：理由不含异常类名，超长理由截断并标注截去的字节数。</li>
 * </ul>
 */
class T1TailsProductionTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String MIXIN_CONFIG_ENTRY = "probe.mixins.json";
    private static final String NEO_MOD_CLASS = "com.example.neoforge.NeoExampleMod";
    private static final int MEBI = 1024 * 1024;

    /** b3：1 MiB 的描述文本（重复字符）压缩比远超 200，但在地板之下，必须 PASS 而不是被判成炸弹。 */
    @Test
    void paddedOneMebibyteDescriptionPasses(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = fabricEntries("""
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"]
                }
                """);
        entries.put("assets/probe/description.txt", "A".repeat(MEBI).getBytes(StandardCharsets.UTF_8));
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "padded-1mib.jar", entries);

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), () -> "1 MiB 描述文本不是炸弹: " + captured.out());
        assertFalse(captured.out().contains("REFUSED"), captured.out());
    }

    /**
     * b1：单条目超过**当前**单条目上限（32 MiB）——拒绝必须由生产入口打印，而不是 {@code ArtifactRefusal} 裸异常。
     * 配额上限是本加载器的策略值，因此归 {@code LOADER_DEFECT} 桶。
     */
    @Test
    void oversizedEntryIsRefusedThroughTheProductionEntry(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = writeJar(directory.resolve("mods"), "oversize.jar", zip -> {
            writeFabricMetadata(zip, minimalMixinConfig());
            zip.putNextEntry(new ZipEntry("assets/huge.bin"));
            Random random = new Random(20261129L);
            byte[] block = new byte[64 * 1024];
            long remaining = 40L * MEBI;
            while (remaining > 0) {
                random.nextBytes(block);
                int count = (int) Math.min(block.length, remaining);
                zip.write(block, 0, count);
                remaining -= count;
            }
            zip.closeEntry();
        });

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertRefusal(captured, "ARTIFACT_ENTRY_TOO_LARGE");
        // 逐字段核对，不用整串相等：真实行的桶比这条用例写的时候多了两栏（LOADER_SELF_DEFECT、MOD_CONFLICT），
        // 整串相等会把「多了一个桶」报成「这条拒绝归错桶」。要钉的是**每一个桶各是几**，不是字符串长什么样。
        assertTallyField(captured.out(), "CAPABILITY_GAP", 0);
        assertTallyField(captured.out(), "LOADER_SELF_DEFECT", 0);
        assertTallyField(captured.out(), "LOADER_DEFECT", 1);
        assertTallyField(captured.out(), "MOD_DEFECT", 0);
        assertTallyField(captured.out(), "MOD_CONFLICT", 0);
        assertTallyField(captured.out(), "total", 1);
    }

    /** b2：条目路径逃逸制品根目录。 */
    @Test
    void escapingEntryPathIsRefusedThroughTheProductionEntry(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = writeJar(directory.resolve("mods"), "escape.jar", zip -> {
            writeFabricMetadata(zip, minimalMixinConfig());
            zip.putNextEntry(new ZipEntry("../outside/Evil.class"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
        });

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertRefusal(captured, "ARTIFACT_ENTRY_PATH_ESCAPES");
    }

    /** b2b：12 MiB 的零字节条目——压缩比在地板之上，必须拒绝。 */
    @Test
    void compressionBombIsRefusedThroughTheProductionEntry(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = writeJar(directory.resolve("mods"), "bomb.jar", zip -> {
            writeFabricMetadata(zip, minimalMixinConfig());
            zip.putNextEntry(new ZipEntry("assets/zeros.bin"));
            byte[] zeros = new byte[MEBI];
            for (int index = 0; index < 12; index++) {
                zip.write(zeros);
            }
            zip.closeEntry();
        });

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertRefusal(captured, "ARTIFACT_COMPRESSION_RATIO_EXCEEDED");
    }

    /** b6：中央目录条目数超过**当前**上限 40000——超过的是本加载器限额，归加载器缺陷，码是专用条目数码。 */
    @Test
    void archiveWithTooManyEntriesIsRefusedThroughTheProductionEntry(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = writeJar(directory.resolve("mods"), "many-entries.jar", zip -> {
            writeFabricMetadata(zip, minimalMixinConfig());
            for (int index = 0; index < SourceJar.MAX_ENTRY_COUNT + 1; index++) {
                zip.putNextEntry(new ZipEntry("entries/" + index + ".txt"));
                zip.closeEntry();
            }
        });

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertRefusal(captured, "ARTIFACT_ENTRY_COUNT_EXCEEDED");
    }

    /** b5：{@code fabric.mod.json} 的根是数组——形态码，不是「缺少 schemaVersion」。 */
    @Test
    void metadataRootThatIsAnArrayIsRefusedWithTheShapeCode(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", "[\"schemaVersion\", 1]".getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CONFIG_ENTRY, minimalMixinConfig().getBytes(StandardCharsets.UTF_8));
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "root-array.jar", entries);

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertRefusal(captured, "MOD_METADATA_ROOT_NOT_OBJECT");
        assertTrue(refusalLine(captured).contains("根必须是对象"), refusalLine(captured));
        assertFalse(refusalLine(captured).contains("缺少"),
                "形态错误不能被说成缺字段: " + refusalLine(captured));
    }

    /** a3：{@code verbose} 只影响 Mixin 自己的调试输出，进 ignoredKeys，不拒绝。 */
    @Test
    void verboseMixinConfigKeyIsIgnoredInsteadOfRefused(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = fabricEntries("""
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "verbose": true
                }
                """);
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "verbose.jar", entries);

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), () -> "verbose 不得拒绝加载: " + captured.out());
        assertFalse(captured.out().contains("REFUSED"), captured.out());
    }

    /** a2：Fabric 路径上 {@code required} 与 {@code injectors.defaultRequire} 同时在场，两者都要被读。 */
    @Test
    void fabricDefaultRequireIsCarriedBesideAnExplicitRequired(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = fabricEntries("""
                {
                  "required": true,
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "injectors": {"defaultRequire": 1}
                }
                """);
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "fabric-default-require.jar", entries);

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(),
                () -> "required 在场时 defaultRequire 也必须被承载: " + captured.out());
    }

    /** a2b：NeoForge 路径同样的承载，不能只有 Fabric 一侧读到 defaultRequire。 */
    @Test
    void neoForgeDefaultRequireIsCarriedBesideAnExplicitRequired(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "required": true,
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "injectors": {"defaultRequire": 1}
                        }
                        """)
                .modClass(NEO_MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(),
                () -> "NeoForge 路径也必须承载 defaultRequire: " + captured.out());
    }

    /**
     * a2 的值证明：{@code defaultRequire: 0} 单独在场时，**目标存在、注入点零匹配**必须被跳过而不是拒绝。
     *
     * <p>夹具必须让「目标存在」成立，否则这条用例测的不是它自己那个分支：宿主里有
     * {@code MinecraftClient}（类与 {@code tick()V} 都在），而混合类指向的调用点
     * {@code MinecraftClient#render()V} 在那个方法体里一处都没有——零匹配。用空宿主时，跳过原因是
     * 「目标类整个不在」，那是另一条判据（{@code required} 的缺席语义），与 {@code defaultRequire=0}
     * 的零匹配宽容毫无关系。<b>一条测不到自己那个分支的用例，等于这个位置一直没有检查。</b>
     */
    @Test
    void defaultRequireZeroAloneLetsAMissingTargetBeSkipped(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = fabricEntries("""
                {
                  "package": "com.example.mixin",
                  "mixins": ["AbsentCallMixin"],
                  "injectors": {"defaultRequire": 0}
                }
                """);
        // 换掉那个 @Overwrite 的样本：@Overwrite 没有「零匹配」这一档，它要的就是目标方法本身。
        entries.remove("com/example/mixin/ExampleMixin.class");
        entries.put("com/example/mixin/AbsentCallMixin.class",
                ModJarBuilder.classBytes("com.example.mixin.AbsentCallMixin"));
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "default-require-zero.jar", entries);

        // 必须带 `--run`：`skipped.injectionPoint=` 是在 InjectionWiring.apply 之后才印的，
        // 不带 `--run` 时注入阶段整段不跑，那一行永远不会出现（原夹具就是这样量的空气）。
        // 依据（L5b 贴的 LoaderMain:697-707 与 :1295）：`--run` 只跑注入 + 装配 + 入口点，
        // 全路径没有 Main.main / GLFW / Display，CI corpus smoke 与已冻结的 HostNamespaceOwnershipTest 都用它。
        Captured captured = runLoaderMain("--run", host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(),
                () -> "defaultRequire=0 时零匹配必须放行: " + captured.out());
        assertTrue(captured.out().contains("skipped.injectionPoint=1"),
                "注入点级跳过数走自己的键: " + captured.out());
        assertTrue(captured.out().contains("skipped.plan=0"),
                "这条声明没有被计划跳过，两个作用域的数各记各的，不许合起来报: " + captured.out());
    }

    /**
     * a2：{@code injectors.defaultRequire: 2} 是**计数要求**——只落到 1 处就在注入台账上落 {@code REFUSED}。
     *
     * <p>夹具必须是**有注入点的**混合类：{@code ExampleMixin} 是 {@code @Overwrite}，它没有「匹配到几处」
     * 这一档，配置里写 {@code defaultRequire} 多少都看不出差别（本用例改成 {@code @Inject(at = RETURN)}，
     * 目标方法里恰好一处 {@code RETURN}）。旧夹具量的是空气——那正是这条用例此前只能报「能力缺口被拒」的原因。
     *
     * <p>旧口径（「IR 还没有 {@code requiredCount} 槽位，所以转换期按能力缺口拒」）已经过期：槽位与
     * {@code InjectionEngine.apply(..., requiredCount)} 都已就位，{@code InjectionWiring} 把每份配置自己的
     * {@code requiredCount} 作为下界递进引擎。本条钉的是**这一份配置的数从真实 mixin 配置一路走到引擎**，
     * 证据取台账行本身（{@code code=} + {@code site=1/2}）。
     */
    @Test
    void defaultRequireCountAboveOneIsRefusedWhenTheMatchCountFallsShort(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = fabricEntries("""
                {
                  "required": true,
                  "package": "com.example.mixin",
                  "mixins": ["OneMatchMixin"],
                  "injectors": {"defaultRequire": 2}
                }
                """);
        entries.remove("com/example/mixin/ExampleMixin.class");
        entries.put("com/example/mixin/OneMatchMixin.class", oneMatchMixin());
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "default-require-two.jar", entries);

        // `--run`：计数判定发生在注入阶段，不带它连注入都不跑，台账行不会出现。
        Captured captured = runLoaderMain("--run", host.toString(), mod.toString());

        String line = injectionLine(captured, "MIXIN_REQUIRE_COUNT_UNMET");
        assertFalse(line.isEmpty(),
                "defaultRequire=2 只落到 1 处，台账里必须有这枚码（本条钉的是配置级下界真的进了引擎）: "
                        + captured.out());
        assertTrue(line.contains("REFUSED"), "计数不足是硬失败，不许记成 SKIPPED/LOCATED: " + line);
        assertTrue(line.contains("site=1/2"),
                "落在几处/要求几处必须印在这一行上（只写「数量不符」等于没说差多少）: " + line);
        assertNotEquals(LoaderMain.EXIT_ERROR, captured.exitCode(),
                "计数不符不是加载器崩溃: " + captured.err());
    }

    /**
     * 半截 ZIP（头部是容器、中央目录不可解析）是可判定的形态：走 {@code MOD_ARCHIVE_UNREADABLE} 的正常拒绝，
     * 退出码 {@code EXIT_REFUSED}，并且进分桶统计。exit 3 只留给真正的未捕获内部错误。
     */
    @Test
    void unreadableZipContainerIsRefusedWithTheUnreadableCode(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path broken = directory.resolve("mods/broken-zip.jar");
        Files.createDirectories(broken.getParent());
        byte[] header = {0x50, 0x4B, 0x03, 0x04};
        byte[] garbage = new byte[2048];
        new Random(20261130L).nextBytes(garbage);
        byte[] raw = new byte[header.length + garbage.length];
        System.arraycopy(header, 0, raw, 0, header.length);
        System.arraycopy(garbage, 0, raw, header.length, garbage.length);
        Files.write(broken, raw);

        Captured captured = runLoaderMain(host.toString(), broken.toString());

        assertRefusal(captured, dev.unimute.failure.Refusals.MOD_ARCHIVE_UNREADABLE);
        assertTrue(refusalLine(captured).contains("ZIP 结构损坏"), refusalLine(captured));
    }

    /** b7b：超长理由必须截断并标注截去的字节数，单条 detail 不超过上限。 */
    @Test
    void overlongRefusalDetailIsTruncatedWithTheByteCount(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        String escapingName = "../" + "x".repeat(3000) + "/evil.txt";
        Path mod = writeJar(directory.resolve("mods"), "long-name.jar", zip -> {
            writeFabricMetadata(zip, minimalMixinConfig());
            zip.putNextEntry(new ZipEntry(escapingName));
            zip.write(new byte[] {1});
            zip.closeEntry();
        });

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertRefusal(captured, "ARTIFACT_ENTRY_PATH_ESCAPES");
        String detail = detailOf(refusalLine(captured));
        assertTrue(detail.length() <= LoadRefusal.MAX_DETAIL_CHARS,
                () -> "单条 detail 必须在 " + LoadRefusal.MAX_DETAIL_CHARS + " 字符内，实际 " + detail.length());
        assertTrue(detail.contains("已截断"), detail);
        assertTrue(detail.contains("字节"), "截断必须标注截去的字节数: " + detail);
    }

    /**
     * b7a：理由里不许出现异常类名。带截断描述符的选择器 {@code "tick("} 会让预检里的描述符解析抛
     * 运行时异常，调用点会把类名拼进理由——规范化后只留「运行时异常（类名已省略）」。
     */
    @Test
    void malformedSelectorRefusalCarriesNoExceptionClassName(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "probe",
                  "version": "1.0.0",
                  "mixins": ["probe.mixins.json"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CONFIG_ENTRY, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["TruncatedSelectorMixin"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mixin/TruncatedSelectorMixin.class", truncatedSelectorMixin());
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "truncated-selector.jar", entries);

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertTrue(captured.out().contains("REFUSED"), captured.out());
        assertEquals(LoaderMain.EXIT_REFUSED, captured.exitCode(), captured.err());
        String detail = detailOf(refusalLine(captured));
        assertFalse(detail.contains("Exception"), "拒绝理由不许出现异常类名: " + detail);
        assertFalse(detail.contains("Error"), "拒绝理由不许出现异常类名: " + detail);
    }

    // ---------------------------------------------------------------- 样本与断言

    /**
     * 进程级判决：走 {@link LoaderMain#execute}，未捕获异常在这里被折成 {@link LoaderMain#EXIT_ERROR}。
     * {@link LoaderMain#run} 会把异常抛出来（测试要能断言异常本身），所以崩溃档必须用这个入口。
     */
    private static Captured runProcess(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.execute(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        }
    }

    /** 生产入口的一次判决调用：判决只从 {@link LoaderMain#run} 的返回值与 stdout 读出。 */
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

    /** 拒绝判决的三件套：退出码 1、stdout 有 REFUSED 与具体码、理由规范化。 */
    private static void assertRefusal(Captured captured, String code) {
        assertEquals(LoaderMain.EXIT_REFUSED, captured.exitCode(), captured.err());
        assertTrue(captured.out().contains("REFUSED"), captured.out());
        assertTrue(refusalLine(captured).contains(code), captured.out());
        assertTrue(captured.out().contains("tally "), "拒绝必须带分桶计数行: " + captured.out());
        String detail = detailOf(refusalLine(captured));
        assertFalse(detail.contains("Exception"), "拒绝理由不许出现异常类名: " + detail);
        assertTrue(detail.length() <= LoadRefusal.MAX_DETAIL_CHARS,
                () -> "单条 detail 超过上限: " + detail.length());
    }

    private static String refusalLine(Captured captured) {
        for (String line : captured.out().split("\\R")) {
            if (line.startsWith("refusal ")) {
                return line;
            }
        }
        return "";
    }

    /** 注入台账里带指定码的那一行（台账行以 {@code injection } 开头，与拒绝对外的一行是两个位置）。 */
    private static String injectionLine(Captured captured, String code) {
        for (String line : captured.out().split("\\R")) {
            if (line.startsWith("injection ") && line.contains(code)) {
                return line;
            }
        }
        return "";
    }

    private static String detailOf(String refusalLine) {
        int marker = refusalLine.indexOf(" detail=");
        return marker < 0 ? "" : refusalLine.substring(marker + " detail=".length());
    }

    /** {@code tally} 行原文（没有就空串）：分桶断言一律以它为准，不在整份 stdout 里做子串匹配。 */
    private static String tallyLine(String out) {
        for (String line : out.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("tally ")) {
                return trimmed;
            }
        }
        return "";
    }

    /**
     * 逐字段核对一个桶。
     *
     * <p>为什么不用整串相等：这条拒绝行的桶数会随报表增长（{@code LOADER_SELF_DEFECT}、{@code MOD_CONFLICT}
     * 都是后加的），整串相等会把「多了一个桶」报成「归错桶」，读的人得先去数一遍才知道坏在哪一栏。
     * 钉住每一个桶各是几，新增一栏不会让这条用例假红，也不会让它放过真正的错桶。
     */
    private static void assertTallyField(String out, String field, int expected) {
        String tally = tallyLine(out);
        assertFalse(tally.isEmpty(), "拒绝必须带分桶计数行: " + out);
        assertTrue(tally.contains(" " + field + "=" + expected),
                "tally 的 " + field + " 应为 " + expected + "，实际是: " + tally);
    }

    private static String minimalMixinConfig() {
        return """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"]
                }
                """;
    }

    /** 最小 Fabric 制品条目：元数据 + 指定 Mixin 配置 + 真实编译产物。 */
    private static Map<String, byte[]> fabricEntries(String mixinConfig) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "probe",
                  "version": "1.0.0",
                  "mixins": ["probe.mixins.json"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CONFIG_ENTRY, mixinConfig.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mixin/ExampleMixin.class", ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"));
        return entries;
    }

    private static void writeFabricMetadata(ZipOutputStream zip, String mixinConfig) throws IOException {
        for (Map.Entry<String, byte[]> entry : fabricEntries(mixinConfig).entrySet()) {
            zip.putNextEntry(new ZipEntry(entry.getKey()));
            zip.write(entry.getValue());
            zip.closeEntry();
        }
    }

    private interface EntryWriter {
        void write(ZipOutputStream zip) throws IOException;
    }

    private static Path writeJar(Path directory, String fileName, EntryWriter writer) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve(fileName);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar), StandardCharsets.UTF_8)) {
            writer.write(zip);
        }
        return jar;
    }

    /** 宿主桩：只有 {@code MinecraftClient#tick()V}，与真实制品用例同一构造。 */
    private static Path hostJar(Path directory) throws IOException {
        Files.createDirectories(directory);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    /** {@code @Mixin(MinecraftClient.class)} + {@code @Inject(method = "tick(")}：描述符被截断的选择器。 */
    private static byte[] truncatedSelectorMixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                "com/example/mixin/TruncatedSelectorMixin",
                null,
                "java/lang/Object",
                null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType("net/minecraft/client/MinecraftClient"));
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        AnnotationVisitor inject =
                body.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        inject.visit("method", "tick(");
        inject.visitEnd();
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * {@code @Mixin(MinecraftClient.class)} + {@code @Inject(method = "tick()V", at = @At("RETURN"))}：
     * 目标方法体里恰好一处 {@code RETURN}，所以这个注入点只能落 1 处——配置的 {@code defaultRequire: 2}
     * 在它身上是可判定的落差（{@code site=1/2}），而不是「没有注入点所以怎么写都一样」。
     */
    private static byte[] oneMatchMixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                "com/example/mixin/OneMatchMixin",
                null,
                "java/lang/Object",
                null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType("net/minecraft/client/MinecraftClient"));
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onReturn", "()V", null, null);
        AnnotationVisitor inject =
                body.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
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
}
