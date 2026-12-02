package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.LoaderClaims;
import dev.unimute.host.ModLoaderPrompt;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「格式判不出来时问一次人」的三条路：问到 / 记着的 / 没人可问。
 *
 * <p>第三条是这次要修的病根：{@code ModLoaderPrompt.none()} 在那条路上**什么也不说**，
 * 玩家看到的是「这个模组加载不了」，而真相是「没人问过你」。所以两条拒路都必须留下可读的一行。
 */
class FormatPromptTest {

    /** 假终端：按脚本吐行，并记下被问了几次。 */
    private static final class ScriptedTerminal implements FormatPrompt.Terminal {

        private final Deque<String> answers = new ArrayDeque<>();
        private final boolean attached;
        private int asks;

        ScriptedTerminal(boolean attached, String... scripted) {
            this.attached = attached;
            for (String answer : scripted) {
                answers.add(answer);
            }
        }

        @Override
        public boolean attached() {
            return attached;
        }

        @Override
        public Optional<String> readLine(String prompt) {
            asks++;
            return Optional.ofNullable(answers.poll());
        }
    }

    private static ModLoaderPrompt.Question question(String fileName, List<String> descriptors,
            LoaderClaims.Format... candidates) {
        return new ModLoaderPrompt.Question(fileName, "examplemod", "", "", "",
                descriptors, List.of(candidates));
    }

    private static Path tempChoices(Path dir) {
        return dir.resolve("config").resolve("unimute").resolve("conflict-choices.json");
    }

    @Test
    void asksOnceAndRemembersAcrossLaunches(@TempDir Path dir) throws Exception {
        Path choices = tempChoices(dir);
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(log, true, StandardCharsets.UTF_8);
        ScriptedTerminal terminal = new ScriptedTerminal(true, "2");
        FormatPrompt prompt = new FormatPrompt(choices, out, terminal);
        ModLoaderPrompt.Question asked = question("yacl-3.6.6.jar",
                List.of("fabric.mod.json (claims fabric)", "META-INF/neoforge.mods.toml (claims neoforge)"),
                LoaderClaims.Format.FABRIC, LoaderClaims.Format.NEOFORGE);

        Optional<LoaderClaims.Format> answer = prompt.ask(asked);

        assertEquals(Optional.of(LoaderClaims.Format.NEOFORGE), answer, "玩家选的第二个就是答案");
        assertEquals(1, terminal.asks, "问一次只读一行");
        String first = log.toString(StandardCharsets.UTF_8);
        assertTrue(first.contains("mod-format chosen-by-prompt file=yacl-3.6.6.jar format=neoforge"), first);
        assertTrue(Files.isRegularFile(choices), "选择要落盘到与仲裁同一份文件：" + choices);

        ByteArrayOutputStream secondLog = new ByteArrayOutputStream();
        ScriptedTerminal mustNotBeAsked = new ScriptedTerminal(true);
        FormatPrompt nextLaunch =
                new FormatPrompt(choices, new PrintStream(secondLog, true, StandardCharsets.UTF_8), mustNotBeAsked);

        Optional<LoaderClaims.Format> remembered = nextLaunch.ask(asked);

        assertEquals(Optional.of(LoaderClaims.Format.NEOFORGE), remembered, "同一个现场直接按记录走");
        assertEquals(0, mustNotBeAsked.asks, "记着的现场不该再问第二遍");
        assertTrue(secondLog.toString(StandardCharsets.UTF_8).contains("mod-format recalled"),
                secondLog.toString(StandardCharsets.UTF_8));
    }

    @Test
    void noTerminalRefusesAndSaysNobodyToAsk(@TempDir Path dir) {
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(log, true, StandardCharsets.UTF_8);
        FormatPrompt prompt = new FormatPrompt(tempChoices(dir), out, new ScriptedTerminal(false));

        Optional<LoaderClaims.Format> answer = prompt.ask(question("ambiguous.jar",
                List.of("fabric.mod.json (claims fabric)", "META-INF/mods.toml (claims forge)"),
                LoaderClaims.Format.FABRIC, LoaderClaims.Format.FORGE));

        assertTrue(answer.isEmpty(), "没人可问时不许替玩家挑一个格式");
        String printed = log.toString(StandardCharsets.UTF_8);
        assertTrue(printed.contains("mod-format nobody-to-ask file=ambiguous.jar"), printed);
        assertTrue(printed.contains("按拒处理"), "要写出结局，而不只是记一句被问过：" + printed);
        assertFalse(printed.contains("chosen-by-prompt"), "没问到就不许出现「选好了」那一行：" + printed);
    }

