package dev.unimute.boot.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 启动界面「本次启动说明」那一格的数据：读 {@code <gameDir>/unimute-arbitration.txt}，<b>写什么就显示什么</b>。
 *
 * <p>写方是宿主（{@code LoaderMain} 把 {@code ArbitrationSummary.playerLines} 落盘）：内容是给玩家看的编号清单，
 * what / why / do 三行一条，纯 ASCII（写方自己用 {@code requireAscii} 守着）。界面这边只读，不推导结论——
 * 「几处冲突、谁和谁」是仲裁层算出来的，启动屏再算一遍就是第二份判断。
 *
 * <h2>四档，不许合成一个「没有」</h2>
 *
 * <ul>
 *   <li>{@link Status#ABSENT}——宿主<b>没写</b>这个文件：本次启动没走到仲裁汇总那一步，或者跑的是比界面旧的宿主。
 *       这与「写了但没有问题」是两件事：前者是我们没做到，后者是报告的正常结论。</li>
 *   <li>{@link Status#EMPTY}——文件在但一行有效内容都没有：写方缺陷。写方在没有发现时也必须落一行 clean，
 *       否则「干净」与「没写」在盘上长得一样。</li>
 *   <li>{@link Status#PRESENT}——有行，界面照着摆。</li>
 *   <li>{@link Status#UNREADABLE}——文件在但读不出来（权限、磁盘、被人手工改过）。</li>
 * </ul>
 *
 * <p><b>读不出来不往外抛</b>：这一步是启动屏的修饰性读出，异常从这里冒出去没有任何人接，进程会以未捕获异常收场——
 * 加载器连模组都没开始看就没了，而真因只是启动屏少一格字。所以这里只回「不可用 + 为什么」，
 * 由界面打一行带原因的台账（{@code UNIMUTE_PROGRESS arbitration=…}），缺陷照样是响的。
 */
final class SplashArbitration {

    /** 宿主写的文件名：与 {@code failure/LoadReport} 的报告并列，一个说「每件怎么了」，一个说「本次发现了什么」」。 */
    static final String SUMMARY_FILE = "unimute-arbitration.txt";

    /** 这一格的四种形态；界面文案与日志各按它取词，不许并成一个布尔。 */
    enum Status {
        /** 宿主没写（没走到那一步，或宿主比界面旧）。 */
        ABSENT,
        /** 写了但是空的（写方缺陷：无发现时也必须写一行 clean）。 */
        EMPTY,
        /** 有内容。 */
        PRESENT,
        /** 文件在，读不出来。 */
        UNREADABLE
    }

    /** 读到的东西：状态 + 有效行 + 为什么（{@link Status#PRESENT} 时为空串）。 */
    record Snapshot(Status status, List<String> lines, String reason) {

        boolean available() {
            return status == Status.PRESENT;
        }
    }

    private SplashArbitration() {}

    /**
     * 读宿主那份说明；不存在、空、读不出都回「不可用 + 原因」，一条都不折成空清单。
     *
     * @param out 台账出口：读不出来时在这里落一行带码的记录（不往外抛，理由见类注释）
     */
    static Snapshot read(Path gameDirectory, Consumer<String> out) {
        Path file = gameDirectory.resolve(SUMMARY_FILE);
        if (!Files.isRegularFile(file)) {
            return new Snapshot(Status.ABSENT, List.of(),
                    "宿主没有写 " + SUMMARY_FILE + "（本次启动没走到仲裁汇总那一步，或宿主比界面旧）");
        }
        List<String> raw;
        try {
            raw = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return reportDefect("盘上那份 " + SUMMARY_FILE + " 读不出来: " + unreadable, out);
        }
        List<String> kept = new ArrayList<>();
        for (String line : raw) {
            if (!line.isBlank()) {
                kept.add(line);
            }
        }
        if (kept.isEmpty()) {
            // 空文件是**写方缺陷**，登记在册的码是 UI_ARBITRATION_SUMMARY_EMPTY（归我方）：它必须有个产出点，
            // 否则码表里那一条只是注释。它和 UNREADABLE 分开发，是因为处置完全不同——
            // 一个是「写方该落 clean 却没落」，一个是「盘上读不动」。
            String reason = "盘上那份 " + SUMMARY_FILE + " 是空的（写方在没有发现时也必须落一行 clean，"
                    + "否则「干净」与「没写」在盘上长得一样）";
            out.accept("UNIMUTE_PROGRESS arbitration=empty code="
                    + dev.unimute.failure.HostCodes.UI_ARBITRATION_SUMMARY_EMPTY + " reason=" + reason);
            return new Snapshot(Status.EMPTY, List.of(), reason);
        }
        return new Snapshot(Status.PRESENT, List.copyOf(kept), "");
    }

    /**
     * 读失败的唯一出口：码与原因打进台账，状态记 {@link Status#UNREADABLE}（不折成缺席、也不静默）。
     *
     * <p>用的是 {@code UI_ARBITRATION_SUMMARY_UNREADABLE}（L1 已登记）：它与加载报告那份
     * {@code UI_LOAD_REPORT_UNREADABLE} 同档但<b>分开统计</b>——一份是本次加载的报告，一份是裁决摘要，
     * 排查路径一个看加载、一个看冲突。此前共用后者的理由（「L1 还没登记这份」）已经不成立，所以换掉。
     */
    private static Snapshot reportDefect(String reason, Consumer<String> out) {
        out.accept("UNIMUTE_PROGRESS arbitration=unreadable code="
                + dev.unimute.failure.HostCodes.UI_ARBITRATION_SUMMARY_UNREADABLE
                + " reason=" + reason);
        return new Snapshot(Status.UNREADABLE, List.of(), reason);
    }
}
