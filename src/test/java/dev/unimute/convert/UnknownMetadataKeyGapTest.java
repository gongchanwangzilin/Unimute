package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「键我们不认识」与「声明我们没承载」必须走两条不同的路。
 *
 * <p>键是元数据：我们少一个字段的映射，制品照跑，记一条能力缺口（我方债）。声明是有行为语义的东西，
 * 丢一条就要按 CLS-006 拒绝。把键折进声明通道的后果是实测过的——`mixinConfig.parent` 一个键
 * 就把 c2me 的 20 个模块判死。
 *
 * <p>判据也不再靠声明名的前缀去猜：曾经用前缀表判定，表外的形态一律硬拒，而清单永远补不全。
 * 现在身份由产出点点名（{@link GapLedger#split(List, java.util.Set)}），所以每条用例都断言
 * 「转换继续 + 缺口码是 {@code METADATA_KEY_UNSUPPORTED} + 不进 {@code unmappedDeclarations}」。
 */
class UnknownMetadataKeyGapTest {

    private static final String MOD_JSON = "fabric.mod.json";
    private static final String MODS_TOML = "META-INF/neoforge.mods.toml";
    private static final String MOD_CLASS = "com.example.neoforge.NeoExampleMod";

    /** `fabric.mod.json` 里我们不认识的顶层键。 */
    @Test
    void unknownFabricTopLevelKeyIsAGapAndTheArtifactStillConverts(@TempDir Path directory)
            throws IOException {
        Path jar = FabricFixtures.mod("unknown-key.jar", """
                {
                  "schemaVersion": 1,
                  "id": "unknown-key",
                  "version": "1.0.0",
                  "customSegment": {"anything": [1, 2, 3]}
                }
                """)
                .write(directory);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "一个我们没映射的键不是未承载声明：不许因此拒绝整件制品");

        assertEquals(
                List.of(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code()),
                converted.gaps().stream().map(CapabilityGap::code).toList(),
                "键要挂已登记的元数据键缺口码");
        assertTrue(
                converted.ir().unmappedDeclarations().isEmpty(),
                "键不进 unmappedDeclarations：进了那栏就等于按 CLS-006 拒绝");
    }

    /** Mixin 配置里我们不认识的键（与 `parent` 同一类：配置键不是制品声明）。 */
    @Test
    void unknownMixinConfigKeyIsAGapAndTheArtifactStillConverts(@TempDir Path directory)
            throws IOException {
        Path jar = FabricFixtures.mod("unknown-mixin-key.jar", """
                {
                  "schemaVersion": 1,
                  "id": "unknown-mixin-key",
                  "version": "1.0.0",
                  "mixins": ["example.mixins.json"]
                }
                """)
                .json("example.mixins.json", """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["AntMixin"],
                          "verbosity": "DEBUG"
                        }
                        """)
                .classEntry("com.example.mixin.AntMixin")
                .write(directory);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "配置键不在白名单里是能力缺口，不是制品缺陷");

        assertTrue(
                converted.gaps().stream()
                        .anyMatch(gap -> gap.declaration().equals("mixinConfig.verbosity (example.mixins.json)")
                                && gap.code().equals(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code())),
                "缺口要挂在具体那个键上：" + converted.gaps());
        assertEquals(1, converted.ir().mixins().size(), "该配置本身照旧被承载");
    }

    /** `mods.toml` 里我们不认识的顶层键：同一套判据必须对 Forge 系格式成立。 */
    @Test
    void unknownModsTomlTopLevelKeyIsAGapAndTheArtifactStillConverts(@TempDir Path directory)
            throws IOException {
        String toml = """
                modLoader = "javafml"
                loaderVersion = "[47,)"
                license = "MIT"
                displayTestChannel = "IGNORE_ALL_VERSION"

                [[mods]]
                modId = "neomod"
                version = "1.2.3"

                [[dependencies.neomod]]
                modId = "neoforge"
                mandatory = true
                versionRange = "[47.1.0,)"
                ordering = "NONE"
                side = "BOTH"
                """;
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", toml)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        NeoForgeConverter.Outcome.Converted converted = assertInstanceOf(
                NeoForgeConverter.Outcome.Converted.class, new NeoForgeConverter().convert(jar),
                "顶层未知键是能力缺口，不是制品缺陷");

        assertTrue(
                converted.gaps().stream()
                        .anyMatch(gap -> gap.declaration().equals("displayTestChannel")
                                && gap.code().equals(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code())),
                "缺口要挂在顶层键名上：" + converted.gaps());
        assertEquals("neomod", converted.ir().mod().id());
    }
}
