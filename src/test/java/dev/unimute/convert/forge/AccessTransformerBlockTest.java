package dev.unimute.convert.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code [[accessTransformers]]} 块：1.21 把 AT 拆成「文件 + 命名空间 + 类型」三元组。
 *
 * <p>判决不变（我们仍然没有 AT 执行器，这一块仍是能力缺口、仍是拒绝），变的是<b>证据</b>：
 * 缺口行必须能指着具体 AT 文件说话。1.20.1 侧是 0 条这种块，所以那一侧的判决一格都不动；
 * 老写法 {@code [[mods]] accessTransformers = [...]} 也照旧走它自己那条声明名。
 */
class AccessTransformerBlockTest {

    @Test
    void theBlockCarriesFileNamespaceAndType() {
        List<String> declarations = declarationsOf(String.join(
                "\n",
                "modLoader = \"javafml\"",
                "loaderVersion = \"[47.1,48)\"",
                "license = \"MIT\"",
                "",
                "[[mods]]",
                "modId = \"probe\"",
                "version = \"1.0.0\"",
                "displayName = \"probe\"",
                "description = \"probe\"",
                "",
                "[[accessTransformers]]",
                "file = \"META-INF/accesstransformer.cfg\"",
                "namespace = \"mojmap\"",
                "type = \"access_transformer\""));

        assertEquals(1, declarations.size(), "一块 AT 一条缺口行: " + declarations);
        String declaration = declarations.get(0);
        assertTrue(declaration.startsWith("[[accessTransformers]]"), declaration);
        assertTrue(declaration.contains("file=META-INF/accesstransformer.cfg"), declaration);
        assertTrue(declaration.contains("namespace=mojmap"), declaration);
        assertTrue(declaration.contains("type=access_transformer"), declaration);
    }

    @Test
    void aBlockWithoutFileSaysSoInsteadOfGuessing() {
        List<String> declarations = declarationsOf(String.join(
                "\n",
                "modLoader = \"javafml\"",
                "loaderVersion = \"[47.1,48)\"",
                "license = \"MIT\"",
                "",
                "[[mods]]",
                "modId = \"probe\"",
                "version = \"1.0.0\"",
                "displayName = \"probe\"",
                "description = \"probe\"",
                "",
                "[[accessTransformers]]",
                "namespace = \"srg\""));

        assertEquals(1, declarations.size(), declarations.toString());
        assertTrue(
                declarations.get(0).contains("file=<未声明>"),
                "没写 file 就明说没写，不许替它填一个: " + declarations.get(0));
        assertTrue(declarations.get(0).contains("namespace=srg"), declarations.get(0));
    }

    @Test
    void theClassicArrayFormKeepsItsOwnDeclarationName() {
        List<String> declarations = declarationsOf(String.join(
                "\n",
                "modLoader = \"javafml\"",
                "loaderVersion = \"[47.1,48)\"",
                "license = \"MIT\"",
                "",
                "[[mods]]",
                "modId = \"probe\"",
                "version = \"1.0.0\"",
                "displayName = \"probe\"",
                "description = \"probe\"",
                "accessTransformers = [\"META-INF/accesstransformer.cfg\"]"));

        assertTrue(
                declarations.contains("[[mods]].accessTransformers"),
                "1.20.1 的老写法走它自己的声明名，不许被新块吞掉: " + declarations);
    }

    @Test
    void anArrayInsideTheBlockIsKeptVerbatimRatherThanDropped() {
        PluralityDeclarations plurality = pluralityOfBlock(String.join(
                "\n",
                "modLoader = \"javafml\"",
                "loaderVersion = \"[47.1,48)\"",
                "license = \"MIT\"",
                "",
                "[[mods]]",
                "modId = \"probe\"",
                "version = \"1.0.0\"",
                "displayName = \"probe\"",
                "description = \"probe\"",
                "",
                "[[accessTransformers]]",
                "file = [\"a.cfg\", \"b.cfg\"]"));

        assertTrue(
                plurality.declaration().contains("file=<未声明>"),
                "数组形态今天不解码，就不许假装读到了文件: " + plurality.declaration());
        assertTrue(
                plurality.reason().contains("a.cfg"),
                "读不懂的内容要把原文照录进缺口行，不许静默丢: " + plurality.reason());
    }

    private static List<String> declarationsOf(String toml) {
        return ModsTomlScan.Scanned.of(toml).unmapped().stream()
                .map(UmIrDeclaration::declaration)
                .toList();
    }

    private static PluralityDeclarations pluralityOfBlock(String toml) {
        var unmapped = ModsTomlScan.Scanned.of(toml).unmapped().stream()
                .filter(item -> item.declaration().startsWith("[[accessTransformers]]"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("这一块必须产出缺口行"));
        return new PluralityDeclarations(unmapped.declaration(), unmapped.reason());
    }

    private record PluralityDeclarations(String declaration, String reason) {}

    /** 只取声明名前缀，避免把 UmIr 的整条记录形状钉进这个用例。 */
    private static final class UmIrDeclaration {
        private UmIrDeclaration() {}

        static String declaration(dev.unimute.ir.UmIr.UnmappedDeclaration item) {
            return item.declaration();
        }
    }
}
