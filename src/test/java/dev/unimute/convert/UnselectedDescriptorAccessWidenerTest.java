package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 多描述符制品里，**没被选中的那份描述符**声明的 `accessWidener` 不许只留一句 `notLoaded` 就消失。
 *
 * <p>来由是真实制品 {@code BadOptimizations-3.0.1-1.20.1.jar}：它同时带 {@code fabric.mod.json}
 * （`"accessWidener": "badoptimizations.accesswidener"`，文件在 jar 里也在）与 Forge 描述符；
 * 选型选了 forge，那份 AW 从来没进转换，日志里只剩 `notLoaded=[fabric]`。读的人看不出
 * 「这件制品声明了一处我们没应用的放宽」。
 *
 * <p>两个方向各一条：主描述符也有 AW 时副的那份照样要留痕（不因为主的有就免记）；主描述符没有 AW
 * 而副的有时**只留痕、不应用** —— 应用哪一份属于选型语义，我们不做主。
 */
class UnselectedDescriptorAccessWidenerTest {

    private static final String AW = "example.accesswidener";
    private static final String AW_TEXT = "accessWidener v1 named\naccessible field net/minecraft/client/Minecraft field_4002\\:Lfoo;\n";

    @Test
    void unselectedFabricDescriptorStillReportsItsAccessWidener(@TempDir Path directory) throws IOException {
        Path jar = hybrid(directory, true);

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FORGE, chosen.format(), "夹具是 Forge 主描述符");

        String note = chosen.notes().stream()
                .filter(line -> line.startsWith("UNSELECTED_DESCRIPTOR_DECLARATION"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未选中描述符的 AW 必须留痕，实际 notes: " + chosen.notes()));
        assertTrue(note.contains("format=fabric"), note);
        assertTrue(note.contains("key=accessWidener"), note);
        assertTrue(note.contains("value=" + AW), note);
        assertTrue(
                note.contains("不擅自应用"),
                "必须说清我们按选型语义没有应用它——否则读者会以为这份放宽生效了：" + note);
    }

    @Test
    void aSingleDescriptorArtifactGetsNoSuchLineAtAll(@TempDir Path directory) throws IOException {
        // 反向：没有「未选中的描述符」时不许凭空出这一行——否则这行会变成噪声，真事件被淹掉。
        Path jar = directory.resolve("fabric-only.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            Map<String, byte[]> entries = new LinkedHashMap<>();
            entries.put("fabric.mod.json", fabricJson(true));
            entries.put("example.accesswidener", AW_TEXT.getBytes(StandardCharsets.UTF_8));
            entries.put("com/example/FabricEntry.class", plain("com/example/FabricEntry"));
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }

        LoaderClaims.Selection selection = LoaderClaims.select(SourceJar.open(jar));
        assertTrue(
                selection.notes().stream().noneMatch(line -> line.startsWith("UNSELECTED_DESCRIPTOR_DECLARATION")),
                "只有一份描述符时没有「未选中」这回事，不该出这行: " + selection.notes());
    }

    @Test
    void theOtherEventCodesKeepTheirOwnShapes(@TempDir Path directory) throws IOException {
        // 新码不许把同族分支顺带激活：单描述符件里既不该有本行，也不该凭空出现 HYBRID_FORMAT_CHOSEN。
        Path jar = hybrid(directory, true);
        LoaderClaims.Selection hybrid = LoaderClaims.select(SourceJar.open(jar));
        assertTrue(
                hybrid.notes().stream().anyMatch(line -> line.startsWith("HYBRID_FORMAT_CHOSEN")),
                "hybrid 件本来就该有 HYBRID_FORMAT_CHOSEN：" + hybrid.notes());

        Path single = directory.resolve("single.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(single))) {
            Map<String, byte[]> entries = new LinkedHashMap<>();
            entries.put("fabric.mod.json", fabricJson(true));
            entries.put("example.accesswidener", AW_TEXT.getBytes(StandardCharsets.UTF_8));
            entries.put("com/example/FabricEntry.class", plain("com/example/FabricEntry"));
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        LoaderClaims.Selection only = LoaderClaims.select(SourceJar.open(single));
        assertTrue(
                only.notes().stream().noneMatch(line -> line.startsWith("HYBRID_FORMAT_CHOSEN")),
                "单描述符件不该出现 HYBRID_FORMAT_CHOSEN：" + only.notes());
    }

    /** 一个 hybrid 制品：Forge 主描述符 + 带 AW 的 fabric 副描述符。{@code mainAlsoDeclaresAw} 只改主那份。 */
    private static Path hybrid(Path directory, boolean mainAlsoDeclaresAw) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", fabricJson(mainAlsoDeclaresAw));
        entries.put("example.accesswidener", AW_TEXT.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/FabricEntry.class", plain("com/example/FabricEntry"));
        entries.put("META-INF/mods.toml", modsToml());
        entries.put("com/example/ForgeEntry.class", modAnnotated("com/example/ForgeEntry"));
        Path jar = directory.resolve("hybrid.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }

    private static byte[] fabricJson(boolean withAccessWidener) {
        String aw = withAccessWidener ? "\"accessWidener\": \"" + AW + "\"," : "";
        return ("""
                {
                  "schemaVersion": 1,
                  "id": "badoptimizations",
                  "version": "1.0.0",
                  %s
                  "entrypoints": { "main": ["com.example.FabricEntry"] }
                }
                """.formatted(aw))
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] modsToml() {
        return ("""
                modLoader="javafml"
                loaderVersion="[47,)"
                license="MIT"

                [[mods]]
                modId="badoptimizations"
                version="1.0.0"
                """)
                .getBytes(StandardCharsets.UTF_8);
    }

    /** 一个带 {@code @Mod} 的类：Forge 描述符由此算实质化。 */
    private static byte[] modAnnotated(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        AnnotationVisitor mod = writer.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
        mod.visit("value", "badoptimizations");
        mod.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] plain(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 只用到 {@link List} 的类型推断，避免 import 被静态分析判死。 */
    @SuppressWarnings("unused")
    private static final List<String> UNUSED = List.of();
}
