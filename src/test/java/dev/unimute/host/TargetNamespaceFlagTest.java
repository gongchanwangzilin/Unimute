package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostMemberProjection;
import dev.unimute.preflight.host.HostNameMappings;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code --target-namespace} 这一族的判据：目标空间从表头读得出来就放行，读不出来就带码拒绝，
 * 默认值不改动既有的那条路。
 *
 * <p>为什么这三档必须同时钉：只钉「注册了开关」等于没验——开关能被解析、却把 {@code bogus} 当原名
 * 一路跑完，症状是「这个类不存在」全部算在模组头上。只钉拒绝、不钉默认值，则是把
 * 「宿主自己的空间也被要求投影」这种改动静默带进每一次启动。
 *
 * <p>第四个用例是「两入口同输入同结论」：{@code --mojmap <ProGuard 文本>} 与
 * {@code --target-namespace mojmap}（同一份 Tiny v2 的 mojmap 列）必须对同一个类名给出同一个答案。
 * 两个入口并存时，测试若不比它们，两个入口迟早各答一套。
 */
class TargetNamespaceFlagTest {

    private static final String HOST_CLASS = "net/minecraft/client/MinecraftClient";
    private static final String INTERMEDIARY_CLASS = "net/minecraft/client/class_310";
    /** 混淆名：三列表的第一列就是它，与 ProGuard 文本里的 {@code -> acs:} 是同一个名字。 */
    private static final String OBF_CLASS = "acs";

    /** 默认值：目标空间就是宿主自己的 intermediary，于是没有成员投影，行为与这个开关出现之前一致。 */
    @Test
    void theDefaultTargetNamespaceIsTheHostsOwnAndInstallsNoProjection(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory);
        Path tiny = tiny(directory, "two.tiny", twoColumnTable());

        Captured captured = capture(LoaderMain.MAPPINGS_FLAG, tiny.toString(), host.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertEquals("", captured.err(), "默认值走过的这条路不许往 stderr 写东西");
        assertTrue(
                captured.out().contains("host-index target-namespace intermediary namespaces=official,intermediary"),
                "目标空间与表头必须由这一行自证，否则「我们按哪个空间跑的」在日志里一个字都没有: " + captured.out());
        assertTrue(captured.out().contains("pairs=2"),
                "两列表两两建对：有序对共 2 对，写死成 1 就会少建反向那条: " + captured.out());
        assertTrue(captured.out().contains("target-projection present=false"),
                "模组写的名字就是宿主自己的空间时不许硬造一张投影（那是假的「已投影」证据）: " + captured.out());
    }

