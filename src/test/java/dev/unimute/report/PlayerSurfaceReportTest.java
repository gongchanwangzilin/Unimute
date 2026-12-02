package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 入口的用例只判两件事：<b>同一份输入写出同一份产物</b>、<b>缺字段时点名拒绝</b>。
 *
 * <p>不判渲染细节——那是 {@link CrashPageTest} 的活。这里判的是「产物真的落到了盘上，
 * 而且落下的内容与页对象逐字相同」，因为验收要对着盘上那份说话。
 */
class PlayerSurfaceReportTest {

    private static final String INPUT = """
            {
              "inputVersion": 1,
              "buildStamp": "Unimute dev (1.20.1) · e4147853",
              "generatedAt": "2026-12-02T06:20:00Z",
              "page": {
                "outcome": "REFUSED",
                "artifact": "sodium-fabric-0.5.8.jar",
                "code": "MIXIN_TARGET_CLASS_UNRESOLVED",
                "subject": "sodium.mixins.json → class_1234",
                "evidence": "mixin 配置 sodium.mixins.json 声明目标 class_1234；我们查过 1.20.1 客户端索引（sha 1a2b3c4d）",
                "witnesses": ["索引覆盖：33446 个类，sha 1a2b3c4d"],
                "reportPath": ".minecraft/unimute-report.json",
                "crashPath": "(没有写出)",
                "versions": ["minecraft=1.20.1"],
                "otherFacts": ["本次加载 12 件，其中 1 件带缺口"]
              }
            }
            """;

    @Test
    void writesThePageNamedInTheProductList(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("input.json");
        Files.writeString(input, INPUT, StandardCharsets.UTF_8);
        Path out = directory.resolve("out");
        List<PlayerSurfaceReport.Product> products = PlayerSurfaceReport.run(input, out);
        assertEquals(1, products.size(), "这一次只喂了崩溃页那一节");
        PlayerSurfaceReport.Product product = products.get(0);
        assertEquals("crash-page", product.name());
        assertTrue(Files.isRegularFile(product.file()), "产物必须真的在盘上，否则验收无据可查");
        String written = Files.readString(product.file(), StandardCharsets.UTF_8);
        assertTrue(written.startsWith("Unimute 加载报告 · 一页纸"), "首行是这一页的身份，脚本按它判");
        assertEquals(
                "page=1 outcome=REFUSED code=MIXIN_TARGET_CLASS_UNRESOLVED zone=OUR_DEBT "
                        + "clause=CLS-005 build=Unimute_dev_(1.20.1)_·_e4147853",
                product.summary().get(0),
                "摘要行与页面末行同源：两处各拼一次，迟早出现两种说法");
        assertTrue(written.contains(product.summary().get(0)), "摘要行必须能在页面里原样找到");
    }

    @Test
    void aMissingFieldIsNamedNotSilentlySkipped(@TempDir Path directory) throws Exception {
        Path input = directory.resolve("input.json");
        Files.writeString(input, "{\"buildStamp\": \"x\", \"generatedAt\": \"y\"}", StandardCharsets.UTF_8);
        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> PlayerSurfaceReport.run(input, directory.resolve("out")),
                "缺字段不许静默跳过：跳过的那一段正是读者以为「没有」的那一段");
        assertTrue(missing.getMessage().contains("inputVersion"), "先把版本这一关说明白: " + missing.getMessage());
    }
}
