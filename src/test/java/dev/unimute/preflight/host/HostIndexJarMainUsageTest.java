package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 生成入口的**退出码分工**：参数错 2、做完 0。
 *
 * <p>为什么要有这两条：缺一个输入文件此前抛未捕获的 {@code IllegalArgumentException}，退出码 1 与
 * {@code EXIT_REFUSED} 同数、stdout 又没有判决行——正好落在「exit=1 且无判决行就是没跑起来」这条判据的盲区里。
 * 索引生成是 CI job，它挂了以后读日志的人会以为索引生成「拒绝了一批模组」。
 *
 * <p>两条用例各管一个方向：**该拒的形态真的按参数错退了**，**该放的形态真的做完并落了产物**。
 * 只有一条的判据通常是从没触发过的那个方向。
 */
class HostIndexJarMainUsageTest {

    @Test
    void missingInputIsAUsageErrorOnStdoutAndExitCodeTwo(@TempDir Path directory) throws IOException {
        Path absent = directory.resolve("nowhere-client.jar");
        ByteArrayOutputStream stdoutSink = new ByteArrayOutputStream();
        ByteArrayOutputStream stderrSink = new ByteArrayOutputStream();
        PrintStream out = utf8(stdoutSink);
        PrintStream err = utf8(stderrSink);

        int code = HostIndexJarMain.run(
                new String[] {
                    absent.toString(), "intermediary", directory.resolve("naming.tiny").toString(),
                    directory.resolve("index.jar").toString()
                },
                out,
                err);

        assertEquals(HostIndexJarMain.EXIT_USAGE, code, "缺输入是参数错，不是拒绝（1）也不是崩溃（3）");
        String stdout = stdoutSink.toString(StandardCharsets.UTF_8);
        String stderr = stderrSink.toString(StandardCharsets.UTF_8);
        String first = stdout.lines().findFirst().orElse("");
        assertTrue(
                first.startsWith(HostIndexJarMain.USAGE_CODE + ": "),
                "stdout 首行必须是「码: 证据」，实际是: " + first);
        assertTrue(first.contains(absent.toAbsolutePath().normalize().toString()), "证据要点名那个不存在的路径: " + first);
        assertTrue(
                stderr.contains("用法:"), "用法进 stderr，供人改命令行: " + stderr);
        assertTrue(!Files.exists(Path.of(directory.resolve("index.jar").toString())), "参数错不许留下半成品产物");
    }

    @Test
    void usableInputProducesTheIndexAndExitsZero(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_100", "method_1()V");
        Path clientJar = classJar(directory.resolve("client.jar"), classes);
        Path naming = directory.resolve("naming.tiny");
        Files.writeString(
                naming,
                String.join("\n", "tiny\t2\t0\tofficial\tintermediary", "c\ta\tnet/minecraft/class_100"),
                StandardCharsets.UTF_8);
        Path output = directory.resolve("index.jar");

        ByteArrayOutputStream stdoutSink = new ByteArrayOutputStream();
        ByteArrayOutputStream stderrSink = new ByteArrayOutputStream();
        int code = HostIndexJarMain.run(
                new String[] {clientJar.toString(), "intermediary", naming.toString(), output.toString()},
                utf8(stdoutSink),
                utf8(stderrSink));

        String stdout = stdoutSink.toString(StandardCharsets.UTF_8);
        assertEquals(HostIndexJarMain.EXIT_PLANNED, code, "做完是 0: " + stdout);
        assertTrue(Files.isRegularFile(output), "产物必须落盘: " + output);
        assertTrue(stdout.contains("jar=" + output), "自证行要指出产物路径: " + stdout);
        assertTrue(stdout.contains("host-index: source.jar=client.jar"), "自证行要绑住输入: " + stdout);
        assertTrue(
                stdout.contains("source.jar.sha256=" + HostIndexJarBuilder.sha256(clientJar)),
                "自证行里的输入 sha 必须是这次真的输入: " + stdout);
        assertTrue(
                !stdout.contains(HostIndexJarMain.USAGE_CODE + ":"), "做完的路径上不许出现参数错的码: " + stdout);
    }

    private static PrintStream utf8(ByteArrayOutputStream sink) {
        return new PrintStream(sink, true, StandardCharsets.UTF_8);
    }

    private static Path classJar(Path jarFile, Path classesRoot) throws IOException {
        try (java.io.OutputStream out = Files.newOutputStream(jarFile);
                java.util.jar.JarOutputStream jar = new java.util.jar.JarOutputStream(out);
                java.util.stream.Stream<Path> files = Files.walk(classesRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                jar.putNextEntry(new java.util.jar.JarEntry(
                        classesRoot.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                jar.write(Files.readAllBytes(file));
                jar.closeEntry();
            }
        }
        return jarFile;
    }
}
