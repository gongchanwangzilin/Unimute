package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code fabric.mod.json#/entrypoints} 的对象形式：{@code {"value": "类名", "adapter": "default"}}。
 *
 * <p>这是 Fabric Loader 0.15+ 的官方写法，且 `adapter` 缺省与 `"default"` **与字符串形式等价**——同一个
 * 默认适配器。把它记成缺口是「我们比上游更严」：正常制品的钩子会因此背上一条债。只有真的换了适配器
 * （Kotlin 等）才是我们没实现的那一类，那时记缺口并点名适配器，制品照常装载。
 */
class EntrypointAdapterFormTest {

    private static final String MOD_ENTRY = "com.example.mod.ExampleMod";

    @Test
    void defaultAdapterIsCarriedLikeTheStringForm(@TempDir Path directory) throws IOException {
        UmIr.Mod ir = convert(directory, """
                [{"value": "%s", "adapter": "default"}]
                """.formatted(MOD_ENTRY));

        assertEquals(
                List.of(MOD_ENTRY), entrypointClasses(ir), "adapter=default 与字符串形式等价，必须承载");
        assertTrue(ir.unmappedDeclarations().isEmpty(), "默认适配器不许记缺口（那是我们比上游更严）");
    }

    @Test
    void absentAdapterMeansTheDefaultOne(@TempDir Path directory) throws IOException {
        UmIr.Mod ir = convert(directory, """
                [{"value": "%s"}]
                """.formatted(MOD_ENTRY));

        assertEquals(List.of(MOD_ENTRY), entrypointClasses(ir), "对象形式不写 adapter 时等价于 default");
        assertTrue(ir.unmappedDeclarations().isEmpty());
    }

    @Test
    void nonDefaultAdapterIsACapabilityGapNamingTheAdapter(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                [{"value": "%s", "adapter": "kotlin"}]
                """.formatted(MOD_ENTRY));

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar), "缺口不许判死制品");

        assertTrue(
                converted.gaps().stream()
                        .anyMatch(gap -> gap.declaration().startsWith("entrypoints.main[0]")
                                && gap.reason().contains("kotlin")
                                && gap.code().equals(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code())),
                "非默认适配器必须记缺口并点名适配器: " + converted.gaps());
    }

    @Test
    void objectFormWithoutValueIsAModDefect(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                [{"adapter": "default"}]
                """);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals("MOD_METADATA_INVALID", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("value"), refused.refusal().detail());
    }

    private static UmIr.Mod convert(Path directory, String entrypoints) throws IOException {
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar(directory, entrypoints)));
        return converted.ir();
    }

    private static List<String> entrypointClasses(UmIr.Mod ir) {
        return ir.entrypoints().stream().map(UmIr.Entrypoint::className).toList();
    }

    private static Path jar(Path directory, String entrypoints) throws IOException {
        return FabricFixtures.mod("adapter-form.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {"main": %s}
                }
                """.formatted(entrypoints))
                .classEntry(MOD_ENTRY)
                .write(directory);
    }
}
