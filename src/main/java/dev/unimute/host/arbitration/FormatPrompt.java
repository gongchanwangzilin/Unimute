package dev.unimute.host.arbitration;

import dev.unimute.convert.LoaderClaims;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.host.ModLoaderPrompt;
import java.io.Console;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 「这个制品是哪个加载器的」——<b>真的问一次人</b>。
 *
 * <h2>为什么必须有它</h2>
 *
 * <p>{@link LoaderPipeline} 早就有 {@code usePrompt(...)} 与调用点（格式判不出来时问一次），
 * 但全仓没人装过实现，生产里永远是 {@link ModLoaderPrompt#none()}：歧义制品一律按拒处理，
 * 玩家<b>从头到尾没被问过一句</b>。这不是「我们选择拒绝」，是「我们没实现问的那一步」。
 *
 * <h2>三种结局，一个默认值都没有</h2>
 *
 * <ol>
 *   <li><b>问到了</b>：玩家选了，落盘，返回那个格式；日志一行 {@code mod-format chosen-by-prompt}；</li>
 *   <li><b>记着的</b>：这份选择文件里已有同一个现场的记录（文件名 + 描述符清单 + 候选完全相同），
 *       直接返回，不再问——日志一行 {@code mod-format recalled}；</li>
 *   <li><b>没人可问</b>：没有终端（命令行、无人值守、CI）或玩家留空/输入读不懂，
 *       返回空 → 上游按拒处理。日志一行 {@code mod-format nobody-to-ask} 或 {@code cancelled}，
 *       把「没人可问」与「问了但没答」分开写。</li>
 * </ol>
 *
 * <p><b>不许替玩家挑一个格式。</b>默认值在这里比拒绝更糟：挑错就是把这个制品按错误的加载器转换，
 * 症状会出现在很远的地方（缺类、错方法），而玩家以为自己只是装了个模组。
 *
 * <h2>存在哪一份</h2>
 *
 * <p>与冲突仲裁同一份文件（{@code <mods 根的上一级>/config/unimute/conflict-choices.json}），
 * 用同一套指纹与原子写盘（{@link ArbitrationChoices}）。不另造第二份：「玩家做过的选择」只有一处，
 * 否则某一天两份会给出两个答案，而没人说得清哪个算数。
 *
 * <h2>装配</h2>
 *
 * <p>装配处调用 {@code FormatPrompt.installOn(pipeline, modsRoot, out)} 一行即可；本类不改
 * {@link LoaderPipeline} 的任何签名。
 *
 * <h2>谁能问人，谁不能</h2>
 *
 * <p><b>问人的出口只在玩家启动路径上</b>——{@code LoaderMain}（计划 / CLI）与 {@code HostLauncher} 的接缝。
 * <b>trace 内核不问人</b>：{@code RuntimeKernel} 的契约是「同一输入两次 trace 逐字节相同」
 * （CLS-018 / CLS-019 / CLS-020），而一次人工选择正好是「同一输入、不同输出」，装上它就把 trace 变成
 * 非纯函数、把那条条款悄悄废掉。所以那边的歧义按 {@code Refusals.MOD_METADATA_AMBIGUOUS} 拒，
 * 日志写明「trace 模式不问人」。
 *
 * <p>这一句是写给下一手的：类注释若把三处并列成同一件事，照着 javadoc「补齐第三处」的那一补，
 * 就会把可复现的 trace 换成一次人的点击，而且没有任何用例会红。
 */
public final class FormatPrompt implements ModLoaderPrompt {

    /** 选择文件里的 {@code kind}。仲裁的结论用枚举名，这里用固定串——格式选择不是一条仲裁结论。 */
    public static final String KIND = "MOD_FORMAT";

    /**
     * 把「问一次人」装到一条装配线上。<b>只给玩家启动路径</b>（{@code LoaderMain} / {@code HostLauncher}）；
     * {@code RuntimeKernel} 不装——trace 必须同一输入两次逐字节相同，问人会让它不可复现，理由见类注释。
     */
    public static void installOn(LoaderPipeline pipeline, Path modsRoot, PrintStream out) {
        pipeline.usePrompt(forLaunch(modsRoot, out));
    }

    /** 生产形态：选择文件按 {@link LaunchArbitration} 的约定推导，终端取进程控制台。 */
    public static FormatPrompt forLaunch(Path modsRoot, PrintStream out) {
        return new FormatPrompt(choicesFileFor(modsRoot), out, Terminal.system());
    }

    /**
     * 选择文件位置：{@code <mods 根>/../config/unimute/conflict-choices.json}。
     *
     * <p>与 {@code LoaderMain} 里仲裁用的那一份是同一条约定；推导只留这一处，
     * 两处各算一遍迟早会算出两个目录（一个带 {@code ..} 没归一、一个归一了）。
     */
    public static Path choicesFileFor(Path modsRoot) {
        Path root = modsRoot.toAbsolutePath().normalize();
        Path base = root.getParent() == null ? root : root.getParent();
        return base.resolve("config").resolve("unimute").resolve(LaunchArbitration.CHOICES_FILE);
    }

    /** 终端：有没有、以及读一行。抽出来是为了让两个分支在任何平台上都能测（CREW §12：测试不许按平台 skip）。 */
    public interface Terminal {

        /** 有没有人可以问。没有就是没有——不拿 stdin 已被重定向当「有人」。 */
        boolean attached();

        /** 读一行；玩家直接回车是空串（＝不选）。 */
        Optional<String> readLine(String prompt);

        /** 进程控制台。{@code System.console() == null}（无终端 / 被重定向）时 {@code attached()} 为假。 */
        static Terminal system() {
            Console console = System.console();
            return new Terminal() {
                @Override
                public boolean attached() {
                    return console != null;
                }

                @Override
                public Optional<String> readLine(String prompt) {
                    if (console == null) {
                        return Optional.empty();
                    }
                    return Optional.ofNullable(console.readLine("%s", prompt)).map(String::strip);
                }
            };
        }
    }

    private final Path choicesFile;
    private final PrintStream out;
    private final Terminal terminal;

    public FormatPrompt(Path choicesFile, PrintStream out, Terminal terminal) {
        this.choicesFile = choicesFile;
        this.out = out;
        this.terminal = terminal;
    }

    @Override
    public Optional<LoaderClaims.Format> ask(ModLoaderPrompt.Question question) {
        String key = fingerprintOf(question);
        Optional<LoaderClaims.Format> remembered = recalled(key, question);
        if (remembered.isPresent()) {
            return remembered;
        }
        if (question.candidates().isEmpty()) {
            out.println("mod-format no-candidates file=" + question.fileName()
                    + " => 按拒处理（一个问题都没有，问也问不出东西）");
            return Optional.empty();
        }
        out.println(question.line());
        if (!terminal.attached()) {
            out.println("mod-format nobody-to-ask file=" + question.fileName() + " candidates=" + labels(question)
                    + " => 按拒处理（没有终端可问；我们不替你选格式）");
            return Optional.empty();
        }
        for (int index = 0; index < question.candidates().size(); index++) {
            out.println("  [" + (index + 1) + "] " + question.candidates().get(index).label());
        }
        Optional<String> typed = terminal.readLine(
                "format for " + question.fileName() + " [1-" + question.candidates().size()
                        + ", empty = do not load] > ");
        return answered(key, question, typed);
    }

    /** 上次的同现场记录。记的格式不在这次候选里就重问——那不是同一个问题。 */
    private Optional<LoaderClaims.Format> recalled(String key, ModLoaderPrompt.Question question) {
        Optional<ArbitrationChoices.Choice> stored = ArbitrationChoices.load(choicesFile).find(key);
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        Optional<LoaderClaims.Format> format = formatOf(stored.get(), question);
        if (format.isEmpty()) {
            out.println("mod-format recall-ignored file=" + question.fileName() + " chose=" + stored.get().chose()
                    + " candidates=" + labels(question) + "：记下的格式这次不在候选里，重新问");
            return Optional.empty();
        }
        out.println("mod-format recalled file=" + question.fileName() + " format=" + format.get().label()
                + " decidedAt=" + stored.get().decidedAt() + " file.choices=" + choicesFile);
        return format;
    }

    /** 玩家给了什么：一个合法下标才算答了；空串是取消，读不懂是不懂——两者都按拒处理并各留一行。 */
    private Optional<LoaderClaims.Format> answered(
            String key, ModLoaderPrompt.Question question, Optional<String> typed) {
        if (typed.isEmpty() || typed.get().isBlank()) {
            out.println("mod-format cancelled file=" + question.fileName()
                    + " => 按拒处理（玩家没选；我们不替你选格式）");
            return Optional.empty();
        }
        int index;
        try {
            index = Integer.parseInt(typed.get().strip());
        } catch (NumberFormatException notANumber) {
            out.println("mod-format unreadable-answer file=" + question.fileName() + " answer=" + typed.get()
                    + " => 按拒处理（读不懂这条输入，不猜）");
            return Optional.empty();
        }
        if (index < 1 || index > question.candidates().size()) {
            out.println("mod-format out-of-range file=" + question.fileName() + " answer=" + index
                    + " candidates=" + labels(question) + " => 按拒处理（越界不折成第一项）");
            return Optional.empty();
        }
        LoaderClaims.Format chosen = question.candidates().get(index - 1);
        record(key, question, chosen);
        out.println("mod-format chosen-by-prompt file=" + question.fileName() + " format=" + chosen.label()
                + " file.choices=" + choicesFile + "（下次启动按这条记录走，不再问）");
        return Optional.of(chosen);
    }

    private static Optional<LoaderClaims.Format> formatOf(
            ArbitrationChoices.Choice stored, ModLoaderPrompt.Question question) {
        for (LoaderClaims.Format candidate : question.candidates()) {
            if (candidate.label().equalsIgnoreCase(stored.chose())) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /**
     * 这条问题的指纹：文件名 + 描述符清单 + 候选集合。
     *
     * <p>只绑文件名会让「同一个文件名换了内容」沿用旧选择；只绑描述符又会在同一制品的两次启动间漂移。
     * 三样都在同一个现场才算同一个问题。
     */
    private static String fingerprintOf(ModLoaderPrompt.Question question) {
        StringBuilder canonical = new StringBuilder(KIND).append('|').append(question.fileName()).append('|');
        question.descriptors().forEach(descriptor -> canonical.append(descriptor).append(';'));
        canonical.append('|');
        question.candidates().forEach(candidate -> canonical.append(candidate.name()).append(','));
        return CompatFamilies.sha256Hex(canonical.toString()).substring(0, 16);
    }

    private static String labels(ModLoaderPrompt.Question question) {
        StringBuilder joined = new StringBuilder();
        for (LoaderClaims.Format candidate : question.candidates()) {
            if (joined.length() > 0) {
                joined.append(',');
            }
            joined.append(candidate.label());
        }
        return joined.toString();
    }

    /**
     * 落盘失败时不许假装存下来了。
     *
     * <p>接口方法没有受检异常，所以把 IO 失败包成 {@link UncheckedIOException} 让启动停下——
     * 「玩家以为选过了、下次又被问一遍」比一次显式失败更难查，而 {@link ArbitrationChoices} 的约定
     * 就是写不进去要说出来。
     */
    private void record(String key, ModLoaderPrompt.Question question, LoaderClaims.Format chosen) {
        ArbitrationChoices.Choice choice = new ArbitrationChoices.Choice(
                key,
                KIND,
                question.fileName(),
                chosen.label(),
                "mod format " + chosen.label(),
                "",
                Instant.now().toString(),
                List.of());
        try {
            ArbitrationChoices.record(choicesFile, choice);
        } catch (IOException failed) {
            throw new UncheckedIOException(
                    "这次的格式选择记不下来（" + choicesFile + "）：" + failed.getMessage()
                            + "——写不进去就停下，而不是假装记住了",
                    failed);
        }
    }
}
