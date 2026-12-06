package dev.unimute.boot.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import dev.unimute.boot.BuildStamp;
import dev.unimute.failure.LoadReport;
import dev.unimute.host.ClientBrand;
import dev.unimute.host.shims.LoaderIdentity;
import dev.unimute.report.CrashPage;

/**
 * 启动前失败的证据（XKX-18）：<b>先落到盘上，再让人看见</b>。
 *
 * <p>为什么这件事必须由启动侧做：{@code GAME_MAIN_THREW} 发生在客户端主类的第一帧里，
 * 那一刻游戏的窗口、日志、注册表全都还没建起来——实测那一轮 {@code run-pcl2/logs/latest.log} 是
 * <b>0 字节</b>，退出码 1，界面上什么也没有。用户看到的只是「点了启动，什么都没发生」。
 *
 * <p>所以终局的证据按这个顺序产生，顺序本身就是规矩：
 * <ol>
 *   <li>崩溃记录（{@code crash-reports/unimute-boot-<时间>.txt}）——带码、明细、环境与<b>完整栈</b>；</li>
 *   <li>装载报告（{@code unimute-report.json}）——宿主没走到写它那一步时补一份最小的，
 *       已经存在就<b>一个字节都不动</b>（一份报告只有一个产出方）；</li>
 *   <li>失败页（{@link BootFailureWindow}）——结论一行、首帧、两个路径、一个关闭按钮。</li>
 * </ol>
 *
 * <p>这一层不依赖 LWJGL：它只用 JDK 自带的文件 API 与 AWT，原因是上面那个理由——
 * 它专门出现在 GL 还没初始化的时候。
 */
public final class BootFailure {

    /** 自动化跑的时候自动关页的毫秒数；不设就是等用户点「关闭」。 */
    public static final String HOLD_PROPERTY = "unimute.failure.hold";

    /** 装载报告的固定文件名：宿主写、启动侧补、界面读的同一份。 */
    public static final String REPORT_FILE = "unimute-report.json";

    /** 崩溃记录目录名：与原版 {@code crash-reports} 并列，我们的记录用文件名前缀区分。 */
    static final String CRASH_DIRECTORY = "crash-reports";

    /** 结论里理由部分的最大长度：一行装得下，栈不进界面。 */
    private static final int DETAIL_LIMIT = 160;

    /** 首帧最多显示几帧：用户要的是「炸在哪」，不是栈。 */
    private static final int FRAME_ROWS = 3;

    /** 首帧里一行最多留多少字符：明细只有一行时，栈的位置在行尾，截太短等于把证据删掉。 */
    private static final int FRAME_LENGTH = 400;

    /** 判定界面上能不能画中文的探针串：覆盖本页与启动窗口用到的字。 */

    private static final String NEWLINE = Character.toString(10);