    @Test
    void emptyOrUnreadableAnswerRefusesInsteadOfFoldingIntoTheFirstOption(@TempDir Path dir) {
        for (String answer : List.of("", "two", "0", "3")) {
            ByteArrayOutputStream log = new ByteArrayOutputStream();
            PrintStream out = new PrintStream(log, true, StandardCharsets.UTF_8);
            FormatPrompt prompt = new FormatPrompt(tempChoices(dir.resolve(answer.isEmpty() ? "empty" : answer)),
                    out, new ScriptedTerminal(true, answer));

            Optional<LoaderClaims.Format> decided = prompt.ask(question("ambiguous.jar",
                    List.of("fabric.mod.json (claims fabric)", "META-INF/mods.toml (claims forge)"),
                    LoaderClaims.Format.FABRIC, LoaderClaims.Format.FORGE));

            assertTrue(decided.isEmpty(), "「没选」和「读不懂」都不许折成第一项，输入=" + answer);
        }
    }

    @Test
    void recordedFormatThatIsNotACandidateIsReasked(@TempDir Path dir) throws Exception {
        Path choices = tempChoices(dir);
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(log, true, StandardCharsets.UTF_8);
        ScriptedTerminal terminal = new ScriptedTerminal(true, "1");
        FormatPrompt prompt = new FormatPrompt(choices, out, terminal);
        ModLoaderPrompt.Question asked = question("x.jar", List.of("a"), LoaderClaims.Format.FABRIC);

        assertEquals(Optional.of(LoaderClaims.Format.FABRIC), prompt.ask(asked));

        ByteArrayOutputStream secondLog = new ByteArrayOutputStream();
        FormatPrompt shifted = new FormatPrompt(choices,
                new PrintStream(secondLog, true, StandardCharsets.UTF_8), new ScriptedTerminal(false));
        Optional<LoaderClaims.Format> answer = shifted.ask(question("x.jar", List.of("b"),
                LoaderClaims.Format.NEOFORGE));

        assertTrue(answer.isEmpty(), "描述符换了、候选也换了，就不是同一个问题：不许沿用旧记录");
        assertFalse(secondLog.toString(StandardCharsets.UTF_8).contains("recalled"),
                secondLog.toString(StandardCharsets.UTF_8));
    }

    @Test
    void choicesFileSitsBesideModsRootLikeTheArbitrationOne(@TempDir Path dir) {
        Path modsRoot = dir.resolve("profiles").resolve("unimute").resolve("mods");

        assertEquals(dir.resolve("profiles").resolve("unimute").resolve("config").resolve("unimute")
                .resolve(LaunchArbitration.CHOICES_FILE).toAbsolutePath().normalize(),
                FormatPrompt.choicesFileFor(modsRoot).toAbsolutePath().normalize(),
                "与 LoaderMain 给仲裁算的是同一份文件，不许算出第二个目录");
    }

    @Test
    void unreadableChoicesFileStopsInsteadOfPretendingNothingWasChosen(@TempDir Path dir) throws Exception {
        Path choices = tempChoices(dir);
        Files.createDirectories(choices.getParent());
        Files.writeString(choices, "{ this is not json", StandardCharsets.UTF_8);
        FormatPrompt prompt = new FormatPrompt(choices,
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                new ScriptedTerminal(true, "1"));

        assertThrows(IllegalStateException.class, () -> prompt.ask(
                        question("x.jar", List.of("a"), LoaderClaims.Format.FABRIC)),
                "文件坏了要说出来并给出修法，不许静默当成「没选过」再问一遍");
    }
}
