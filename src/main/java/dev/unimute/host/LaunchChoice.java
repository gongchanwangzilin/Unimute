package dev.unimute.host;

import dev.unimute.host.arbitration.ArbitrationDecision;
import dev.unimute.host.arbitration.ArbitrationFinding;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 「这一处冲突要问玩家」的界面接缝。
 *
 * <p><b>为什么是接缝而不是直接调界面</b>：冲突仲裁在 {@code host/**} 里跑（无头也跑，报告与守门都靠它），
 * 而选择界面在 {@code boot/**} 里（有窗口、有 GL）。两边必须能各自编译、各自测试，所以这里只留一个
 * 「问一句」的入口：宿主问，界面答，答不出来就<b>拒绝装载</b>。
 *
 * <p><b>三条不许</b>（每一条都有对应的旧事故）：
 *
 * <ol>
 *   <li>没装界面时不许替玩家挑边——抛 {@link #UNAVAILABLE} 并拒绝装载，而不是「按第一条继续」；</li>
 *   <li>玩家关窗/Esc（返回值空）同样不许替玩家挑边，同样是拒绝；</li>
 *   <li>不许在无头环境里假装问过——无头下没有实现就去拒绝，日志里写清是「界面不可用」而不是「冲突没解决」。</li>
 * </ol>
 *
 * <p>界面侧（L6）在启动早期 {@link #install} 一份实现；它的 {@code ask(title, lines, count)} 返回的
 * 下标由它自己折成 {@link ArbitrationDecision}（{@code LaunchChoiceScreen#confirm()} 就是那条路）。
 */
public interface LaunchChoice {

    /**
     * 需要玩家裁决、但当前没有可用界面时的码。
     *
     * <p>由 L6 登记在 {@code failure/HostCodes}；这里持常量是为了让产出点与登记逐字一致。
     */
    String UNAVAILABLE = "UI_LAUNCH_CHOICE_UNAVAILABLE";

    /**
     * 问玩家一处冲突怎么处理。
     *
     * @param finding 要裁决的那条结论（选项由它给，界面不许自己编选项）
     * @return 玩家的决定；空表示关窗或 Esc——调用方必须按「不挑边」处理，而不是取默认值
     */
    Optional<ArbitrationDecision> choose(ArbitrationFinding finding);

    /** 界面上要显示的标题（两边共用一句，免得界面和日志各写一种说法）。 */
    static String title(ArbitrationFinding finding) {
        return "Unimute: " + finding.kind().name() + " · " + finding.subject();
    }

    /** 界面上要显示的正文：用结论自己的日志行，不另写一段话。 */
    static List<String> lines(ArbitrationFinding finding) {
        return List.of(finding.logLine());
    }

    /** 装配点：启动早期由界面侧装一次，之后只读。 */
    static void install(LaunchChoice choice) {
        Installed.choice = Objects.requireNonNull(choice, "choice");
    }

    /** 当前装着的实现；没装就是空——调用方据此拒绝，不许拿默认值顶上。 */
    static Optional<LaunchChoice> installed() {
        return Optional.ofNullable(Installed.choice);
    }

    /** 接口字段是 {@code static final}，可变状态放这里。 */
    final class Installed {

        static volatile LaunchChoice choice;

        private Installed() {}
    }
}
