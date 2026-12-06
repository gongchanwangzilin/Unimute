package dev.unimute.boot.ui;

import dev.unimute.failure.HostCodes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 启动界面「模组」那一格的数据：读 {@code <gameDir>/unimute-report.json}，<b>报告里写什么就显示什么</b>。
 *
 * <p>三条不许越界，对应三个真实后果：
 * <ol>
 *   <li><b>不在启动侧推导状态</b>：按文件名猜、按有没有 mixin 猜，都会在报告与界面之间造出两份结论；
 *       报告里没有的模组也不补一行——那是替它编一个结论。</li>
 *   <li><b>算不出来就写未知</b>：缺状态字段、状态名不认识，一律「未知」，绝不当成「已加载」——
 *       「没观察到」与「生效了」是两件事，混一次玩家就会以为一切正常。</li>
 *   <li><b>读不到就是「报告不可用」</b>，不是空列表：空列表会被读成「没有模组」，那是另一个谎。</li>
 * </ol>
 *
 * <p>数据形状取自 {@code failure/LoadReport#toJson()}（L1 定义）：根上有 {@code artifacts}，每件给
 * {@code name}/{@code loader}/{@code verdict}，明细在 {@code details}（{@code kind}/{@code subject}/
 * {@code status}/{@code code}/{@code detail}）。这里只读特征，不 import 那一层的类型——
 * 依赖方向不倒挂，读到不认识的形态就如实说读不懂。
 */
final class SplashMods {

    /** 报告文件名：写方在 L5，读方（splash 与游戏内 Mods 屏）都读这一份。 */
    static final String REPORT_FILE = "unimute-report.json";

    /** 界面上显示的那一行的结论。 */
    enum State {
        /** 声明的全部生效、零缺口。 */
        LOADED("已加载"),
        /** 生效了一部分：**带上「继续加载」**，与整件被拒区分开。 */
        PARTIAL("已加载 · 部分生效"),
        /** 整件被拒（含缺口件——缺口按项目口径记拒绝，但缺什么要列出来）。 */
        REFUSED("已拒绝"),
        /** 算不出来。绝不显示成已加载。 */
        UNKNOWN("未知");

        private final String zhLabel;

        State(String zhLabel) {
            this.zhLabel = zhLabel;
        }

        String zhLabel() {
            return zhLabel;
        }

        String enLabel() {
            return switch (this) {
                case LOADED -> "loaded";
                case PARTIAL -> "loaded (partial)";
                case REFUSED -> "refused";
                case UNKNOWN -> "unknown";
            };
        }
    }

    /** 一件模组在界面上的样子。 */
    record Mod(String id, String loader, State state, String code, List<String> gaps) {

        /** 一行：id [加载器] 结论 · 码 · 缺什么。 */
        String line(java.util.function.Function<State, String> stateLabels) {
            StringBuilder text = new StringBuilder(id);
            if (!loader.isEmpty()) {
                text.append(" [").append(loader).append(']');
            }
            text.append(' ').append(stateLabels.apply(state));
            if (code != null && !code.isEmpty()) {
                text.append(" · ").append(code);
            }
            if (!gaps.isEmpty()) {
                text.append(" · 缺 ").append(String.join("、", gaps));
            }
            return text.toString();
        }
    }

    /** 读到的整体：要么一份清单，要么一个「为什么不可用」。 */
    record Snapshot(List<Mod> mods, String unavailableReason) {

        boolean available() {
            return unavailableReason.isEmpty();
        }

        int count(State state) {
            return (int) mods.stream().filter(mod -> mod.state() == state).count();
        }
    }

    private SplashMods() {}

    /** 盘上那份报告是谁写的：这是四件事，不许合成一个布尔，也不许折成一个「不是本轮」。 */
    enum Origin {
        /** 盘上没有报告（本次启动还没写到那一步）。 */
        NONE,
        /** 当前这个进程写的。 */
        THIS_RUN,
        /** 别的进程写的（上一次启动留下的，或者任何一步把旧文件碰新了）。 */
        OTHER_RUN,
        /**
         * 文件在，但读不出来。
         *
         * <p>独立成一档的理由是两头的后果都不可接受：折进 {@link #OTHER_RUN} 会让一份坏掉的报告
         * 看起来只是过期；往外抛则用一次修饰性读出把整次启动打死。而这个形态**本来就会出现**——
         * 盘上那份是上一个进程写的，写方当时用的 {@code Files.writeString} 不是原子的，被强杀时留下的就是半截 JSON。
         *
         * <p><b>这一档的前提是「写方原子」</b>（{@code host/LoadReportWriter} 改成写临时文件再
         * {@code ATOMIC_MOVE}），<b>不是</b>「随便读不出都忽略」。两者差着一个很贵的后果：写方原子之后，
         * 读不出来只可能是真坏了（磁盘、权限、别人手工改过），值得有人去看；写方一旦退回非原子，
         * 「读不出来」就会既来自「另一个进程正在写」也来自「写坏了」，而这里对两者是同一种处理——
         * 那个「忽略」会把写方的回归藏起来，症状是报告偶尔缺一次，谁也不会当回事。
         *
         * <p>所以：<b>谁把写方改回非原子，就要同时回来改这一档</b>——至少把它降成「本次跳过并带码，
         * 下一次仍视为缺陷」，而不是永远忽略。这条写在这里而不是只写在提交信息里，因为要改的是这个枚举。
         */
        UNREADABLE
    }

    /**
     * 报告来源：按报告里的 {@code run} 身份判，不看文件修改时间。
     *
     * <p>原因见 {@link dev.unimute.failure.LoadReport#putRunIdentity}：文件时间答的是「新不新」，
     * 而这里问的是「谁写的」。
     *
     * <p><b>读不出来不往外抛</b>，而是记成 {@link Origin#UNREADABLE} 并当场打码与原因。抛的代价实测过：
     * 这一步是启动侧的**修饰性**读出（启动屏那一格），而它读的文件是上一个进程写的——被强杀时那份就是半截
     * JSON。异常从 {@code progress.begin(...)} 冒出去没有任何人接，进程以「未捕获异常」收场：
     * 加载器连模组都没开始看就没了，而真因只是启动屏少一格字。缺陷照旧是响的，只是不再拿启动来响。
     */
    static Origin originOf(Path gameDirectory, Consumer<String> out) {
        Path report = gameDirectory.resolve(REPORT_FILE);
        if (!Files.isRegularFile(report)) {
            return Origin.NONE;
        }
        try {
            var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(report.toFile());
            return dev.unimute.failure.LoadReport.writtenByThisRun(root) ? Origin.THIS_RUN : Origin.OTHER_RUN;
        } catch (IOException unreadable) {
            return reportDefect("报告读不出来，判不出它是哪一轮写的: " + report + " · " + unreadable, out);
        }
    }

    /** 读失败的唯一出口：码与原因打进台账，状态记 {@link Origin#UNREADABLE}（不折成过期、不静默）。 */
    private static Origin reportDefect(String reason, Consumer<String> out) {
        out.accept("UNIMUTE_PROGRESS report=unreadable code=" + HostCodes.UI_LOAD_REPORT_UNREADABLE
                + " reason=" + reason);
        return Origin.UNREADABLE;
    }

    /** 读报告：不存在、读不出、形状不认识、一条模组都没有，都回「不可用」并写明为什么。 */
    static Snapshot read(Path gameDirectory) {
        Path report = gameDirectory.resolve(REPORT_FILE);
        if (!Files.isRegularFile(report)) {
            return unavailable("没有找到 " + REPORT_FILE);
        }
        try {
            var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(report.toFile());
            var artifacts = root.path("artifacts");
            if (!artifacts.isArray() || artifacts.isEmpty()) {
                return unavailable("报告里没有模组条目");
            }
            List<Mod> mods = new ArrayList<>();
            for (var artifact : artifacts) {
                mods.add(new Mod(
                        artifact.path("name").asText("(未命名制品)"),
                        artifact.path("loader").asText(""),
                        stateOf(artifact.path("verdict").asText("")),
                        firstCode(artifact.path("details")),
                        gapsOf(artifact.path("details"))));
            }
            return new Snapshot(List.copyOf(mods), "");
        } catch (IOException | RuntimeException unreadable) {
            return reportDefect("报告读不出来: " + unreadable.getMessage());
        }
    }

    static Snapshot unavailable(String reason) {
        return reportDefect(reason);
    }

    /**
     * 「这一格拿不到」的唯一出口：报告读不出来是一个需要被看见的缺陷，不是可以顺手兜底的小事。
     *
     * <p>方法名是仓库的拒绝汇名之一——闸门（SC002）只认「抛出」或「走拒绝汇」，目的就是不让
     * 一个 catch 悄悄返回一个看起来正常的值。
     */
    private static Snapshot reportDefect(String reason) {
        return new Snapshot(List.of(), reason);
    }

    /** 报告里的结论名 → 界面状态。不认识的名字是「未知」，不是「已加载」。 */
    private static State stateOf(String verdict) {
        return switch (verdict) {
            case "FULLY_EFFECTIVE" -> State.LOADED;
            case "PARTIALLY_EFFECTIVE" -> State.PARTIAL;
            case "REFUSED" -> State.REFUSED;
            default -> State.UNKNOWN;
        };
    }

    /** 第一条带码的明细：界面上只放一个码，其余在报告里。 */
    private static String firstCode(com.fasterxml.jackson.databind.JsonNode details) {
        for (var detail : details) {
            String code = detail.path("code").asText("");
            if (!code.isEmpty()) {
                return code;
            }
        }
        return "";
    }

    /**
     * 缺口与拒绝项：界面写「缺 X」，玩家才知道少了什么功能。
     *
     * <p><b>这一栏的集合必须与计数同源</b>：启动卡片上的「缺 N」来自
     * {@code LoadOutcomeModel.gaps}，它逐条走 {@code LoadReportHandle.lost}；这一栏若自己另立一份
     * status 清单，就会出现「卡片说缺 5 项、后面只列 2 条」——数字与明细各说一套，谁都没错、玩家没法信。
     * 所以判据只有 {@link #countsAsLoss(String)} 这一处，且它与 {@code lost} 逐档对齐（两边的用例在
     * {@code SplashGapListMatchesCountTest}）。显示条数仍封顶 3 条，多出来的用「…」明说还有。
     */
    private static List<String> gapsOf(com.fasterxml.jackson.databind.JsonNode details) {
        List<String> gaps = new ArrayList<>();
        for (var detail : details) {
            String status = detail.path("status").asText("");
            if (!countsAsLoss(status)) {
                continue;
            }
            String subject = detail.path("subject").asText("");
            String code = detail.path("code").asText("");
            String label = subject.isEmpty() ? code : (code.isEmpty() ? subject : subject + "(" + code + ")");
            if (!label.isEmpty()) {
                gaps.add(label);
            }
            if (gaps.size() == 3) {
                gaps.add("…");
                break;
            }
        }
        return List.copyOf(gaps);
    }

    /**
     * 一条明细算不算「这次少了东西」：与 {@code LoadReportHandle.lost} <b>同一个集合</b>。
     *
     * <p>{@code lost} = 负例（{@code REFUSED}/{@code NOT_REGISTERED}/{@code NOT_DISPATCHED}/{@code GAP}）
     * ＋ {@code LOCATED}（定位到却没落下）＋ {@code SKIPPED}（上游允许缺席，但确实没生效）
     * ＋ {@code UNKNOWN}（算不出来，按损失记）。启动侧读的是 json，不 import 那一层的类型，
     * 所以这里只能按名字判；名字与那个枚举的对应关系由用例双向钉住，改一侧漏另一侧会红。
     */
    static boolean countsAsLoss(String status) {
        return switch (status) {
            case "REFUSED", "NOT_REGISTERED", "NOT_DISPATCHED", "GAP", "LOCATED", "SKIPPED", "UNKNOWN" -> true;
            default -> false;
        };
    }

    /** 清单里有没有这一件（用例与界面判「报告里有没有它」共用）。 */
    static Optional<Mod> find(Snapshot snapshot, String id) {
        return snapshot.mods().stream().filter(mod -> mod.id().equals(id)).findFirst();
    }
}
