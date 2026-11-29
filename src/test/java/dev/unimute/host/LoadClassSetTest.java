package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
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

/**
 * 「本次加载有哪些类」是一等公民：一个对象、与转换同源、并且分得清「查不到」与「不存在」。
 *
 * <p>为什么必须有这个对象：目标类可能不在外层 jar 里而在同一个制品的另一个模块里（c2me 的 26 个模块
 * 就在 {@code META-INF/jars/}），各处自己扫一遍 jar 的后果是把正常模组判成缺陷——
 * {@code CLASS_UNRESOLVED} 已经这样错过一次。
 */
class LoadClassSetTest {

    /** ① 只存在于同制品另一个模块里的类：从类集合里查得到，并且说得清它在哪个容器。 */
    @Test
    void classInASiblingModuleOfTheSameArtifactIsFound(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = twoModuleJar(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host));
        LoadClassSet classSet = planned.classSet();

        LoadClassSet.Lookup found = classSet.lookup("com/example/base/ProbeBase");
        LoadClassSet.Lookup.Found hit = assertInstanceOf(LoadClassSet.Lookup.Found.class, found,
                "只存在于嵌套模块里的类必须查得到: " + found);
        assertEquals("com/example/base/ProbeBase", hit.entry().className());
        assertTrue(hit.entry().location().contains("base"),
                "查到还不够，必须说出它在哪个容器里: " + hit.entry().location());
        assertTrue(classSet.containers().size() >= 2,
                "外层与嵌套容器都要在枚举名单里: " + classSet.containers());
    }

    /**
     * ② 根本没下发的类：答「明确不在」，而不是含糊的空。
     *
     * <p>这一条与 ① 是同一判据的两个方向：只有 ① 会退化成「什么都查得到」，只有 ② 会退化成
     * 「什么都查不到」。
     */
    @Test
    void classFromAnUnshippedLibraryIsAbsentNotUnknown(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = twoModuleJar(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        LoadClassSet.Lookup lookup = planned.classSet().lookup("com/example/missing/LibraryClass");
        LoadClassSet.Lookup.Absent absent = assertInstanceOf(LoadClassSet.Lookup.Absent.class, lookup,
                "没下发的类必须答「明确不在」，不能和「看不着」混在一起: " + lookup);
        assertTrue(absent.containers().size() >= 2,
                "答「不在」时必须列出我们查过哪些容器，否则复查者无法判断视野够不够: " + absent.containers());
    }

    /** ③ 有容器读不开时一个「不在」都不许给：那时只能答「看不着」。 */
    @Test
    void unreadableContainerTurnsAbsenceIntoNotCovered(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = twoModuleJar(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host));
        // 真实加载里容器都能读开，所以这一条用「有容器未被枚举」的对象来验：
        // 装配入口只接受一次读取的结果，于是这里构造一个空枚举 + 带原因的集合，模拟读不开的那一格。
        LoadClassSet narrowed = LoadClassSet.of(Map.of(), java.util.Optional.of("嵌套容器读不开: 模拟"));

        LoadClassSet.Lookup lookup = narrowed.lookup("com/example/base/ProbeBase");
        assertInstanceOf(LoadClassSet.Lookup.NotCovered.class, lookup,
                "视野不全时必须答「看不着」: " + lookup);
        assertTrue(planned.classSet().containers().size() >= 2, "对照：正常装配下容器是两个以上");
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("net/minecraft/client/MinecraftClient.class",
                ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    /** 外层模组 + 一个带自有类的嵌套模块：类集合必须同时覆盖两者。 */
    private static Path twoModuleJar(Path directory) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        Files.createDirectories(directory);
        byte[] nested = baseModuleJar();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("""
                    {
                      "schemaVersion": 1,
                      "id": "probemod",
                      "version": "1.0.0",
                      "name": "Probe",
                      "entrypoints": {
                        "main": ["com.example.probe.ProbeMod"]
                      }
                    }
                    """.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("com/example/probe/ProbeMod.class"));
            out.write(modInitializerClass());
            out.closeEntry();
            out.putNextEntry(new ZipEntry("META-INF/jars/probemod-base-1.0.0.jar"));
            out.write(nested);
            out.closeEntry();
        }
        return jar;
    }

    private static byte[] baseModuleJar() throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("""
                    {
                      "schemaVersion": 1,
                      "id": "probemod-base",
                      "version": "1.0.0",
                      "name": "Probe Base"
                    }
                    """.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("com/example/base/ProbeBase.class"));
            out.write(simpleClass("com/example/base/ProbeBase"));
            out.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static byte[] simpleClass(String internalName) {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(
                org.objectweb.asm.ClassWriter.COMPUTE_FRAMES | org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        writer.visit(org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] modInitializerClass() {
        String internal = "com/example/probe/ProbeMod";
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(
                org.objectweb.asm.ClassWriter.COMPUTE_FRAMES | org.objectweb.asm.ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        writer.visit(org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                internal, null, "java/lang/Object", new String[] {"net/fabricmc/api/ModInitializer"});
        org.objectweb.asm.MethodVisitor init =
                writer.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        init.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        org.objectweb.asm.MethodVisitor body =
                writer.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        body.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
