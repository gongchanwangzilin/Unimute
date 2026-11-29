package dev.unimute.convert.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * MANIFEST 的 {@code MixinConfigs} 与 {@code mods.toml} 的 {@code [[mixins]]} 是同一件事的两种写法。
 *
 * <h2>为什么这组用例必须存在</h2>
 *
 * <p>审查员的对照实验：同一件 {@code Jade-1.20.1-Forge} 制品，只在 {@code mods.toml} 末尾追加
 * {@code [[mixins]] config="jade.mixins.json"}，其余字节不动，结论就从「通过、skipped=0」翻成
 * 「20 条 UNMAPPED_DECLARATIONS」。两边的差别只有一条声明——说明原件里那批注入本来就被静默丢掉了。
 * Forge 的主流写法正是把配置写在 MANIFEST 的 {@code MixinConfigs} 里，所以转换器必须读它，
 * 而且两条来源读到的结果必须一致：这正是 {@link #modsTomlDeclarationsAndManifestDeclarationsAgree()} 钉住的性质。
 *
 * <h2>钉住什么</h2>
 *
 * <ul>
 *   <li>只有 MANIFEST 声明（{@code mods.toml} 完全没有 {@code [[mixins]]}）时也要读出配置；</li>
 *   <li>同一配置路径在两边都声明只算一条，不同路径取并集；</li>
 *   <li>RFC 822 续行（以单个空格开头的行）拼接成同一个值——真实制品的 {@code MixinConfigs} 经常折行；</li>
 *   <li>MANIFEST 读不出来时显式拒绝，带稳定失败码，不退化成「当作没有声明」。</li>
 * </ul>
 */
class ForgeManifestMixinTest {

    private static final String MANIFEST = "META-INF/MANIFEST.MF";
    private static final String FIRST_CONFIG = "examplemod.forge.mixins.json";
    private static final String SECOND_CONFIG = "examplemod.second.mixins.json";

    private static final String SECOND_MIXIN_CONFIG = """
            {
              "package": "com.example.other.mixin",
              "mixins": ["OtherMixin"]
            }
            """;

    private final ForgeConverter converter = new ForgeConverter();

    /** 只有 MANIFEST 声明配置：这是 Forge 制品最常见的形态。 */
    @Test
    void manifestDeclaredConfigIsReadWithoutModsTomlMixins(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: " + FIRST_CONFIG)
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.mixins().size(), "MANIFEST 声明的配置必须进中间表示，不能被静默丢弃");
        assertEquals(FIRST_CONFIG, ir.mixins().get(0).configId());
        assertTrue(
                ir.mixins().get(0).origin().pointer().contains("MixinConfigs"),
                "留痕必须指回 MANIFEST 的那条属性: " + ir.mixins().get(0).origin().pointer());
    }

    /** 反向自证：同一配置写在 mods.toml 与写在 MANIFEST，必须得到同一份注入声明。 */
    @Test
    void modsTomlDeclarationsAndManifestDeclarationsAgree(@TempDir Path directory) throws IOException {
        Path viaToml = fixtures(withMixinTable(List.of(FIRST_CONFIG)))
                .manifestLines("Manifest-Version: 1.0")
                .write(directory.resolve("via-toml"));
        Path viaManifest = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: " + FIRST_CONFIG)
                .write(directory.resolve("via-manifest"));

        UmIr.Mod tomlIr = converted(viaToml);
        UmIr.Mod manifestIr = converted(viaManifest);

        assertEquals(1, tomlIr.mixins().size());
        assertEquals(deorigin(tomlIr), deorigin(manifestIr), "两条来源读到的配置（含注入目标）必须完全相同");
        assertNotEquals(
                tomlIr.mixins().get(0).origin().pointer(),
                manifestIr.mixins().get(0).origin().pointer(),
                "相同不等于同源：两份 IR 的溯源指针必须各自指回自己的声明位置");
    }

    /** 同一路径两边都声明只算一条；不同路径取并集。 */
    @Test
    void duplicateAcrossSourcesIsCountedOnceAndDistinctPathsAreMerged(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withMixinTable(List.of(FIRST_CONFIG)))
                .entry(SECOND_CONFIG, SECOND_MIXIN_CONFIG)
                .classEntry("com.example.other.mixin.OtherMixin")
                .manifestLines("MixinConfigs: " + FIRST_CONFIG + "," + SECOND_CONFIG)
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(List.of(FIRST_CONFIG, SECOND_CONFIG), ir.mixins().stream().map(UmIr.MixinConfig::configId).toList());
    }

    /** 真实制品的值会折行：续行以单个空格开头，拼起来才是完整的逗号分隔清单。 */
    @Test
    void continuationLinesAreJoinedIntoOneValue(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .entry(SECOND_CONFIG, SECOND_MIXIN_CONFIG)
                .classEntry("com.example.other.mixin.OtherMixin")
                .manifestLines(
                        "MixinConfigs: " + FIRST_CONFIG + "," + SECOND_CONFIG.substring(0, 10),
                        " " + SECOND_CONFIG.substring(10))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(List.of(FIRST_CONFIG, SECOND_CONFIG), ir.mixins().stream().map(UmIr.MixinConfig::configId).toList());
    }

    /** 引号与前后空白是允许的写法，剥掉后按同一路径处理。 */
    @Test
    void quotedEntriesAreAccepted(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: \" " + FIRST_CONFIG + " \"")
                .write(directory);

        assertEquals(FIRST_CONFIG, converted(jar).mixins().get(0).configId());
    }

    /** 配置路径指向制品里不存在的条目：仍按 MIXIN_CONFIG_ABSENT 明确拒绝，不当作没有声明。 */
    @Test
    void manifestConfigThatDoesNotExistIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: examplemod.absent.mixins.json")
                .write(directory);

        assertEquals("MIXIN_CONFIG_ABSENT", refusal(jar).code());
    }

    @Test
    void continuationBeforeAnyAttributeIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestRaw(" MixinConfigs: " + FIRST_CONFIG)
                .write(directory);

        LoadRefusal refusal = refusal(jar);
        assertEquals("FORGE_MANIFEST_MALFORMED", refusal.code());
        assertTrue(refusal.detail().contains(MANIFEST), refusal.detail());
    }

    @Test
    void attributeLineWithoutSeparatorIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs " + FIRST_CONFIG)
                .write(directory);

        assertEquals("FORGE_MANIFEST_MALFORMED", refusal(jar).code());
    }

    @Test
    void emptyEntryIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: " + FIRST_CONFIG + ",")
                .write(directory);

        LoadRefusal refusal = refusal(jar);
        assertEquals("FORGE_MANIFEST_MIXIN_CONFIGS_INVALID", refusal.code());
        assertTrue(refusal.detail().contains("空项"), refusal.detail());
    }

    @Test
    void absolutePathIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: /etc/" + FIRST_CONFIG)
                .write(directory);

        assertEquals("FORGE_MANIFEST_MIXIN_CONFIGS_INVALID", refusal(jar).code());
    }

    @Test
    void pathEscapingTheArtifactIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: ../" + FIRST_CONFIG)
                .write(directory);

        assertEquals("FORGE_MANIFEST_MIXIN_CONFIGS_INVALID", refusal(jar).code());
    }

    @Test
    void entryWithoutJsonSuffixIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: examplemod.forge.mixins")
                .write(directory);

        assertEquals("FORGE_MANIFEST_MIXIN_CONFIGS_INVALID", refusal(jar).code());
    }

    @Test
    void unbalancedQuoteIsRefused(@TempDir Path directory) throws IOException {
        Path jar = fixtures(withoutMixinTable())
                .manifestLines("MixinConfigs: \"missing-close.json")
                .write(directory);

        assertEquals("FORGE_MANIFEST_MIXIN_CONFIGS_INVALID", refusal(jar).code());
    }

    /** 畸形 MANIFEST 不得让转换抛出未捕获异常：结论必须是带码的拒绝。 */
    @Test
    void malformedManifestNeverThrows(@TempDir Path directory) throws IOException {
        for (String line : List.of(" MixinConfigs: a.json", "no-colon", "MixinConfigs: ,a.json", "MixinConfigs: a.txt")) {
            Path jar = fixtures(withoutMixinTable())
                    .manifestRaw(line)
                    .write(directory.resolve(Integer.toHexString(line.hashCode())));
            LoadRefusal refusal = refusal(jar);
            assertTrue(
                    refusal.code().startsWith("FORGE_MANIFEST"),
                    line + " 的结论必须是 MANIFEST 相关的明确拒绝码，实际 " + refusal.code());
            assertTrue(refusal.detail().contains(MANIFEST), line + " 的拒绝理由必须指到 MANIFEST");
        }
    }

    /** 去掉溯源指针后的配置视图：两条来源应当只在「声明位置」上不同。 */
    private static List<String> deorigin(UmIr.Mod ir) {
        return ir.mixins().stream()
                .map(config -> config.configId() + "|" + config.packageName() + "|" + config.required() + "|"
                        + config.ignoredKeys() + "|"
                        + config.mixins().stream()
                                .map(mixin -> mixin.className() + ":" + mixin.side() + ":"
                                        + mixin.injectionTargets().stream()
                                                .map(target -> target.targetClass() + "#" + target.member() + "@"
                                                        + target.strategy())
                                                .toList())
                                .toList())
                .toList();
    }

    private ForgeTomlFixtures.Spec fixtures(String toml) throws IOException {
        return ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", toml)
                .entry(FIRST_CONFIG, ForgeTomlFixtures.MIXIN_CONFIG)
                .classEntry("com.example.mixin.ExampleMixin")
                .modClass(
                        ForgeTomlFixtures.MOD_CLASS,
                        "exampleforge",
                        List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")));
    }

    private static String withoutMixinTable() {
        return """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="MIT"

                [[mods]]
                modId="exampleforge"
                version="1.0.0"
                displayName="Forge Example Mod"
                """;
    }

    private static String withMixinTable(List<String> configs) {
        StringBuilder toml = new StringBuilder(withoutMixinTable());
        for (String config : configs) {
            toml.append("\n[[mixins]]\nconfig=\"").append(config).append("\"\n");
        }
        return toml.toString();
    }

    private UmIr.Mod converted(Path jar) throws IOException {
        return assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar))
                .ir();
    }

    private LoadRefusal refusal(Path jar) throws IOException {
        return assertInstanceOf(ForgeConverter.Outcome.Refused.class, converter.convert(jar))
                .refusal();
    }
}
