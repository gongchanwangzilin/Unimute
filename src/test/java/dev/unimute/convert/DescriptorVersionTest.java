package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 目标版本闸门读的是描述符原文，所以要能单独证明「读得对、读不到时说读不到」。
 *
 * <p>覆盖两条真实路径：{@code META-INF/mods.toml} 与 {@code META-INF/neoforge.mods.toml}
 * （两者都是同一种 {@code [[dependencies.<modid>]]} 形态，审查员的 1.21 闸门组 8 件里 5 件用后者）。
 */
class DescriptorVersionTest {

    @Test
    void readsMinecraftRangeFromForgeStyleDependencies() {
        String toml =
                """
                modLoader="javafml"
                loaderVersion="[47,)"

                [[mods]]
                modId="jei"
                version="19.76.1.483"

                [[dependencies.jei]]
                modId="minecraft" # mandatory
                type="required"
                versionRange="[1.21, 1.21.1)"
                ordering="NONE"
                side="BOTH"
                """;

        assertEquals(Optional.of("[1.21, 1.21.1)"), DescriptorVersion.minecraftRange(toml));
    }

    @Test
    void readsMinecraftRangeFromNeoForgeStyleDependencies() {
        String toml =
                """
                modLoader="javafml"
                loaderVersion="[1,)"

                [[mods]]
                modId="iris"

                [[dependencies.iris]]
                modId = "minecraft"
                type = "required"
                versionRange = "[1.21,1.21.1)"
                """;

        assertEquals(Optional.of("[1.21,1.21.1)"), DescriptorVersion.minecraftRange(toml));
    }

    @Test
    void returnsEmptyWhenOnlyTheLoaderIsDeclared() {
        String toml =
                """
                [[mods]]
                modId="cloth_config"

                [[dependencies.cloth_config]]
                modId="neoforge"
                versionRange="[21.0.110-beta,)"
                """;

        assertTrue(DescriptorVersion.minecraftRange(toml).isEmpty(), "只声明加载器版本时不许假装读到了 MC 版本");
    }

    @Test
    void returnsEmptyWhenTheDependencyBlockHasNoRange() {
        String toml =
                """
                [[dependencies.example]]
                modId="minecraft"
                type="required"
                """;

        assertTrue(DescriptorVersion.minecraftRange(toml).isEmpty());
    }

    @Test
    void ignoresMinecraftMentionsOutsideDependencyTables() {
        String toml =
                """
                displayURL = "https://example.invalid/minecraft"

                [[dependencies.example]]
                modId="neoforge"
                versionRange="[21,)"
                """;

        assertTrue(DescriptorVersion.minecraftRange(toml).isEmpty());
    }
}
