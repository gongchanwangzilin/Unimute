package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.shims.LoaderIdentity;
import dev.unimute.report.CrashPage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 失败页上的游戏版本取自版本声明表，不是写死的字面量。
 *
 * <h2>修的是什么</h2>
 *
 * <p>玩家页曾经写死 {@code Unimute dev (1.20.1)} 与 {@code minecraft=1.20.1}。版本号在仓库里只许有一处
 * （{@code contracts/version-identity.json}，经 {@link LoaderIdentity} 读）；两处各写一份，换版本时就会
 * 「页上写 1.20.1、实际加载的是别的」——而这一页正是玩家贴给别人看的那张纸，上面的数字必须是证据。
 *
 * <h2>两条用例</h2>
 *
 * <ol>
 *   <li>正例：把契约指到一份「minecraft=9.99.9」的桩表上，页上必须出现 9.99.9、且一个 {@code 1.20.1} 都没有
 *       （证明它读的是表，不是誊抄）；</li>
 *   <li>反例：契约读不到时页上写「取不到 + 哪份契约」，**不许编一个版本号**——失败路径上再抛一次
 *       等于把「还有一页纸可看」变成「什么都没有」。</li>
 * </ol>
 */
class BootFailureVersionTableTest {

    @AfterEach
    void restoreContract() {
        System.clearProperty(LoaderIdentity.PROPERTY);
        LoaderIdentity.reload();
    }

    @Test
    void thePageShowsTheVersionTheDeclarationTableAnswers(@TempDir Path directory) throws IOException {
        pointContractAt(directory, "9.99.9");

        BootFailure.write(directory.resolve("game"), BootFailure.Kind.REFUSED, "CLS-006",
                "制品缺少可判定的加载器元数据，无法确定它属于哪种来源格式，因此整件拒绝加载",
                new IllegalStateException("测试桩：启动侧失败"));

        String page = pageOf(directory);
        assertTrue(page.contains("9.99.9"),
                "页上的版本必须来自声明表（桩表答 9.99.9）: " + page);
        assertFalse(page.contains("1.20.1"),
                "页上不许还有写死的 1.20.1——那说明它读的不是表: " + page);
    }

    @Test
    void whenTheTableIsUnreadableThePageSaysSoInsteadOfInventingAVersion(@TempDir Path directory) throws IOException {
        Path broken = Files.createDirectories(directory.resolve("contracts")).resolve("version-identity.json");
        Files.writeString(broken, "{\"identities\":[]}", StandardCharsets.UTF_8);
        System.setProperty(LoaderIdentity.PROPERTY, broken.toString());
        LoaderIdentity.reload();

        BootFailure.write(directory.resolve("game"), BootFailure.Kind.CRASHED, "GAME_MAIN_THREW",
                "主类 main 抛出，首帧见崩溃记录",
                new IllegalStateException("测试桩：主类抛出"));

        String page = pageOf(directory);
        assertTrue(page.contains("unresolved(" + LoaderIdentity.CONTRACT + ")"),
                "取不到时如实写「取不到 + 哪份契约」: " + page);
        assertFalse(page.contains("1.20.1"),
                "不许回落到写死的版本号——那是最容易被当成事实的一种编造: " + page);
    }

    /** 把版本声明表指到一份只答 minecraft 的桩表上。 */
    private static void pointContractAt(Path directory, String minecraftVersion) throws IOException {
        Path contract = Files.createDirectories(directory.resolve("contracts")).resolve("version-identity.json");
        Files.writeString(contract, "{\"tableVersion\":\"99\",\"identities\":[{\"id\":\"minecraft\",\"version\":\""
                + minecraftVersion + "\",\"basis\":\"测试桩\"}]}", StandardCharsets.UTF_8);
        System.setProperty(LoaderIdentity.PROPERTY, contract.toString());
        LoaderIdentity.reload();
    }

    private static String pageOf(Path directory) throws IOException {
        Path page = directory.resolve("game").resolve(CrashPage.FILE_NAME);
        assertTrue(Files.isRegularFile(page), "失败页必须写出来（失败路径的第一步就是落盘）: " + page);
        return Files.readString(page, StandardCharsets.UTF_8);
    }
}