    /** 目标空间取表里的另一列：成员投影从同一份表的两列建起，不需要 ProGuard 文本。 */
    @Test
    void aTargetNamespaceFromTheTableColumnInstallsTheProjection(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path tiny = tiny(directory, "three.tiny", threeColumnTable());

        Captured captured = capture(
                LoaderMain.MAPPINGS_FLAG, tiny.toString(),
                LoaderMain.TARGET_NAMESPACE_FLAG, HostMemberProjection.MOJMAP,
                host.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertTrue(
                captured.out().contains("host-index target-namespace mojmap namespaces=official,mojmap,intermediary"),
                "表头里有几列、目标取哪一列，都要在自证行里: " + captured.out());
        assertTrue(captured.out().contains("pairs=6"),
                "三列表两两建对是 6 对：只建「与宿主那一列」的对，等于把另两列之间的投影丢掉: " + captured.out());
        assertTrue(captured.out().contains("target-projection present=true"),
                "目标空间不是宿主自己的空间时，投影必须真的装上: " + captured.out());
        assertTrue(captured.out().contains("source=host-index target-namespace=mojmap"),
                "自证行要说清这次投影的目标空间是哪一个: " + captured.out());
    }

    /**
     * 表头里没有这个命名空间：按参数错（2）停，并带码 {@code NAMESPACE_UNKNOWN}。
     *
     * <p>不许退回原名：退回原名会让每一次「这个类不存在」都指向模组，而我们其实没在读它写的那一列。
     */
    @Test
    void anUnknownTargetNamespaceIsRefusedWithTheCode(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path tiny = tiny(directory, "two.tiny", twoColumnTable());

        Captured captured = capture(
                LoaderMain.MAPPINGS_FLAG, tiny.toString(),
                LoaderMain.TARGET_NAMESPACE_FLAG, "bogus",
                host.toString());

        assertEquals(LoaderMain.EXIT_USAGE, captured.exitCode(),
                "表头里没有这个空间是参数错，不是加载失败也不是崩溃: " + captured.out() + captured.err());
        assertTrue(captured.err().contains("NAMESPACE_UNKNOWN"),
                "拒绝必须带码，外部脚本只能按码聚合: " + captured.err());
        assertTrue(captured.err().contains("bogus"), "拒绝理由必须点名缺的是哪个空间: " + captured.err());
        assertTrue(captured.err().contains("official,intermediary"),
                "拒绝理由必须把表里实际有哪些列原样列出，否则复核的人要自己重读表头: " + captured.err());
        assertFalse(captured.out().contains("PASS"), "被拒时不许已经跑过一轮加载: " + captured.out());
    }

    /** {@code --mojmap} 内含目标空间 mojmap：与显式指定别的空间互相矛盾，不许挑一个静默用掉。 */
    @Test
    void mojmapEntryConflictsWithADifferentExplicitTargetNamespace(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path tiny = tiny(directory, "two.tiny", twoColumnTable());
        Path proguard = directory.resolve("client.txt");
        Files.writeString(proguard, "net.minecraft.client.MinecraftClient -> acs:\n", StandardCharsets.UTF_8);

        Captured captured = capture(
                LoaderMain.MAPPINGS_FLAG, tiny.toString(),
                LoaderMain.MOJMAP_FLAG, proguard.toString(),
                LoaderMain.TARGET_NAMESPACE_FLAG, HostMemberProjection.INTERMEDIARY,
                host.toString());

        assertEquals(LoaderMain.EXIT_USAGE, captured.exitCode(), captured.out() + captured.err());
        assertTrue(captured.err().contains(LoaderMain.MOJMAP_FLAG)
                        && captured.err().contains(LoaderMain.TARGET_NAMESPACE_FLAG),
                "冲突行必须同时点名两个入口，读者才知道该删哪一个: " + captured.err());
    }

    /**
     * 两入口同输入同结论：ProGuard 文本 + intermediary 表 与 Tiny 表的 mojmap／intermediary 两列，
     * 对同一个类名与同一条成员都要给出同一个答案。
     *
     * <p>不比这一对，两个入口会各自演进：一个改好了、另一个还在旧形态上，而两条都在测试里绿着。
     */
    @Test
    void theProguardEntryAndTheTinyColumnEntryAgree(@TempDir Path directory) throws IOException {
        Path tiny = tiny(directory, "three.tiny", threeColumnTable());
        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                HOST_CLASS + " -> acs:\n"
                        + "    void tick() -> a\n",
                StandardCharsets.UTF_8);

        HostMemberProjection viaProguard = HostMemberProjection.join(
                HostNameMappings.fromProguardText(HostMemberProjection.MOJMAP, proguard),
                HostNameMappings.fromTinyV2(HostMemberProjection.INTERMEDIARY, tiny));
        HostMemberProjection viaTinyColumn = HostMemberProjection.join(
                HostNameMappings.fromTinyV2(HostMemberProjection.MOJMAP, tiny),
                HostNameMappings.fromTinyV2(HostMemberProjection.INTERMEDIARY, tiny));

        assertEquals(
                viaProguard.projectClass(HostMemberProjection.MOJMAP, HOST_CLASS),
                viaTinyColumn.projectClass(HostMemberProjection.MOJMAP, HOST_CLASS),
                "同一个类名两条入口必须投影到同一个 intermediary 名");
        assertEquals(
                INTERMEDIARY_CLASS,
                viaTinyColumn.projectClass(HostMemberProjection.MOJMAP, HOST_CLASS),
                "投影结果要等于表里那一格，而不是「两个入口一起错」");
        assertEquals(
                viaProguard.mojmapToIntermediaryCount(),
                viaTinyColumn.mojmapToIntermediaryCount(),
                "成员条数也一样：一条入口多认出几条成员，另一条就是漏的");
        assertEquals(
                viaProguard.unjoinedCount(),
                viaTinyColumn.unjoinedCount(),
                "没联上的成员数必须相等——不等说明有一侧在读不同的键");
        assertEquals(1, viaTinyColumn.mojmapToIntermediaryCount(), "夹具里就一条成员，联上一条才对");
    }

    // ------------------------------------------------------------ 夹具

    private static String twoColumnTable() {
        return "tiny\t2\t0\tofficial\tintermediary\n" + "c\t" + HOST_CLASS + "\t" + INTERMEDIARY_CLASS + "\n";
    }

    /** 三列：official（混淆名）／mojmap（官方名）／intermediary（运行期名），成员行只有一条方法。 */
    private static String threeColumnTable() {
        return "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                + "c\t" + OBF_CLASS + "\t" + HOST_CLASS + "\t" + INTERMEDIARY_CLASS + "\n"
                + "\tm\t()V\ta\ttick\tmethod_1551\n";
    }

    private static Path tiny(Path directory, String fileName, String content) throws IOException {
        Files.createDirectories(directory);
        Path table = directory.resolve(fileName);
        Files.writeString(table, content, StandardCharsets.UTF_8);
        return table;
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_CLASS + ".class", ModJarBuilder.classBytes(HOST_CLASS));
        return ModJarBuilder.write(directory.resolve("host"), "host.jar", entries);
    }

    private static Captured capture(String... args) throws IOException {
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
