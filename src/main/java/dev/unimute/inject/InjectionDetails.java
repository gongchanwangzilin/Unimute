package dev.unimute.inject;

import dev.unimute.failure.LoadReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 把注入台账装配成 {@link LoadReport.Detail}：一件制品少哪个注入、为什么少，玩家从报表上直接读得到。
 *
 * <p>三条判据在这里落地：
 *
 * <ol>
 *   <li><b>不聚合</b>：台账一行就是报表一行。把三条 {@code @Inject} 失败合成「3 条注入失败」，
 *       读者就不知道少的是哪个功能。</li>
 *   <li><b>零条记录不算生效</b>：注入台账为空时给一条 {@code UNKNOWN} 并写明为什么算不出来——
 *       计划模式不产出台账，若把「零条」判成「全部生效」，报表会替我们撒谎。</li>
 *   <li><b>拒绝必带码</b>：台账里的拒绝没有码时直接抛 {@link IllegalStateException}，不写成 {@code null}
 *       混过去——没码的拒绝在按码聚合时会落进「其它」，等于这条拒绝从报表上消失。</li>
 * </ol>
 *
 * <p>本类只读 {@link InjectionEngine.Outcome}，不改写任何字节码；{@link LoadReport} 的模型归 L1，
 * 依赖方向是注入层 → 报表模型，反过来不成立。
 */
public final class InjectionDetails {

    /** 没有任何注入记录时那一行的 subject：写明这是「没算」，不是「一个注入都没有」。 */
    static final String UNOBSERVED_SUBJECT = "（未观察到任何注入记录）";

    private InjectionDetails() {}

    /**
     * 把一次注入的全部台账逐条转成报表明细；台账为空时按 {@code declaredMixinClasses} 分两种结局。
     *
     * <p>「这件制品一条 mixin 都没声明」时台账必然为空，那是**不适用**（正面事实）；
     * 「声明了 mixin 却一条记录都没有」才是**没算出来**（我们的视野问题）。两者混成一个
     * {@code UNKNOWN}，读报表的人就会去查一个并不存在的缺口。
     */
    public static List<LoadReport.Detail> of(InjectionEngine.Outcome outcome, int declaredMixinClasses) {
        Objects.requireNonNull(outcome, "outcome");
        if (declaredMixinClasses < 0) {
            throw new IllegalArgumentException("declaredMixinClasses 不得为负: " + declaredMixinClasses);
        }
        if (outcome.ledger().isEmpty() && declaredMixinClasses == 0) {
            return List.of(new LoadReport.Detail(
                    LoadReport.Kind.INJECTION,
                    NOT_APPLICABLE_SUBJECT,
                    LoadReport.StepStatus.NOT_APPLICABLE,
                    null,
                    "本制品没有声明任何 mixin 配置，注入这一维对它不适用（不是「我们没观察到」，是「没有可观察的」）"));
        }
        return of(outcome);
    }

    /** 台账为空且制品没有任何 mixin 声明时那一行的 subject。 */
    static final String NOT_APPLICABLE_SUBJECT = "（本制品未声明 mixin）";

    /** 把一次注入的全部台账逐条转成报表明细；台账为空时返回一条 {@code UNKNOWN}。 */
    public static List<LoadReport.Detail> of(InjectionEngine.Outcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        List<LoadReport.Detail> details = new ArrayList<>();
        for (InjectionEngine.LedgerEntry entry : outcome.ledger()) {
            details.add(of(entry));
        }
        if (details.isEmpty()) {
            details.add(new LoadReport.Detail(
                    LoadReport.Kind.INJECTION,
                    UNOBSERVED_SUBJECT,
                    LoadReport.StepStatus.UNKNOWN,
                    null,
                    "注入台账是空的：这次加载一条注入记录都没产出（没扫到 Mixin，或走的是不做改写的计划模式），"
                            + "所以无法判定注入是否生效"));
        }
        return List.copyOf(details);
    }

    /** 一条台账 → 一条明细。subject 是「宿主类#成员」，其余上下文（来自哪个 Mixin、哪个注解）写进 detail。 */
    static LoadReport.Detail of(InjectionEngine.LedgerEntry entry) {
        Objects.requireNonNull(entry, "ledgerEntry");
        LoadReport.StepStatus status = switch (entry.status()) {
            case APPLIED -> LoadReport.StepStatus.APPLIED;
            case LOCATED -> LoadReport.StepStatus.LOCATED;
            case REFUSED -> LoadReport.StepStatus.REFUSED;
            case SKIPPED -> LoadReport.StepStatus.SKIPPED;
        };
        String code = entry.code().isEmpty() ? null : entry.code();
        if (status == LoadReport.StepStatus.SKIPPED && entry.detail().isBlank()) {
            throw new IllegalStateException("台账里的跳过没有写理由：" + entry.targetClass() + "#"
                    + entry.targetMember() + " 由 " + entry.mixinClass() + " 声明；"
                    + "启动摘要会把它印成「有意跳过：由 … 声明」而没有一句为什么——"
                    + "玩家看到的是少了一处功能却不知道原因，那就是静默少做");
        }
        if (status.negative() && code == null) {
            throw new IllegalStateException("台账里的拒绝没有码：" + entry.targetClass() + "#" + entry.targetMember()
                    + " 由 " + entry.mixinClass() + " 声明；没码的拒绝在报表里会落进「其它」");
        }
        if (status.negative() && !LedgerCodes.isRegistered(code)) {
            // 没登记的码在按码聚合里同样落进「其它」，后果与没码一样——一条真实的放弃就此消失。
            // 这里抛而不是补一条日志：报表是交付物，交付物里出现一个我们不认识的码，说明产出点与登记表已经分叉，
            // 那个分叉迟早会让另一条统计对不上，越早炸越便宜。
            throw new IllegalStateException("台账里的拒绝带着未登记的码：" + code + "（" + entry.targetClass() + "#"
                    + entry.targetMember() + " 由 " + entry.mixinClass() + " 声明）；"
                    + "登记表里没有它，报表按码聚合时这一条会被算进「其它」");
        }
        return new LoadReport.Detail(
                LoadReport.Kind.INJECTION, subject(entry), status, code, reason(entry));
    }

    private static String subject(InjectionEngine.LedgerEntry entry) {
        String target = entry.targetClass();
        if (target.isEmpty()) {
            target = "（配置级）" + entry.mixinClass();
        }
        if (!entry.targetMember().isEmpty()) {
            target = target + "#" + entry.targetMember();
        }
        return target;
    }

    /**
     * 人话理由：台账自己的 detail 已经写清了「为什么」，这里只补上「这条是从哪来的」。
     *
     * <p>生效的那条也要写出落点——{@code APPLIED} 的 detail 是"改在哪条指令上"，与"来自哪个 Mixin"合起来
     * 才是一条可复核的记录；报表里只写「生效」等于让玩家相信一个数字。
     */
    private static String reason(InjectionEngine.LedgerEntry entry) {
        StringBuilder text = new StringBuilder();
        text.append("由 ").append(entry.mixinClass()).append('@').append(entry.annotation()).append(" 声明");
        if (!entry.at().isEmpty()) {
            text.append("，注入点 ").append(entry.at());
        }
        if (!entry.slice().isEmpty()) {
            text.append("，区间 ").append(entry.slice());
        }
        if (!entry.site().isEmpty()) {
            text.append("，落点 ").append(entry.site());
        }
        if (!entry.detail().isEmpty()) {
            text.append("：").append(entry.detail());
        }
        return text.toString();
    }
}
