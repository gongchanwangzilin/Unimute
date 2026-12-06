package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「同名类」必须进表。
 *
 * <p>上游有一批类从未被混淆（proguard 里是 {@code X -> X:}）：两端 {@code Main}、{@code MinecraftServer}
 * 及其匿名内部类。生成器原来用「两个命名空间同名 ⇒ 不写这一行」把它们跳过了，于是：
 *
 * <ol>
 *   <li>消费方查这个类的任何成员都查不到，只能把「查不到」当成「不需要映射」；
 *   <li>它们的**成员行整批丢失**，而这些类的成员名两侧并不相同（{@code nextTickTime} ↔ {@code field_4571}）。
 * </ol>
 *
 * <p>真实后果：Forge 的 {@code accesstransformer.cfg} 第 220 行 `protected … MinecraftServer f_129726_`
 * 永远翻不出来，模组碰到的还是原版可见性。
 */
class IdentityClassNameStillNeedsRowTest {

    private static final String IDENTITY_CLASS = "net.minecraft.server.MinecraftServer";
    private static final String RENAMED_CLASS = "com.example.Thing";

    @Test
    void identityClassGetsAClassRowAndKeepsItsMemberRows(@TempDir Path directory) throws IOException {
        Path table = build(directory);

        List<String> lines = Files.readAllLines(table, StandardCharsets.UTF_8);
        assertTrue(
                lines.contains("c\t" + IDENTITY_CLASS + "\t" + IDENTITY_CLASS),
                "同名类必须有一行类行，否则消费方分不清「同名」和「表里没有」: " + lines);
        assertTrue(
                lines.contains("\tf\tJ\tnextTickTime\tfield_4571"),
                "同名类的成员行不许被连带丢掉——它正是 AT 加宽要翻的那一条: " + lines);
        // tiny v2 的类名是**内部名**（com/example/Thing），不是点分名。产品写的是内部名——这一格
        // 原先用点分名去比，于是「产品写对了」也被判成不匹配，而两条用例挂的是同一个错字面量。
        // 夹具改成内部名，不动断言形状：仍然逐字段比（首字母 c / 原内部名 / 目标内部名）。
        assertTrue(lines.contains("c\t" + RENAMED_CLASS.replace('.', '/') + "\t" + "net/minecraft/class_1"),
                lines.toString());
    }

    @Test
    void provenanceSaysHowManyIdentityClassesWereWritten(@TempDir Path directory) throws IOException {
        Path table = build(directory);
        Path provenance = Path.of(table.toString().replace(".tiny", ".properties"));
        String text = Files.readString(provenance, StandardCharsets.UTF_8);

        assertTrue(text.contains("table.classes.identity=1"), text);
        assertTrue(text.contains("table.classes.renamed=1"), text);
        assertTrue(text.contains("identity.classes.names=" + IDENTITY_CLASS), text);
    }

    @Test
    void readingTheTableBackDoesNotCallAnIdentityClassAbsent(@TempDir Path directory) throws IOException {
        Path table = build(directory);
        HostNameMappings derived = HostNameMappings.fromTinyV2("intermediary", table);

        assertEquals(
                new HostNameMappings.ClassResolution.Identity(),
                derived.resolveClass(IDENTITY_CLASS),
                "从表里读回来时它必须是「同名」，不是「我们没生成」");
        assertEquals(
                new HostNameMappings.ClassResolution.Mapped("net/minecraft/class_1"),
                derived.resolveClass(RENAMED_CLASS.replace('.', '/')),
                "派生表的源列是 mojmap 内部名（com/example/Thing），不是夹具里那份 official→intermediary "
                        + "表里的 aaa——问 aaa 是问错了表，Absent 如实");
    }

    @Test
    void absentClassCarriesAReasonNamingTheTableAndItsSize(@TempDir Path directory) throws IOException {
        Path table = build(directory);
        HostNameMappings derived = HostNameMappings.fromTinyV2("intermediary", table);

        HostNameMappings.ClassResolution resolution = derived.resolveClass("com/example/NotInTable");
        assertTrue(resolution instanceof HostNameMappings.ClassResolution.Absent, resolution.toString());
        String reason = ((HostNameMappings.ClassResolution.Absent) resolution).reason();
        assertTrue(reason.contains("com/example/NotInTable"), reason);
        assertTrue(reason.contains("我们没生成这一行"), reason);
        assertTrue(reason.contains("namespace=intermediary"), reason);
    }

    private static Path build(Path directory) throws IOException {
        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        IDENTITY_CLASS + " -> " + IDENTITY_CLASS + ":",
                        "    long nextTickTime -> nextTickTime",
                        RENAMED_CLASS + " -> aaa:",
                        "    int a -> a"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\t" + IDENTITY_CLASS + "\t" + IDENTITY_CLASS,
                        "\tf\tJ\tnextTickTime\tfield_4571",
                        "c\taaa\tnet/minecraft/class_1",
                        "\tf\tI\ta\tfield_1"),
                StandardCharsets.UTF_8);
        Path out = directory.resolve("derived");

        MojmapIntermediaryTableMain.main(new String[] {
            "build", "--mojmap", proguard.toString(), "--intermediary", tiny.toString(), "--out", out.toString()
        });

        try (Stream<Path> files = Files.list(out)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".tiny"))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("生成器没有产出 .tiny: " + out));
        }
    }
}
