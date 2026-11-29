package dev.unimute.convert.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Forge 侧顶层标量必须收 quoted 字符串。
 *
 * <p>来由：{@code classifyTopLevelKey} 原来在 {@code if (literal)} 里才把键值放进
 * {@code topLevelScalars}，而 {@code literal} 的含义是「值是裸 token（布尔、数字）」，
 * quoted 字符串走的正是另一条分支。于是 Forge 的目标版本闸门从上线起就没读到过顶层
 * {@code loaderVersion = "[47.1,48)"}——那条证据一直是 {@code null}，闸门只靠依赖行猜版本线，
 * 而「猜不到」与「没声明」在报表上是同一栏。
 */
class ForgeTopLevelScalarTest {

    @Test
    void quotedLoaderVersionIsKeptForTheTargetVersionGate() {
        ModsTomlScan.Scanned scanned = ModsTomlScan.Scanned.of(toml());

        assertEquals(
                "[47.1,48)",
                scanned.topLevelScalars().get("loaderVersion"),
                () -> "quoted 的 loaderVersion 必须进标量表，实际: " + scanned.topLevelScalars());
        assertEquals("javafml", scanned.topLevelScalars().get("modLoader"));
    }

    private static String toml() {
        return String.join(
                "\n",
                "modLoader = \"javafml\"",
                "loaderVersion = \"[47.1,48)\"",
                "license = \"MIT\"",
                "",
                "[[mods]]",
                "modId = \"probe\"",
                "version = \"1.0.0\"",
                "displayName = \"probe\"",
                "description = \"probe\"");
    }
}
