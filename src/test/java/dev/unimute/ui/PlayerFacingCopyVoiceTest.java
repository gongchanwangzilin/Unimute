package dev.unimute.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 玩家读得到的文案只许用第三方口吻：主语只能是「加载器」「模组」「游戏」。
 *
 * <h2>为什么要有这道闸门</h2>
 *
 * <p>面向玩家的字符串里出现「我们 / 我方 / 咱们 / 本宿主」，读的人会把它当成一个说话的人在解释自己，
 * 而不是一个产品在陈述事实；归因也会跟着滑向「我们没做到」这类自我指涉，最后与「这是模组的问题」
 * 混成一句没有主语的话。2026-12-06 用户定下口吻规则，这条用例就是它的执行器：<b>命中即失败，并点名</b>
 * （哪个文件、哪一行、哪个词、原文是什么），不给「看起来还行」留解释空间。
 *
 * <p>内部 javadoc 与注释不受限——它们是写给开发者的，闸门在取字面量之前就把注释剥掉了。
 * 英文同样是玩家文案（早期屏幕只有 ASCII 表），所以 {@code we / our / us / ours} 一并算第一人称。
 *
 * <h2>扫哪些字面量</h2>
 *
 * <p>{@link #SURFACE_FILES} 是玩家可见面的<b>完整清单</b>：启动摘要（{@code LoaderMain} 的四个产出方法，
 * 按方法体取）、Mods 屏、失败/崩溃页、缺口提示那一行。新增一个上屏类却没加进清单，
 * 这条闸门管不到——所以清单本身就是这份文件的一半内容。
 *
 * <h2>界线：玩家门面 vs 证据文本（2026-12-06 主导者裁定）</h2>
 *
 * <p>这道闸门只管<b>玩家门面</b>：屏幕上印的字、玩家会截图贴出去的那一页、启动摘要的标题与状态词。
 * `host/**` 里另有约百处第一人称活<b>证据文本</b>里——缺口明细、异常消息、`--dump-*` 的 reason、
 * 崩溃记录正文。它们不是门面，是给开发者排障用的原始事实，而且其中若干条被冻结用例直接钉住；
 * 按口吻规则去改它们，等于拿一份排障证据去迁就一句语气，收益为零、风险是把证据改坏。
 *
 * <p>所以判据是<b>「谁会读它」</b>：玩家读 → 进本闸门的清单；开发者读 → 不进，也不许因为本闸门红了
 * 就顺手把 `host/**` 整包改一遍。要把某个证据文本升格成玩家文案，先把它的落点写进本文件的清单。
 */
class PlayerFacingCopyVoiceTest {

    /** 中文第一人称：用户点名的四个词，一个都不许出现在玩家文案里。 */
    private static final List<String> BANNED_CHINESE = List.of("我们", "我方", "咱们", "本宿主");

    /** 英文第一人称：早期屏幕只有英文表，所以这一半同样要扫。 */
    private static final Pattern BANNED_ENGLISH =
            Pattern.compile("\\b(we|our|us|ours)\\b", Pattern.CASE_INSENSITIVE);

    /** 玩家可见面的整份类：这些文件里的字符串字面量全部上屏或直接进玩家那一页。 */
    private static final List<String> SURFACE_FILES = List.of(
            "src/main/java/dev/unimute/host/builtin/LoadOutcomeModel.java",
            "src/main/java/dev/unimute/host/builtin/ModsScreen.java",
            "src/main/java/dev/unimute/host/builtin/ModsButton.java",
            "src/main/java/dev/unimute/host/builtin/SplashStatus.java",
            "src/main/java/dev/unimute/report/GapNotice.java",
            "src/main/java/dev/unimute/report/Buckets.java",
            "src/main/java/dev/unimute/report/CrashPage.java",
            "src/main/java/dev/unimute/report/ModListPage.java",
            "src/main/java/dev/unimute/report/DependencyHints.java",
            "src/main/java/dev/unimute/report/ResourceOverlay.java",
            "src/main/java/dev/unimute/boot/ui/SplashText.java",
            "src/main/java/dev/unimute/boot/ui/SplashMods.java",
            "src/main/java/dev/unimute/boot/ui/SplashTerminal.java",
            "src/main/java/dev/unimute/boot/ui/BootFailure.java",
            "src/main/java/dev/unimute/boot/ui/BootFailureWindow.java");

    /**
     * 启动摘要的三个产出方法：{@code LoaderMain} 整个类里有大量开发者日志（那些不受口吻规则约束），
     * 所以这一半按方法体取字面量，而不是按文件。
     */
    private static final List<String> SUMMARY_METHODS = List.of(
            "private static void printGaveUp(",
            "private static void printPlanned(",
            "private static Integer arbitrate(",
            "static void requireSelfConsistentTrace(");

    @Test
    void playerFacingSurfacesSpeakInThirdPerson() throws IOException {
        List<String> offenders = new ArrayList<>();
        int literals = 0;
        int files = 0;
        for (String relative : SURFACE_FILES) {
            String source = Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
            files++;
            List<String> scanned = literals(source);
            literals += scanned.size();
            for (String violation : scan(source)) {
                offenders.add(relative + ":" + violation);
            }
        }
        String loaderMain = Files.readString(
                sourceRoot().resolve("dev/unimute/host/LoaderMain.java"), StandardCharsets.UTF_8);
        for (String method : SUMMARY_METHODS) {
            String body = methodBody(loaderMain, method);
            files++;
            List<String> scanned = literals(body);
            literals += scanned.size();
            assertFalse(scanned.isEmpty(),
                    "启动摘要的方法体没取到字面量（" + method + "）：闸门扫了 0 条等于没验，取方法体的判据要修");
            for (String violation : scan(body)) {
                offenders.add("src/main/java/dev/unimute/host/LoaderMain.java " + method + " → " + violation);
            }
        }
        assertTrue(files >= SURFACE_FILES.size() + SUMMARY_METHODS.size(),
                "扫过的面少于清单：闸门少扫了文件就等于少了一层保护");
        assertTrue(literals >= 100, "扫到的字面量只有 " + literals + " 条，判据大概取错了位置");
        assertTrue(offenders.isEmpty(), "玩家文案里出现了第一人称（主语只能是加载器/模组/游戏）：\n  "
                + String.join("\n  ", offenders));
    }

    /**
     * 反例：判据在两种语言上都必须真的能命中——只有正例的闸门通常是从没触发过的那个方向。
     *
     * <p>反例同时钉住三件事：中文命中、英文命中、<b>注释不算文案</b>（否则开发者写一句「我们自己」
     * 就会被闸门误伤，最后大家会去改闸门而不是改文案）。
     */
    @Test
    void theCheckerCatchesFirstPersonInBothLanguages() {
        assertTrue(scan("String line = \"我们自己没接上\";").stream().anyMatch(hit -> hit.contains("我们")),
                "中文第一人称必须被点名");
        assertTrue(scan("String line = \"we could not wire this up\";").stream()
                        .anyMatch(hit -> hit.contains("we")),
                "英文第一人称同样要命中（早期屏幕只有英文表）");
        assertTrue(scan("String line = \"our panel stays on top\";").stream().anyMatch(hit -> hit.contains("our")),
                "英文物主代词也必须命中");
        assertTrue(scan("// 我们自己没接上\nString line = \"loader does not support this yet\";").isEmpty(),
                "注释不是玩家文案：闸门必须在取字面量之前剥掉注释，不能靠「开发者不许写我们」来变绿");
        assertTrue(scan("String line = \"加载器还不支持这个注解\";").isEmpty(),
                "第三方口吻的文案不许被误伤");
    }

    /** 正例对照：同一句坏文案放在方法体里也要被点名，放在方法外不进扫描范围。 */
    @Test
    void theMethodSliceOnlyCoversTheSummaryMethods() {
        String source = "class T {\n"
                + "  private static void printGaveUp() {\n    out.println(\"本次加载我们放弃了什么\");\n  }\n"
                + "  private static void developerLog() {\n    out.println(\"我们自己看一下\");\n  }\n"
                + "}\n";
        String body = methodBody(source, "private static void printGaveUp(");
        assertTrue(scan(body).stream().anyMatch(hit -> hit.contains("我们")),
                "摘要方法体里的第一人称必须命中");
        assertFalse(methodBody(source, "private static void developerLog(").contains("printGaveUp"),
                "取方法体必须停在方法结束处，不能把相邻方法一起吞进来");
    }

    /**
     * 取一段 Java 源码里的字符串字面量（注释先剥掉）。
     *
     * @return 每条 {@code 行号: 命中词: 原文}
     */
    static List<String> scan(String source) {
        String stripped = stripComments(source);
        List<String> hits = new ArrayList<>();
        Matcher literal = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(stripped);
        while (literal.find()) {
            String value = literal.group(1);
            for (String banned : BANNED_CHINESE) {
                if (value.contains(banned)) {
                    hits.add(lineOf(stripped, literal.start()) + ": " + banned + ": " + value);
                }
            }
            Matcher english = BANNED_ENGLISH.matcher(value);
            while (english.find()) {
                hits.add(lineOf(stripped, literal.start()) + ": " + english.group(1) + ": " + value);
            }
        }
        return hits;
    }

    /** 字面量条数：扫了 0 条的地方不许算通过。 */
    static List<String> literals(String source) {
        String stripped = stripComments(source);
        List<String> all = new ArrayList<>();
        Matcher literal = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(stripped);
        while (literal.find()) {
            all.add(literal.group(1));
        }
        return all;
    }

    /** 行号：从开头数换行，给人看的定位用（1 起）。 */
    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int index = 0; index < offset && index < text.length(); index++) {
            if (text.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }

    /**
     * 剥注释：{@code //} 到行尾、{@code /* … *}{@code /} 整段。字符串里的注释符号不动——
     * 这个状态机同时认字符串，否则 {@code "http://"} 这类会被当成注释开头，把后面的字面量一起吃掉。
     */
    static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int index = 0;
        while (index < source.length()) {
            char current = source.charAt(index);
            if (current == '"') {
                int end = index + 1;
                while (end < source.length()) {
                    char inside = source.charAt(end);
                    if (inside == '\\') {
                        end += 2;
                        continue;
                    }
                    if (inside == '"') {
                        end++;
                        break;
                    }
                    end++;
                }
                out.append(source, index, Math.min(end, source.length()));
                index = Math.min(end, source.length());
            } else if (current == '/' && index + 1 < source.length() && source.charAt(index + 1) == '/') {
                int end = source.indexOf('\n', index);
                index = end < 0 ? source.length() : end;
            } else if (current == '/' && index + 1 < source.length() && source.charAt(index + 1) == '*') {
                int end = source.indexOf("*/", index + 2);
                // 注释里的换行保留：行号是这条闸门的定位手段，吃掉了就对不上文件。
                for (int scan = index; scan < (end < 0 ? source.length() : end); scan++) {
                    if (source.charAt(scan) == '\n') {
                        out.append('\n');
                    }
                }
                index = end < 0 ? source.length() : end + 2;
            } else {
                out.append(current);
                index++;
            }
        }
        return out.toString();
    }

    /** 取一个方法的方法体（含签名行），按花括号配平收尾。找不到就抛：静默返回空串等于闸门空转。 */
    static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) {
            throw new IllegalStateException("找不到方法签名（" + signature + "）：闸门的取法要跟着代码结构改，"
                    + "不许把「找不到」当成「没有问题」");
        }
        int open = source.indexOf('{', start);
        if (open < 0) {
            throw new IllegalStateException("方法签名后面没有方法体（" + signature + "）");
        }
        int depth = 0;
        for (int index = open; index < source.length(); index++) {
            char current = source.charAt(index);
            if (current == '{') {
                depth++;
            } else if (current == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(start, index + 1);
                }
            }
        }
        throw new IllegalStateException("方法体没有闭合（" + signature + "）");
    }

    /** {@code src/main/java}：从工作目录往上找，找不到就明确失败，不许把「扫不到」当成通过。 */
    private static Path sourceRoot() {
        return repoRoot().resolve("src").resolve("main").resolve("java");
    }

    /** 仓库根：清单里的是仓库相对路径，找根与找 {@code src/main/java} 是同一件事。 */
    private static Path repoRoot() {
        for (Path candidate = Path.of("").toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("src").resolve("main").resolve("java"))) {
                return candidate;
            }
        }
        throw new IllegalStateException("找不到 src/main/java（工作目录 " + Path.of("").toAbsolutePath() + "）");
    }
}
