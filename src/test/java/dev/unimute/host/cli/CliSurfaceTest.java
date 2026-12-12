package dev.unimute.host.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 四个 IDE 开关的输出面：断言的是**输出内容**，不是「命令不报错」。
 *
 * <p>为什么必须钉内容：这四个开关的全部价值就是「IDE 照字段名读」，字段名或行序一漂，IDE 侧会在
 * 下一次升级里读到空值——而进程退出码仍是 0，看起来一切正常。
 */
class CliSurfaceTest {

    private static final String COMPAT = """
            {
              "loader": {"id": "loader", "version": "0.1.0", "sources": ["dist"], "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},
              "umir": {"id": "umir", "version": "umir-v1", "sources": ["schema"], "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},
              "cli": {"id": "cli", "version": "1", "sources": ["docs"], "sha256": "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"},
              "exitCodes": {"id": "exitCodes", "version": "1", "sources": ["docs"], "sha256": "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"},
              "tsvColumns": {"id": "tsvColumns", "version": "1", "sources": ["docs"], "sha256": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"}
            }
            """;

    /** 正向：五项版本一次答全，字段名与顺序按契约。 */
    @Test
    void versionAnswersAllFiveFields(@TempDir Path directory) throws IOException {
        Path manifest = directory.resolve("compat.json");
        Files.writeString(manifest, COMPAT, StandardCharsets.UTF_8);
        Result result = dispatchWithManifest(manifest, "--version");

        assertEquals(0, result.exit(), result.text());
        for (String id : CliSurface.COMPAT_FIELDS) {
            assertTrue(result.text().contains("version id=" + id + " version="),
                    "缺 id " + id + ": " + result.text());
        }
        assertTrue(result.text().contains("version id=umir version=umir-v1 sha256=bbbb"),
                "id 必须是首字段、值原样带出: " + result.text());
    }

    /** 反向：清单读不到时不许退化成「只答加载器版本」，必须带码拒绝。 */
    @Test
    void versionRefusesWhenManifestIsMissing(@TempDir Path directory) throws IOException {
        Result result = dispatchWithManifest(directory.resolve("absent.json"), "--version");

        assertEquals(1, result.exit(), result.text());
        assertTrue(result.text().contains("COMPAT_MANIFEST_ABSENT"), result.text());
        // 显式给了路径却读不到时不许回退到工作目录：工作树里真有 contracts/compat.json 时，
        // 漏掉这一句断言会让本用例在合成树上变成空转（曾经就是这么错的）。
        assertFalse(result.text().contains("version id="), "缺件时不许答出任何一项: " + result.text());
    }

    /** `--plan-only`：机器可读计划，字段名稳定，且不写任何文件。 */
    @Test
    void planOnlyPrintsTheSameFieldsAsTheContract(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Result result = run(CliSurface.PLAN_ONLY_FLAG, jar.toString());
        String text = result.text();

        assertEquals(0, result.exit(), text);
        assertTrue(text.contains("plan contract=" + CliSurface.CONTRACT_VERSION), text);
        assertTrue(text.contains("plan mod.count=1"), text);
        assertTrue(text.contains("plan mod.0.id=examplemod"), text);
        assertTrue(text.contains("plan mod.0.entrypoint=INIT:com.example.mod.ExampleMod#onInitialize"), text);
        assertTrue(text.contains("plan outcome=PLANNED"), text);
        assertTrue(Files.notExists(directory.resolve("unimute-out")), "计划模式不许落盘");
    }

    /** `--convert-only`：UMIR 与计划写到文件里，不是只打印。 */
    @Test
    void convertOnlyWritesUmirsAndPlan(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path outDir = directory.resolve("out");
        Result result = run(
                CliSurface.CONVERT_ONLY_FLAG, CliSurface.OUT_DIR_FLAG, outDir.toString(), jar.toString());
        String text = result.text();

        assertEquals(0, result.exit(), text);
        Path plan = outDir.resolve("plan.txt");
        Path umir = outDir.resolve("umir").resolve("examplemod.json");
        assertTrue(Files.isRegularFile(plan), "缺计划文件: " + text);
        assertTrue(Files.isRegularFile(umir), "缺 UMIR 文件: " + text);
        String planText = Files.readString(plan, StandardCharsets.UTF_8);
        assertTrue(planText.contains("plan outcome=PLANNED"), planText);
        String umirText = Files.readString(umir, StandardCharsets.UTF_8);
        assertTrue(umirText.contains("\"umirVersion\""), umirText);
        assertTrue(umirText.contains("\"id\" : \"examplemod\"") || umirText.contains("\"id\":\"examplemod\""),
                umirText);
    }

    /** `--gaps`：拒绝时同样按 code/clause/subject/detail 四段回答，而不是只给一句人话。 */
    @Test
    void gapsReportsCodeClauseSubjectAndDetail(@TempDir Path directory) throws IOException {
        String toml = """
                modLoader="javafml"
                loaderVersion="[26.0,)"
                license="MIT"

                [[mods]]
                modId="neonomod"
                version="1.2.3"
                displayName="Neo 26 Mod"

                [[dependencies.neonomod]]
                modId="neoforge"
                type="required"
                versionRange="[26.0,)"
                """;
        Path jar = ModJarBuilder.neoForge("neonomod-1.2.3.jar", toml)
                .modClass("com.example.mod.NeoMod", "neonomod", true)
                .write(directory.resolve("mods"));
        Result result = run(CliSurface.GAPS_FLAG, jar.toString());
        String text = result.text();

        assertEquals(1, result.exit(), text);
        assertTrue(text.contains("gap code=TARGET_VERSION_UNKNOWN_LINE"), text);
        assertTrue(text.contains("clause=CLS-028"), text);
        assertTrue(text.contains("subject="), text);
        assertTrue(text.contains("detail="), text);
    }

    private record Result(int exit, String text) {}

    /** 走产品入口 {@code CliSurface.dispatch}（{@code LoaderMain} 用的就是它），stdout/stderr 合成一份便于断言。 */
    private static Result run(String... args) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        Optional<Integer> code = CliSurface.dispatch(args, out, out);
        return new Result(code.orElse(-1), buffer.toString(StandardCharsets.UTF_8));
    }

    /** 走 {@code --version} 这条路时把清单指到临时文件（测试不许读用户目录里的真清单）。 */
    private static Result dispatchWithManifest(Path manifest, String... args) throws IOException {
        String previous = System.getProperty(CliSurface.COMPAT_MANIFEST_PROPERTY);
        System.setProperty(CliSurface.COMPAT_MANIFEST_PROPERTY, manifest.toString());
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        try {
            Optional<Integer> code = CliSurface.dispatch(args, out, out);
            return new Result(code.orElse(-1), buffer.toString(StandardCharsets.UTF_8));
        } finally {
            if (previous == null) {
                System.clearProperty(CliSurface.COMPAT_MANIFEST_PROPERTY);
            } else {
                System.setProperty(CliSurface.COMPAT_MANIFEST_PROPERTY, previous);
            }
        }
    }
}
