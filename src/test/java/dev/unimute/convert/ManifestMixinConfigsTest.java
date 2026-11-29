package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code META-INF/MANIFEST.MF} 的 {@code MixinConfigs:} 声明路径。
 *
 * <p>为什么这条路径必须有：Forge / NeoForge 生态里最主流的 Mixin 声明位置就是 manifest 头，而转换器原先只读
 * {@code mods.toml} 的 {@code [[mixins]]}。审查员的对照实验（Jade 原件 vs 只在 toml 追加一行 {@code [[mixins]]}
 * 的变体）里，同一批 Mixin 一边被静默丢弃、还报「干净」，另一边报 20 条未映射——两种写法必须落到同一张声明集。
 * 这里把「同一份配置写在 manifest 还是写在 toml，结果必须一致」钉成用例。
 */
class ManifestMixinConfigsTest {

    private static final String MOD_CLASS = "com.example.neoforge.NeoExampleMod";
    private static final String MODS_TOML = "META-INF/neoforge.mods.toml";

    private final NeoForgeConverter converter = new NeoForgeConverter();

    /** RFC 822 折行：值可以用「空格开头的续行」拆成多行写。 */
    @Test
    void joinsRfc822FoldedContinuationLines(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", tomlWithoutMixins())
                .modClass(MOD_CLASS, "neomod", true)
                .entry(
                        ModJarBuilder.MANIFEST_ENTRY,
                        "Manifest-Version: 1.0\r\nMixinConfigs: neomod.mixins.json,\r\n other.mixins.json\r\n\r\n")
                .entry("other.mixins.json", mixinConfig("com.example.mixin", "ExampleMixin"))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(
                List.of("neomod.mixins.json", "other.mixins.json"),
                ir.mixins().stream().map(UmIr.MixinConfig::configEntry).sorted().toList(),
                "折行的第二条配置不能被吞掉");
    }

    /** 引号与空白都要按规范去掉；同一路径写两次只算一条声明。 */
    @Test
    void trimsQuotesAndDeduplicatesInsideTheHeader(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", tomlWithoutMixins())
                .modClass(MOD_CLASS, "neomod", true)
                .entry(
                        ModJarBuilder.MANIFEST_ENTRY,
                        "Manifest-Version: 1.0\r\nMixinConfigs:  \"neomod.mixins.json\" , neomod.mixins.json \r\n\r\n")
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.mixins().size(), "同一条声明出现两次只算一条");
        assertEquals("neomod.mixins.json", ir.mixins().get(0).configEntry());
    }

    /** toml 的 {@code [[mixins]]} 与 manifest 的 {@code MixinConfigs} 指向同一份配置时，合并为一条而不是两条。 */
    @Test
    void mergesTomlAndManifestDeclarationsOfTheSameConfig(@TempDir Path directory) throws IOException {
        String toml = tomlWithoutMixins() + "\n[[mixins]]\nconfig=\"neomod.mixins.json\"\n";
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", toml)
                .modClass(MOD_CLASS, "neomod", true)
                .entry(
                        ModJarBuilder.MANIFEST_ENTRY,
                        "Manifest-Version: 1.0\r\nMixinConfigs: neomod.mixins.json\r\n\r\n")
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.mixins().size(), "两处声明同一份配置不是矛盾，合并为一条");
    }

    /**
     * 反向自证：同一份 Mixin 配置，声明在 toml 里与声明在 manifest 里，产出的 IR 必须一致
     * （配置路径、package、类清单、注入目标全等）。这条钉住「声明位置不同不该改变承载结果」。
     */
    @Test
    void declaringThroughTomlOrManifestYieldsIdenticalIr(@TempDir Path directory) throws IOException {
        String viaToml = tomlWithoutMixins() + "\n[[mixins]]\nconfig=\"neomod.mixins.json\"\n";
        Path tomlJar = ModJarBuilder.neoForge("neomod-1.2.3.jar", viaToml)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory.resolve("a"));

        Path manifestJar = ModJarBuilder.neoForge("neomod-1.2.3.jar", tomlWithoutMixins())
                .modClass(MOD_CLASS, "neomod", true)
                .entry(
                        ModJarBuilder.MANIFEST_ENTRY,
                        "Manifest-Version: 1.0\r\nMixinConfigs: neomod.mixins.json\r\n\r\n")
                .write(directory.resolve("b"));

        UmIr.Mod fromToml = converted(tomlJar);
        UmIr.Mod fromManifest = converted(manifestJar);

        assertEquals(describe(fromToml.mixins()), describe(fromManifest.mixins()));
    }

    /** 畸形 manifest：续行出现在任何头之前 → 显式拒绝，不许静默当成「没有声明」。 */
    @Test
    void refusesManifestWhoseFirstLineIsAContinuation(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", tomlWithoutMixins())
                .modClass(MOD_CLASS, "neomod", true)
                .entry(ModJarBuilder.MANIFEST_ENTRY, " leading space without header\r\n\r\n")
                .write(directory);

        NeoForgeConverter.Outcome.Refused refused = assertInstanceOf(
                NeoForgeConverter.Outcome.Refused.class, converter.convert(jar));

        assertEquals("NEOFORGE_MANIFEST_INVALID", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("续行"), refused.refusal().detail());
    }

    /** 声明了逃出制品根目录的配置路径 → 拒绝，而不是去读一个不存在的条目。 */
    @Test
    void refusesManifestMixinConfigThatEscapesTheArtifact(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", tomlWithoutMixins())
                .modClass(MOD_CLASS, "neomod", true)
                .entry(
                        ModJarBuilder.MANIFEST_ENTRY,
                        "Manifest-Version: 1.0\r\nMixinConfigs: ../outside.mixins.json\r\n\r\n")
                .write(directory);

        NeoForgeConverter.Outcome.Refused refused = assertInstanceOf(
                NeoForgeConverter.Outcome.Refused.class, converter.convert(jar));

        assertEquals("NEOFORGE_MANIFEST_INVALID", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("../outside.mixins.json"), refused.refusal().detail());
    }

    private static String tomlWithoutMixins() {
        return """
                modLoader = "javafml"
                loaderVersion = "[1,)"
                license = "MIT"

                [[mods]]
                modId = "neomod"
                version = "1.2.3"
                displayName = "Neo Example Mod"
                """;
    }

    private static String mixinConfig(String packageName, String mixinClassName) {
        return "{\"required\":true,\"package\":\"" + packageName + "\",\"mixins\":[\"" + mixinClassName + "\"]}";
    }

    private static List<String> describe(List<UmIr.MixinConfig> configs) {
        return configs.stream()
                .map(config -> config.configEntry() + "|" + config.packageName() + "|" + config.mixins().stream()
                        .map(mixin -> mixin.className() + "@" + mixin.side() + ":"
                                + mixin.injectionTargets().stream()
                                        .map(target -> target.targetClass() + "#" + target.member() + "/"
                                                + target.strategy())
                                        .toList())
                        .toList())
                .toList();
    }

    private UmIr.Mod converted(Path jar) throws IOException {
        NeoForgeConverter.Outcome.Converted converted =
                assertInstanceOf(NeoForgeConverter.Outcome.Converted.class, converter.convert(jar));
        return converted.ir();
    }

    /** 供其它用例构造嵌套 jar 用：把一个条目表压成 jar 字节。 */
    static byte[] jarBytes(java.util.Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (java.util.Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
