package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 作者名要进 IR，而且两种描述符的形态都要按制品原文取。
 *
 * <p>来由：模组屏要显示作者，而 IR 的 {@code Identity} 原来只有 id 与版本，于是屏幕只能自己再解析一次 jar——
 * 那就成了第二个取作者的地方，两边迟早不一致。现在唯一取作者的点在 {@link ModAuthors}，屏幕只读 IR。
 *
 * <p>三条判据各自有正反两面，缺一面就等于没验：字符串数组、对象数组（取 {@code name}，不取 {@code contact}）、
 * 缺失（空列表，不是缺口）、写坏（带码拒绝，不是静默当空）、Forge 的自由文本整串一个元素（不按逗号拆）。
 */
class ModAuthorsTest {

    @Test
    void fabricStringArrayIsCarriedInOrder(@TempDir Path directory) throws Exception {
        UmIr.Mod ir = fabric(directory, "\"authors\": [\"MRH0\", \"AlphaMode\", \"StockiesLad\"],");

        assertEquals(List.of("MRH0", "AlphaMode", "StockiesLad"), ir.mod().authors(), "顺序按制品声明原样保留");
    }

    @Test
    void fabricObjectFormTakesNameAndIgnoresContact(@TempDir Path directory) throws Exception {
        UmIr.Mod ir = fabric(directory,
                "\"authors\": [{\"name\": \"JellySquid (jellysquid3)\", \"contact\": {\"email\": \"x@example.com\"}}],");

        assertEquals(List.of("JellySquid (jellysquid3)"), ir.mod().authors(),
                "contact 是联系方式，不是作者名，不许混进来");
    }

    @Test
    void absentAuthorsIsAnEmptyListNotAGap(@TempDir Path directory) throws Exception {
        UmIr.Mod ir = fabric(directory, "");

        assertEquals(List.of(), ir.mod().authors(), "没写作者就是空列表：模组没提要求，我们没丢东西");
    }

    @Test
    void malformedAuthorsIsRefusedInsteadOfBecomingEmpty(@TempDir Path directory) throws Exception {
        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class,
                new FabricConverter().convert(jar(directory, "\"authors\": 42,")));
        assertEquals("MOD_METADATA_INVALID", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("authors"), refused.refusal().detail());

        FabricConverter.Outcome.Refused noName = assertInstanceOf(
                FabricConverter.Outcome.Refused.class,
                new FabricConverter().convert(jar(directory, "\"authors\": [{\"contact\": {\"email\": \"x@y\"}}],")));
        assertEquals("MOD_METADATA_INVALID", noName.refusal().code());
        assertTrue(noName.refusal().detail().contains("name"), noName.refusal().detail());
    }

    @Test
    void fabricFreeTextIsNotSplitOnCommas(@TempDir Path directory) throws Exception {
        UmIr.Mod ir = fabric(directory, "\"authors\": [\"Smith, John\"],");

        assertEquals(List.of("Smith, John"), ir.mod().authors(), "作者名里的逗号是名字的一部分，不拆");
    }

    @Test
    void forgeAuthorsStayOneElementAndAreNotSplitOnCommas() {
        assertEquals(List.of("MasterMarisa, pajinyi"), ModAuthors.toml("MasterMarisa, pajinyi"),
                "Forge 的 authors 是自由文本：整串一个元素，拆开会把名字改坏");
        assertEquals(List.of(), ModAuthors.toml(null), "没写就是空列表");
        assertEquals(List.of(), ModAuthors.toml("   "), "空白等于没写");
    }

    @Test
    void forgeConverterCarriesAuthorsIntoIr(@TempDir Path directory) throws Exception {
        Path jar = dev.unimute.convert.forge.ForgeTomlFixtures.withToml(
                        "authors-forge-1.0.0.jar",
                        dev.unimute.convert.forge.ForgeTomlFixtures.MINIMAL_TOML.replace(
                                "displayName=\"Forge Example Mod\"",
                                "displayName=\"Forge Example Mod\"\nauthors=\"Smith, John\""))
                // MINIMAL_TOML 声明了 [[mixins]] config="examplemod.forge.mixins.json"：夹具必须真的把那份配置
                // 放进制品，否则转换器正确拒 MIXIN_CONFIG_ABSENT，这条用例测的就不是作者名而是「缺文件」。
                .entry(
                        dev.unimute.convert.forge.ForgeTomlFixtures.MIXIN_CONFIG_PATH,
                        dev.unimute.convert.forge.ForgeTomlFixtures.MIXIN_CONFIG)
                .classEntry("com.example.mixin.ExampleMixin")
                .modClass(dev.unimute.convert.forge.ForgeTomlFixtures.MOD_CLASS, "exampleforge",
                        List.of(new dev.unimute.convert.forge.ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        dev.unimute.convert.forge.ForgeConverter.Outcome.Converted converted = assertInstanceOf(
                dev.unimute.convert.forge.ForgeConverter.Outcome.Converted.class,
                new dev.unimute.convert.forge.ForgeConverter().convert(SourceJar.open(jar)));

        assertEquals(List.of("Smith, John"), converted.ir().mod().authors(),
                "Forge 侧也要真的进 IR，而且不拆逗号");
    }

    // ---- 制品构造 ----

    private static UmIr.Mod fabric(Path directory, String authorsFragment) throws Exception {
        return assertInstanceOf(
                        FabricConverter.Outcome.Converted.class,
                        new FabricConverter().convert(jar(directory, authorsFragment)))
                .ir();
    }

    private static Path jar(Path directory, String authorsFragment) throws Exception {
        String descriptor = "{\"schemaVersion\":1,\"id\":\"authorsmod\",\"version\":\"1.0.0\","
                + authorsFragment
                + "\"entrypoints\":{\"main\":[\"com.example.AuthorsMod\"]}}";
        Path target = Files.createDirectories(directory.resolve("mod" + Math.abs(authorsFragment.hashCode())));
        return ModJarBuilder.write(
                target,
                "authors.jar",
                new java.util.LinkedHashMap<>(java.util.Map.of(
                        "fabric.mod.json", descriptor.getBytes(StandardCharsets.UTF_8),
                        "com/example/AuthorsMod.class", modInitializer("com/example/AuthorsMod"))));
    }

    private static byte[] modInitializer(String internalName) {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(org.objectweb.asm.Opcodes.V17, org.objectweb.asm.Opcodes.ACC_PUBLIC, internalName, null,
                "java/lang/Object", new String[] {"net/fabricmc/api/ModInitializer"});
        writer.visitEnd();
        return writer.toByteArray();
    }
}
