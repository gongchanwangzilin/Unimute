package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 成员名在两套命名空间之间**双向**投影。
 *
 * <p>实测过的错法（2026-12-05，`MEMBER_NAME_NOT_PROJECTED` 188 条的底）：`fromTinyV2AllPairs` 建成员键时
 * 名字写死成**最后一列**、描述符用第 0 列原文，于是 `mojmap→intermediary` 永远命中 0 条，
 * 而 `intermediary→mojmap` 正常——两个方向一个通一个死，报表上看起来「投影有做」。
 * 模组给的是 mojmap 名，我们查的是死掉的那个方向，于是 159 条「成员不存在」全是我们的债。
 *
 * <p>三条判据缺一不可：**方向**（四个方向全通）、**描述符空间**（键建在源命名空间写法上）、
 * **配对不串**（拿 official 的描述符查 mojmap 空间不许命中，空描述符不是通配）。
 */
class MemberPairProjectionTest {

    @Test
    void twoColumnTableProjectsBothDirectionsWithDescriptors(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews views = HostNameMappings.fromTinyV2AllPairs(twoColumns(directory));

        assertEquals(
                Optional.of("method_17264"),
                views.projectMethod(
                        "mojmap", "intermediary", "net/minecraft/server/level/ChunkMap", "getChunks",
                        "()Ljava/lang/Iterable;"),
                "mojmap→intermediary 必须能投影：这一条此前永远返回空");
        assertEquals(
                Optional.of("method_9"),
                views.projectMethod(
                        "mojmap", "intermediary", "net/minecraft/server/level/ChunkMap", "setLevel",
                        "(Lnet/minecraft/world/level/Level;)V"),
                "带类型参数的描述符也要命中：描述符里的类名按源命名空间换过");
        assertEquals(
                Optional.of("getChunks"),
                views.projectMethod(
                        "intermediary", "mojmap", "net/minecraft/class_3898", "method_17264",
                        "()Ljava/lang/Iterable;"),
                "反方向以前是通的，不许被这次改动弄坏");
        assertEquals(
                Optional.of("setLevel"),
                views.projectMethod(
                        "intermediary", "mojmap", "net/minecraft/class_3898", "method_9",
                        "(Lnet/minecraft/class_1937;)V"),
                "反方向带类型参数：键里存的是 intermediary 那套描述符");
    }

    @Test
    void threeColumnTableProjectsEveryPair(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews views = HostNameMappings.fromTinyV2AllPairs(threeColumns(directory));

        assertEquals(
                Optional.of("method_17264"),
                views.projectMethod("official", "intermediary", "bgs", "getChunks", "()Ljava/lang/Iterable;"),
                "official→intermediary：三列表上任一对都必须能查");
        assertEquals(
                Optional.of("getChunks"),
                views.projectMethod("official", "mojmap", "bgs", "getChunks", "()Ljava/lang/Iterable;"),
                "official→mojmap");
        assertEquals(
                Optional.of("method_17264"),
                views.projectMethod(
                        "mojmap", "intermediary", "net/minecraft/server/level/ChunkMap", "getChunks",
                        "()Ljava/lang/Iterable;"),
                "mojmap→intermediary：以前在这一对上恒空");
        assertEquals(
                Optional.of("net/minecraft/server/level/ChunkMap"),
                views.projectClass("intermediary", "mojmap", "net/minecraft/class_3898"),
                "类级投影在三列表上也照旧");
    }

    @Test
    void descriptorSpaceIsTheSourceNamespaceNotTheFirstColumn(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews views = HostNameMappings.fromTinyV2AllPairs(threeColumns(directory));

        assertEquals(
                Optional.of("method_9"),
                views.projectMethod(
                        "mojmap", "intermediary", "net/minecraft/server/level/ChunkMap", "setLevel",
                        "(Lnet/minecraft/world/level/Level;)V"),
                "查询方给的是 mojmap 描述符，键建在 mojmap 空间上，两边必须对得上");
        assertTrue(
                views.projectMethod(
                                "mojmap", "intermediary", "net/minecraft/server/level/ChunkMap", "setLevel",
                                "(Lcwd;)V")
                        .isEmpty(),
                "拿 official 的描述符去查 mojmap→intermediary 不许命中——那会把「查不到」写成「查到了别的」");
        assertTrue(
                views.projectMethod(
                                "mojmap", "intermediary", "net/minecraft/server/level/ChunkMap", "setLevel", "")
                        .isEmpty(),
                "空描述符不是通配：命不中就是命不中");
    }

    // ---------------------------------------------------------------- fixtures

    /**
     * {@code tiny 2 0 mojmap intermediary}。
     *
     * <p>每个成员行紧跟在**它自己的**类行后面（Tiny v2 就这么分块）；而描述符引用的另一个类可以排在后面——
     * 那正是两趟读取要处理的情形，所以 {@code Level} 的类行故意留在最后。
     */
    private static Path twoColumns(Path directory) throws IOException {
        Path table = directory.resolve("mojmap-intermediary.tiny");
        Files.writeString(
                table,
                String.join(
                                "\n",
                                "tiny\t2\t0\tmojmap\tintermediary",
                                "c\tnet/minecraft/server/level/ChunkMap\tnet/minecraft/class_3898",
                                "\tm\t()Ljava/lang/Iterable;\tgetChunks\tmethod_17264",
                                "\tm\t(Lnet/minecraft/world/level/Level;)V\tsetLevel\tmethod_9",
                                "c\tnet/minecraft/world/level/Level\tnet/minecraft/class_1937")
                        + "\n",
                StandardCharsets.UTF_8);
        return table;
    }

    /** {@code tiny 2 0 official mojmap intermediary}；描述符一律写在 official 那一栏。 */
    private static Path threeColumns(Path directory) throws IOException {
        Path table = directory.resolve("official-mojmap-intermediary.tiny");
        Files.writeString(
                table,
                String.join(
                                "\n",
                                "tiny\t2\t0\tofficial\tmojmap\tintermediary",
                                "c\tbgs\tnet/minecraft/server/level/ChunkMap\tnet/minecraft/class_3898",
                                "\tm\t()Ljava/lang/Iterable;\tgetChunks\tgetChunks\tmethod_17264",
                                "\tm\t(Lcwd;)V\tsetLevel\tsetLevel\tmethod_9",
                                "c\tcwd\tnet/minecraft/world/level/Level\tnet/minecraft/class_1937")
                        + "\n",
                StandardCharsets.UTF_8);
        return table;
    }
}