    /** 崩溃记录文件名里的时间戳：同一秒两页也不互相覆盖。 */
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);

    private BootFailure() {}

    /**
     * 两种终局的措辞：拒绝是「按条款没让进」，崩溃是「我们自己炸了」。
     *
     * <p>文案取自 {@link SplashText} 的同一张表——启动窗口与失败页说同一句话，两处各写一份就会在两处各错一次。
     */
    public enum Kind {

        /** 带码拒绝：证据告诉我们不该放行。 */
        REFUSED("refused"),

        /** 加载器崩溃：我们自己没预料到的失败。 */
        CRASHED("crashed");

        private final String key;

        Kind(String key) {
            this.key = key;
        }

        /** 界面文案表里的键。 */
        String textKey() {
            return key;
        }
    }

    /** 一个文件写没写成。写失败的原因必须带着——不许变成「路径留着但文件不在」。 */
    public record Written(Optional<Path> file, String note) {}

    /** 落盘结果：三个文件各自的状态。 */
    public record Evidence(Written crash, Written report, Written page) {

        /**
         * 旧形状（没有玩家页那一格）：既有的 {@code BootFailureWindowTest} 按两格构造。
         *
         * <p>留着它而不是去改那两条用例：那两条钉的是「证据写没写成、路径对不对」，
         * 与玩家页无关；改测试来适配新签名属于「为了通过而改断言」。
         * 这一格的说明写明「调用方没提供」，屏幕上不会把它当成一个写失败。
         */
        public Evidence(Written crash, Written report) {
            this(crash, report, new Written(Optional.empty(), "调用方没有提供玩家页"));
        }
    }

    /** 失败页上的全部内容。{@code code} 单独一格：码是结论里最该先被看到的部分，不许只藏在长文里。 */
    public record Page(String code, String conclusion, String firstFrame, Evidence evidence) {

        /** stdout 上的一行：证据落在哪、结论是什么，脚本按它判有没有落盘。 */
        public String statusLine() {
            return "UNIMUTE_FAILURE crash=" + pathOf(evidence.crash())
                    + " report=" + pathOf(evidence.report())
                    + " page=" + pathOf(evidence.page())
                    + " conclusion=" + conclusion;
        }

        private static String pathOf(Written written) {
            return written.file()
                    .map(file -> Files.isRegularFile(file) ? file.toString() : file + "(未生成)")
                    .orElse("未写出(" + written.note() + ")");
        }
    }

    /** 备好一页：先把证据写掉，再按证据给出结论与首帧。 */
    public static Page page(Kind kind, String code, String detail, Throwable original, Path gameDirectory) {
        SplashText text = screenText();
        return new Page(
                code,
                conclusion(text, kind, code, detail),
                firstFrame(original, detail),
                write(gameDirectory, kind, code, detail, original));
    }

    /**
     * 结论一行：措辞 + 码 + <b>完整</b>理由，一个字都不截。
     *
     * <p>启动窗口上那一行是「三秒内能读完」的摘要（{@link SplashTerminal#failureLine} 会截到 160 字），
     * 失败页不一样：它是用户唯一能读到原因的地方，页面上按宽度换行，长的也放得下。
     * 在这里截尾，等于把「哪个路径、哪个输入」这个唯一有用的信息删掉。
     */
    static String conclusion(SplashText text, Kind kind, String code, String detail) {
        String flattened = detail == null ? "" : detail.replace('\n', ' ').replace('\r', ' ').strip();
        return flattened.isEmpty()
                ? text.get(kind.textKey()) + " " + code
                : text.get(kind.textKey()) + " " + code + " · " + flattened;
    }

    /**
     * 这一屏该用哪张文案表：**一律英文**，与启动窗口同一条规矩（早期界面只许 ASCII）。
     *
     * <p>原先按「AWT 字体能不能画 CJK」在两张表之间选——那是判据问错了读者：屏幕上那几行不一定由这个
     * AWT 字体画，而 MC 的字体在资源就绪之前根本没有 CJK 字形（用户实测：早期是方框，临近加载完成才正常）。
     * 无头模式本来就该用英文（控制台可能是 GBK），现在两条路径合成一条，少一个分支就少一种不一致。
     */
    static SplashText screenText() {
        SplashText.requireAsciiEarly();
        return SplashText.EARLY;
    }

    /**
     * 接缝之外的失败落哪个码——<b>三件事不许合并成一个码</b>（XKX-18 归因）。
     *
     * <p>玩家看到的东西完全不同，所以分类必须先于措辞：
     * <ul>
     *   <li><b>输入坏</b>（路径读不到、jar 读不出）：由 {@code BootRefusal} / {@code LaunchRefused} 自己带码上来，
     *       这句话只说「你给的东西有问题」，用户能修；</li>
     *   <li><b>我们自己的前提坏了</b>（{@code Objects.requireNonNull} 被递了 null、状态机走到不可能的状态）：
     *       那是 {@code INTERNAL_DEFECT}——我们自己的缺陷，要请用户把报告交给我们；</li>
     *   <li><b>宿主类加载器建不起来</b>（{@code LinkageError} 一类，字节读不出、类定义失败）：
     *       {@code HOST_LOADER_UNRESOLVED}。</li>
     * </ul>
     *
     * <p>实测踩过：{@code IntermediaryNames.load} 里的 {@code requireNonNull(…, "tiny")} 被递了 null，
     * 窗口上写的是「加载器崩溃 HOST_LOADER_UNRESOLVED」——成因其实是我们自己的前提被破坏，
     * 按那个说法去查会一直查错方向。
     */
    public static String codeOf(Throwable broken) {
        return broken instanceof LinkageError
                ? dev.unimute.host.HostLauncher.HOST_LOADER_UNRESOLVED
                : dev.unimute.failure.CrashDiagnostic.CODE;
    }

    /** 与 {@link #codeOf} 配套的一行：说清是「谁的」问题，并把当时的输入贴出来。 */
    public static String detailOf(Throwable broken, String context) {
        return attributionOf(broken) + broken + " · " + context;
    }

    /**
     * 措辞按「用户接下来该做什么」分三类，码不变（`INTERNAL_DEFECT` / `HOST_LOADER_UNRESOLVED` 已登记）。
     *
     * <p>内存不足单列，因为它的处置与「我们自己的前提被破坏」完全不同：这一进程的堆用光了，
     * 用户能自己做的是把游戏内存调大；写成「前提被破坏」会让他把崩溃记录交上来等我们查一个不存在的缺陷。
     * 16 GB 的机器上跑带模组的 1.20.1，这是最可能的那一类失败。
     */
    private static String attributionOf(Throwable broken) {
        if (broken instanceof LinkageError) {
            return "宿主加载器相关失败: ";
        }
        return broken instanceof OutOfMemoryError
                ? "内存不足（这一进程的堆用光了，先把游戏内存调大再试）: "
                : "我们自己的前提被破坏: ";
    }

    /**
     * 三个文件各自去写；任何一个写不成，原因进 {@link Written#note()} 并打到 stdout。
     *
     * <p>第三个是<b>给玩家的一页纸</b>（{@code unimute-page.txt}）：前两个是证据（崩溃记录给人查、
     * 报告给宿主读），而玩家要贴给别人的是这一页——它先说人话，码放在括号里。
     */
    static Evidence write(Path gameDirectory, Kind kind, String code, String detail, Throwable original) {
        return new Evidence(
                writeCrash(gameDirectory, code, detail, original),
                writeReport(gameDirectory, code, detail),
                writePage(gameDirectory, kind, code, detail, original));
    }

    /**
     * 旧签名（不带 {@code kind}）：既有的 {@code BootFailureTest} 按四参调用。
     *
     * <p>语义取 {@link Kind#CRASHED}——它只被「原始异常在手」的那类调用用；产品路径一律走带
     * {@code kind} 的那一个，拒绝与崩溃在玩家页上的标题不同，不能靠默认值蒙。
     */
    static Evidence write(Path gameDirectory, String code, String detail, Throwable original) {
        return write(gameDirectory, Kind.CRASHED, code, detail, original);
    }

    /**
     * 玩家那一页：{@code <gameDir>/unimute-page.txt}。
     *
     * <p>这一层拿不到制品名（启动侧还没走到装配），所以如实写「(尚未定位到具体制品)」——
     * 那是 {@code CrashPage} 认可的取值，不猜一个看起来像模组的名字。
     */
    private static Written writePage(
            Path gameDirectory, Kind kind, String code, String detail, Throwable original) {
        String evidence = detail == null || detail.isBlank()
                ? "启动侧没有拿到更多明细；原始异常见崩溃记录"
                : detail;
        String gameVersion = declaredGameVersion();
        try {
            Path file = new CrashPage(new CrashPage.Facts(
                    ClientBrand.brand(gameVersion) + " build=" + BuildStamp.titleSuffix().replace("-", "").trim(),
                    Instant.now().toString(),
                    kind == Kind.CRASHED ? CrashPage.Outcome.CRASHED : CrashPage.Outcome.REFUSED,
                    "(尚未定位到具体制品)",
                    code,
                    "(尚未定位到具体对象)",
                    evidence,
                    List.of("首帧: " + firstFrame(original, detail)),
                    gameDirectory.resolve(REPORT_FILE).toString(),
                    kind == Kind.CRASHED ? "崩溃记录见 crash-reports/unimute-boot-*.txt" : "(没有写出)",
                    List.of("minecraft=" + gameVersion),
                    List.of("这一页由启动侧写出：装配还没开始就失败了，所以没有逐件明细")))
                    .write(gameDirectory);
            return new Written(Optional.of(file), "");
        } catch (IOException unwritable) {
            return reportDefect("玩家页写不出来: " + gameDirectory.resolve(CrashPage.FILE_NAME) + " · " + unwritable);
        }
    }

    /**
     * 目标游戏版本：唯一来源是版本声明表 {@code contracts/version-identity.json}（{@link LoaderIdentity}），
     * 这一层不写版本字面量。
     *
     * <p>为什么不在这里写 {@code 1.20.1}：版本号在仓库里只许有一处（契约表），两处各写一份，
     * 换版本时就会「页上写 1.20.1、实际加载的是别的」，而失败页正是玩家拿来贴给别人的那张纸——
     * 上面的数字必须是证据，不是誊抄。
     *
     * <p>取不到时**不抛**：这个方法本身跑在失败路径上，抛出去等于把「还有一页纸可看」变成「什么都没有」。
     * 也不编一个号——写「取不到」并点明是哪份契约，读者才不会把它当成事实。
     */
    private static String declaredGameVersion() {
        try {
            return LoaderIdentity.minecraft();
        } catch (RuntimeException unavailable) {
            reportDefect("版本声明表读不到（" + LoaderIdentity.CONTRACT + "）：失败页上的游戏版本写「取不到」，"
                    + "不编一个号 · " + unavailable.getMessage());
            return "unresolved(" + LoaderIdentity.CONTRACT + ")";
        }
    }

    private static Written writeCrash(Path gameDirectory, String code, String detail, Throwable original) {
        Path crash = gameDirectory.resolve(CRASH_DIRECTORY)
                .resolve("unimute-boot-" + STAMP.format(Instant.now()) + ".txt");
        try {
            Files.createDirectories(crash.getParent());
            Files.writeString(crash, crashBody(gameDirectory, code, detail, original), StandardCharsets.UTF_8);
            return new Written(Optional.of(crash), "");
        } catch (IOException unwritable) {
            return reportDefect("崩溃记录写不出来: " + crash + " · " + unwritable);
        }
    }

    /**
     * 装载报告：宿主已经写过就一个字节都不动，没写过才补一份最小的。
     *
     * <p>「只有产出方写」这条在报告上尤其重要：我们是启动侧，报告的正主是宿主。补的那份带
     * {@code producer=boot} 与 {@code verdict=REFUSED}，读的人不用猜它是哪一步产出的。
     */
    private static Written writeReport(Path gameDirectory, String code, String detail) {
        Path report = gameDirectory.resolve(REPORT_FILE);
        if (Files.isRegularFile(report)) {
            return new Written(Optional.of(report), "宿主已写出报告，未覆盖");
        }
        try {
            Files.createDirectories(gameDirectory);
            new ObjectMapper().writeValue(report.toFile(), minimalReport(code, detail));
            return new Written(Optional.of(report), "本次装载没走到写报告，已写最小报告");
        } catch (IOException unwritable) {
            return reportDefect("装载报告写不出来: " + report + " · " + unwritable);
        }
    }

    /** 最小报告：只写我们已经知道的事实，模组条目为空数组——没有模组被处理过，就不假装处理过。 */
    private static ObjectNode minimalReport(String code, String detail) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        root.put("reportVersion", 1);
        // 最小报告也要带 run 身份：读方按「哪个进程写的」判本轮，缺这个字段的报告会被读成上一轮的。
        LoadReport.putRunIdentity(root);
        root.put("producer", "boot");
        root.put("verdict", "REFUSED");
        root.put("code", code);
        root.put("detail", detail);
        ObjectNode failure = root.putObject("bootFailure");
        failure.put("code", code);
        failure.put("detail", detail);
        root.putArray("artifacts");
        return root;
    }

    /** 崩溃记录正文：给人看，也给下一次排查用——所以带环境，且栈一个字都不截。 */
    private static String crashBody(Path gameDirectory, String code, String detail, Throwable original) {
        return "unimute 启动失败记录" + NEWLINE
                + "码: " + code + NEWLINE
                + "明细: " + detail + NEWLINE
                + "游戏目录: " + gameDirectory.toAbsolutePath() + NEWLINE
                + "java: " + System.getProperty("java.version") + " " + System.getProperty("java.vm.name") + NEWLINE
                + "系统: " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " " + System.getProperty("os.arch") + NEWLINE
                + "时间: " + Instant.now() + NEWLINE
                + "首帧:" + NEWLINE + firstFrame(original, detail) + NEWLINE
                + "堆栈:" + NEWLINE + stackOf(original);
    }

    /** 原始异常一个都不许吞：有栈就整段抄进记录。 */
    private static String stackOf(Throwable original) {
        if (original == null) {
            return "(没有原始异常；上面的明细就是全部证据)" + NEWLINE;
        }
        StringWriter text = new StringWriter();
        original.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    /**
     * 整条原因链，外层在前、<b>最内层在最后</b>。整个类里只有这一处走 cause 链。
     *
     * <p>循环引用（自定义 {@code initCause} 能造出来）在这里截断并留痕，不靠调用方各自设防。
     */
    static java.util.List<Throwable> causeChain(Throwable original) {
        java.util.List<Throwable> chain = new java.util.ArrayList<>();
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Throwable layer = original;
        while (layer != null && seen.add(layer)) {
            chain.add(layer);
            layer = layer.getCause();
        }
        return chain;
    }

    /**
     * 首帧：<b>整条原因链一层都不许省</b>（外层 → 最内层），每层至多 {@link #FRAME_ROWS} 帧。
     *
     * <p>为什么必须走到最深：主导者裁定「模组的类初始化失败不许穿到 {@code Main.main}，只能记成能力缺口」，
     * 而这条裁定要能执行，前提是日志能分清两种失败——外层 {@code ExceptionInInitializerError: 某某初始化失败}
     * 与最内层 {@code NoClassDefFoundError: …/VertexSorters}。只印一层时，这两种在日志上长得一模一样：
     * 同一个现象、两种归因，一条记缺口、一条记崩溃，裁定就成了空话。
     *
     * <p>整段栈仍不进界面：每层三段，够看出「炸在哪」；完整栈在崩溃记录里。这不是丢证据，是把证据放到该在的地方。
     */
    static String firstFrame(Throwable original, String detail) {
        if (original == null) {
            String[] rows = detail == null ? new String[0] : detail.split("\\R");
            StringBuilder frame = new StringBuilder();
            for (int index = 0; index < Math.min(FRAME_ROWS, rows.length); index++) {
                String row = rows[index].strip();
                if (index > 0) {
                    frame.append(NEWLINE);
                }
                frame.append(row.length() > FRAME_LENGTH ? row.substring(0, FRAME_LENGTH) + "…" : row);
            }
            return frame.length() == 0 ? "(明细为空：这一条没有携带证据，需要复查产出点)" : frame.toString();
        }
        java.util.List<Throwable> chain = causeChain(original);
        // 最后一层的 cause 非空却没被跟下去，只可能是它已经在这条链上出现过（循环引用）。
        boolean cycles = chain.get(chain.size() - 1).getCause() != null;
        StringBuilder frame = new StringBuilder();
        for (int depth = 0; depth < chain.size(); depth++) {
            if (depth > 0) {
                frame.append(NEWLINE).append("Caused by: ");
            }
            Throwable layer = chain.get(depth);
            frame.append(layer);
            StackTraceElement[] trace = layer.getStackTrace();
            for (int index = 0; index < Math.min(FRAME_ROWS, trace.length); index++) {
                frame.append(NEWLINE).append("    at ").append(trace[index]);
            }
        }
        if (cycles) {
            frame.append(NEWLINE).append("(原因链在此处循环引用，已在第 ").append(chain.size()).append(" 层停下)");
        }
        return frame.toString();
    }

    /**
     * 最内层那一行——给机器读的 {@code UNIMUTE_CRASH … first-frame=} 用。
     *
     * <p>它必须是<b>最深</b>那一层（例如 {@code NoClassDefFoundError: …/VertexSorters}），不是外层那个
     * 「某某初始化失败」：外层那行两种失败共用，拿它归因等于没归因。取的是 {@link #causeChain} 的最后一个，
     * 与界面上那条链同一份判断，不另算一份。
     */
    public static String deepestLine(Throwable original, String detail) {
        if (original == null) {
            String text = detail == null ? "" : detail.strip();
            int breakAt = text.indexOf('\n');
            if (breakAt >= 0) {
                text = text.substring(0, breakAt).strip();
            }
            return text.isEmpty() ? "(明细为空：这一条没有携带证据，需要复查产出点)" : flatten(text);
        }
        java.util.List<Throwable> chain = causeChain(original);
        return flatten(chain.get(chain.size() - 1).toString());
    }

    /** 机器读的那一行必须是**一行**：原因里的换行折成空格，长度按首帧的同一把尺子截。 */
    private static String flatten(String line) {
        String single = line.replace('\r', ' ').replace('\n', ' ');
        return single.length() > FRAME_LENGTH ? single.substring(0, FRAME_LENGTH) + "…" : single;
    }


    /** 「这一格没写成」的唯一出口：原因原样打到 stdout 并带回页面，不做静默兜底。 */
    private static Written reportDefect(String reason) {
        System.out.println("UNIMUTE_FAILURE evidence=unwritten reason=" + reason);
        System.out.flush();
        return new Written(Optional.empty(), reason);
    }
}
