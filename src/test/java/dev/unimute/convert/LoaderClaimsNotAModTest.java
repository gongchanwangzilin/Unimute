package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「不是模组」只在有<b>正面证据</b>时成立：MANIFEST 的 {@code FMLModType} 说是库，或外层无描述符但装着内嵌 jar。
 *
 * <p>纯缺席仍然拒——把「我们什么都没找到」写成「它本来就不是模组」，等于替一件可能真的坏了的制品开脱；
 * 反过来把库记成 {@code MOD_METADATA_MISSING}，玩家会去换一个本来没问题的 jar。两个方向都要有钉子。
 */
class LoaderClaimsNotAModTest {

    @Test
    void manifestDeclaringLibraryIsNotAMod(@TempDir Path directory) throws IOException {
        SourceJar jar = open(directory, Map.of("META-INF/MANIFEST.MF", manifest("LIBRARY")));

        LoaderClaims.Selection selection = LoaderClaims.select(jar);

        LoaderClaims.NotAMod notAMod = assertInstanceOf(LoaderClaims.NotAMod.class, selection, selection.toString());
        assertEquals(LoaderClaims.NotAMod.Basis.MANIFEST_LIBRARY, notAMod.basis());
        assertTrue(LoaderClaims.refusalFor(jar, selection).isEmpty(), "不是模组就不该产出拒绝");
        assertTrue(
                notAMod.notes().stream().anyMatch(line -> line.startsWith("NOT_A_MOD")),
                "跳过也要留一行（由 notes() 承载，产品摘要读的就是它），否则就是静默少算");
    }

    @Test
    void manifestDeclaringLanguageProviderIsNotAMod(@TempDir Path directory) throws IOException {
        SourceJar jar = open(directory, Map.of("META-INF/MANIFEST.MF", manifest("LANGPROVIDER")));

        LoaderClaims.Selection selection = LoaderClaims.select(jar);

        assertEquals(
                LoaderClaims.NotAMod.Basis.MANIFEST_LIBRARY,
                assertInstanceOf(LoaderClaims.NotAMod.class, selection).basis());
    }

    @Test
    void manifestDeclaringModKeepsTheArtifactOnTheRefusalPath(@TempDir Path directory) throws IOException {
        SourceJar jar = open(directory, Map.of("META-INF/MANIFEST.MF", manifest("MOD")));

        LoaderClaims.Selection selection = LoaderClaims.select(jar);

        assertInstanceOf(
                LoaderClaims.Unsubstantiated.class,
                selection,
                "自称是 MOD 却没有任何描述符，那是缺陷，不是「不是模组」");
        assertTrue(LoaderClaims.refusalFor(jar, selection).isPresent());
    }

    @Test
    void aWrapperWithNoDescriptorButWithNestedJarsIsNotAMod(@TempDir Path directory) throws IOException {
        SourceJar jar = open(directory, Map.of("META-INF/jars/lib.jar", emptyZip()));

        LoaderClaims.Selection selection = LoaderClaims.select(jar);

        assertEquals(
                LoaderClaims.NotAMod.Basis.NESTED_LIBRARY_WRAPPER,
                assertInstanceOf(LoaderClaims.NotAMod.class, selection).basis());
    }

    @Test
    void pureAbsenceStillRefuses(@TempDir Path directory) throws IOException {
        SourceJar jar = open(directory, Map.of("com/example/Mod.class", new byte[] {1, 2, 3}));

        LoaderClaims.Selection selection = LoaderClaims.select(jar);

        assertInstanceOf(
                LoaderClaims.Unsubstantiated.class,
                selection,
                "没有描述符、没有 MANIFEST 声明、也没有内嵌 jar：只能记「我们没找到」，仍是拒绝");
    }

    @Test
    void aNormalModIsStillChosen(@TempDir Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                { "schemaVersion": 1, "id": "realmod", "version": "1.0.0",
                  "entrypoints": { "main": ["com.example.RealMod"] } }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/RealMod.class", modInitializer("com/example/RealMod"));
        SourceJar jar = open(directory, entries);

        assertInstanceOf(
                LoaderClaims.Chosen.class,
                LoaderClaims.select(jar),
                "正常模组不许被这条判据吞掉");
    }

    /** 一个真的实现 {@code ModInitializer} 的类：Fabric 声明要用它来证明「描述符被代码实质化」。 */
    private static byte[] modInitializer(String internalName) {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(
                org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                internalName,
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        org.objectweb.asm.MethodVisitor init = writer.visitMethod(
                org.objectweb.asm.Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        init.visitMethodInsn(
                org.objectweb.asm.Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        org.objectweb.asm.MethodVisitor onInitialize = writer.visitMethod(
                org.objectweb.asm.Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        onInitialize.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        onInitialize.visitMaxs(0, 0);
        onInitialize.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] manifest(String modType) {
        return ("Manifest-Version: 1.0\r\nFMLModType: " + modType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] emptyZip() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("readme.txt"));
            zip.write("library".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static SourceJar open(Path directory, Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Path jarPath = directory.resolve("artifact.jar");
        Files.write(jarPath, bytes.toByteArray());
        SourceJar.Outcome outcome = SourceJar.read(jarPath);
        if (outcome instanceof SourceJar.Outcome.Opened opened) {
            return opened.jar();
        }
        throw new IllegalStateException("夹具制品必须能读开：" + outcome);
    }
}
