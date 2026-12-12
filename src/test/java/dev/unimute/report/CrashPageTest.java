package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 崩溃归因页的用例一律是「给这份数据，渲染出这段文本」：整页逐字比对。
 *
 * <p>为什么整页比而不是逐段 contains：这一页是玩家贴出去的唯一产物，
 * 段落顺序、分隔线、括号里的码都在跟他说话——只断言「有关键词」会让一次排版错位（证据跑到结论之前）
 * 悄悄通过，而那正是「读的人找不到该找谁」的形态。
 */
class CrashPageTest {

    private static CrashPage.Facts refusalFacts() {
        return new CrashPage.Facts(
                "Unimute dev (1.20.1) · e4147853",
                "2026-12-02T06:20:00Z",
                CrashPage.Outcome.REFUSED,
                "sodium-fabric-0.5.8.jar",
                "MIXIN_TARGET_CLASS_UNRESOLVED",
                "sodium.mixins.json → class_1234",
                "mixin 配置 sodium.mixins.json 声明目标 class_1234；我们查过 1.20.1 客户端索引"
                        + "（sha 1a2b3c4d，33446 个类），没有这个类",
                List.of(
                        "声明的目标：class_1234（mixin 配置第 3 行）",
                        "我们的索引覆盖：33446 个类 / 979 个接口，sha 1a2b3c4d"),
                ".minecraft/unimute-report.json",
                "(没有写出)",
                List.of("minecraft=1.20.1", "forge=47.4.28", "neoforge=47.1.0", "fabricloader=0.15.11"),
                List.of("本次加载 12 件，其中 1 件带缺口", "我们放弃了 2 处注入（逐条见加载报告）"));
    }

    @Test
    void rendersTheWholePageForAGapRefusal() {
        String expected = String.join(
                "\n",
                List.of(
                        "Unimute 加载报告 · 一页纸",
                        "构建 Unimute dev (1.20.1) · e4147853 · 2026-12-02T06:20:00Z UTC",
                        "================================================================",
                        "结论：这件模组这次没有加载 —— sodium-fabric-0.5.8.jar",
                        "================================================================",
                        "",
                        "一、发生了什么",
                        "  这个模组要改的类不在加载器这次看到的游戏类里；游戏可以继续，相关功能不会生效。"
                                + "（码 MIXIN_TARGET_CLASS_UNRESOLVED，条款 CLS-005）",
                        "  模组：sodium-fabric-0.5.8.jar",
                        "  受影响的对象：sodium.mixins.json → class_1234",
                        "",
                        "二、算谁的",
                        "  这一条算「加载器」。",
                        "  这一类叫能力缺口：模组写得没错，是加载器还没做到这一块。",
                        "  四类归属这样读：能力缺口 = 加载器的；模组缺陷 = 作者的；冲突 = 两件模组之间；"
                                + "环境 = 版本或前置对不上。",
                        "",
                        "三、证据（贴给别人时，这一段就是他们需要的）",
                        "  mixin 配置 sodium.mixins.json 声明目标 class_1234；我们查过 1.20.1 客户端索引"
                                + "（sha 1a2b3c4d，33446 个类），没有这个类",
                        "  · 声明的目标：class_1234（mixin 配置第 3 行）",
                        "  · 我们的索引覆盖：33446 个类 / 979 个接口，sha 1a2b3c4d",
                        "",
                        "四、下一步",
                        "  你不用做任何事。这一条已经登记为加载器的债，修好之后这件模组自动恢复。 模组作者无需改动。",
                        "",
                        "五、附带的文件（贴给别人时一起给）",
                        "  加载报告：.minecraft/unimute-report.json",
                        "  崩溃记录：(没有写出)",
                        "",
                        "六、这次运行",
                        "  minecraft=1.20.1",
                        "  forge=47.4.28",
                        "  neoforge=47.1.0",
                        "  fabricloader=0.15.11",
                        "  本次加载 12 件，其中 1 件带缺口",
                        "  我们放弃了 2 处注入（逐条见加载报告）",
                        "----------------------------------------------------------------",
                        "page=1 outcome=REFUSED code=MIXIN_TARGET_CLASS_UNRESOLVED zone=OUR_DEBT "
                                + "clause=CLS-005 build=Unimute_dev_(1.20.1)_·_e4147853"))
                + "\n";
        assertEquals(expected, new CrashPage(refusalFacts()).text(), "整页逐字一致：这一页是玩家贴出去的唯一产物");
    }

    @Test
    void thePlayerSentenceCarriesNoCodeName() {
        List<String> lines = new CrashPage(refusalFacts()).lines();
        String what = lines.get(lines.indexOf("一、发生了什么") + 1);
        assertFalse(
                what.contains("MIXIN_TARGET_CLASS_UNRESOLVED（"),
                "正文里先说人话：码只许出现在句末的括号里，玩家不该先读到码名");
        assertTrue(what.endsWith("（码 MIXIN_TARGET_CLASS_UNRESOLVED，条款 CLS-005）"), "码在括号里，开发者复核要用它");
    }

    @Test
    void anUnregisteredCodeIsNotGuessedAsAnybodysFault() {
        CrashPage page = new CrashPage(new CrashPage.Facts(
                "Unimute dev (1.20.1) · e4147853",
                "2026-12-02T06:20:00Z",
                CrashPage.Outcome.CRASHED,
                "(尚未定位到具体制品)",
                "NOT_A_REGISTERED_CODE",
                "(尚未定位到具体对象)",
                "未捕获异常 java.lang.IllegalStateException: 装配阶段失败",
                List.of("首帧 dev.unimute.host.HostLauncher.launch(HostLauncher.java:120)"),
                ".minecraft/unimute-report.json",
                "crash-reports/unimute-boot-20261202-062000-000.txt",
                List.of("minecraft=1.20.1"),
                List.of()));
        Buckets.Placement placement = page.placement();
        assertEquals(Buckets.Zone.UNCLASSIFIED, placement.zone(), "两张码表都没有时不许猜归属");
        assertFalse(placement.registered(), "未登记必须如实说");
        assertTrue(page.text().contains("加载器还没能给这次失败归类"), "页面要明说自己没算出来");
        assertTrue(page.text().contains("不要去找模组作者"), "未归类时只能求助，不能把玩家指向模组作者");
        assertTrue(page.text().contains("结论：加载器在运行中崩溃了"), "崩溃与拒绝的结论行不同");
    }

    @Test
    void thePageLandsOnDiskAsPlainLfText(@TempDir Path directory) throws Exception {
        CrashPage page = new CrashPage(refusalFacts());
        Path file = page.write(directory);
        assertEquals(directory.resolve(CrashPage.FILE_NAME), file);
        String written = Files.readString(file, StandardCharsets.UTF_8);
        assertEquals(page.text(), written, "盘上那份与屏幕上那份逐字相同，否则玩家复制的东西和我们看到的不一样");
        assertFalse(written.contains("\r"), "换行只用 LF：复制进聊天框与 issue 时 CR 会变成方块");
        assertFalse(written.contains("\t"), "不含制表符：不同编辑器里对齐会散开");
    }
}
