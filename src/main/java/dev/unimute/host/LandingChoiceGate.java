package dev.unimute.host;

import dev.unimute.failure.Refusals;
import dev.unimute.host.arbitration.ArbitrationChoices;
import dev.unimute.inject.LandingArbitration;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 注入落点冲突的「问玩家」这一步：读落盘 → 该问的问 → 写落盘 → 交出存活集合。
 *
 * <p>它是装配层里唯一知道「界面长什么样、选择存在哪」的地方；注入引擎只回答「谁与谁冲突」，
 * 界面只回答「第几个选项」。三者的边界在这里：
 *
 * <ul>
 *   <li>{@link LandingArbitration.Analysis}：要问什么（冲突项 + 指纹 + 两侧计划键）；</li>
 *   <li>{@link LaunchChoice}：问一句、拿回下标；没装界面就**不许替玩家挑边**；</li>
 *   <li>{@link ArbitrationChoices}：落盘，下次启动按指纹复用。</li>
 * </ul>
 *
 * <p>三处留痕缺一不可：**问过**（`asked`）、**沿用上次**（`reused`）、**旧键失配**（`stale`）——
 * 玩家看到功能少了却不知道为什么，等于没告知。
 */
final class LandingChoiceGate {

    /** 落到 choices 文件里的 kind：与制品级冲突分开，两个域互不覆盖。 */
    static final String KIND = "INJECTION_LANDING_CONFLICT";

    /**
     * 一次裁决的结果。
     *
     * @param choices     冲突指纹 → 玩家留下的那一侧计划键（喂给引擎重建计划）
     * @param lines       玩家面留痕（问过 / 沿用 / 旧键失配 / 读盘问题），逐条打印
     * @param refusalCode 需要停下时的码；空表示可以继续装载
     * @param refusalWhy  停下来的人话理由
     */
    record Resolved(
            Map<String, String> choices, List<String> lines, Optional<String> refusalCode, String refusalWhy) {
        Resolved {
            choices = Map.copyOf(choices);
            lines = List.copyOf(lines);
        }

        boolean blocked() {
            return refusalCode.isPresent();
        }

        static Resolved refused(String code, String why) {
            return new Resolved(Map.of(), List.of(), Optional.of(code), why);
        }
    }

    private LandingChoiceGate() {}

    /**
     * 落盘文件的固定位置：{@code <mods 根的上一级>/config/unimute/conflict-choices.json}。
     *
     * <p>全仓只有这一份拼法：{@code LoaderMain#arbitrate} 的制品级冲突与这里的注入级冲突写同一个文件，
     * 两处各拼一遍迟早分叉（那份文件曾经因为两个拼法并存，读到的是另一个目录）。
     */
    static Path choicesFileFor(Path modsRoot) {
        return modsRoot.resolve("..").normalize().resolve("config/unimute")
                .resolve(dev.unimute.host.arbitration.LaunchArbitration.CHOICES_FILE);
    }

    /**
     * 把一次分析变成「可以继续装载的存活集合」，或者一条带码的拒绝。
     *
     * @param analysis   引擎交出来的发现面
     * @param modByMixin 混入类 → 模组 id：只用于选项文案，不参与判定
     * @param choicesFile 玩家选择文件
     * @param strict     严格模式：不接受任何缺口，冲突直接拒（不问玩家）
     * @param ui         选择界面；空 = 无头/未装
     */
    /**
     * 已经落盘的注入级选择：冲突指纹 → 存活侧计划键。
     *
     * <p>读盘问题（坏行、版本不认识）由 {@link #resolve} 逐条印出来；这里只交能用的那些，
     * 读不到就交空表——**空表不是「可以替玩家挑边」的理由**，冲突照常问。
     */
    static Map<String, String> remembered(Path choicesFile) {
        Map<String, String> remembered = new LinkedHashMap<>();
        for (ArbitrationChoices.Choice choice : ArbitrationChoices.load(choicesFile).choices()) {
            if (KIND.equals(choice.kind())) {
                remembered.put(choice.fingerprint(), choice.chose());
            }
        }
        return remembered;
    }

    static Resolved resolve(
            LandingArbitration.Analysis analysis,
            Map<String, String> modByMixin,
            Path choicesFile,
            boolean strict,
            Optional<LaunchChoice> ui) {
        if (!analysis.broken().isEmpty()) {
            // 比不出来是加载器缺陷：问玩家也没用（问题在我们的判据里），按「不确定时默认拒绝」停下。
            List<String> detail = new ArrayList<>();
            analysis.broken().forEach((landing, why) -> detail.add(landing + " → " + why));
            return Resolved.refused(Refusals.INJECT_LANDING_COMPARISON_FAILED,
                    "注入落点的代码比不出来（这是加载器缺陷，不是模组写错）：" + String.join("；", detail));
        }
        if (analysis.conflicts().isEmpty()) {
            return new Resolved(Map.of(), List.of(), Optional.empty(), "");
        }
        if (strict) {
            StringBuilder detail = new StringBuilder("--strict 不接受任何未决冲突，本次有 ")
                    .append(analysis.conflicts().size())
                    .append(" 处注入落点冲突（严格模式不问玩家、也不带着缺口继续）：");
            for (LandingArbitration.Conflict conflict : analysis.conflicts()) {
                detail.append(" landing=").append(conflict.landingKey())
                        .append(" first=").append(describe(conflict.first(), modByMixin))
                        .append(" second=").append(describe(conflict.second(), modByMixin))
                        .append("；差在 ").append(conflict.reason());
            }
            return Resolved.refused(dev.unimute.failure.LedgerCodes.INJECT_LANDING_CONFLICT, detail.toString());
        }

        ArbitrationChoices.Loaded stored = ArbitrationChoices.load(choicesFile);
        if (!stored.problems().isEmpty()) {
            // 读不出选择就等于替玩家猜他上次选了什么；更糟的是 record() 会先 load 再整份重写，
            // 带着坏行继续问 = 把旧选择永久丢掉。所以这里硬停，且根本不走到写回那一步。
            throw new IllegalStateException("注入落点选择文件读不出一部分（" + choicesFile + "）："
                    + String.join("；", stored.problems())
                    + "——不写回、也不继续问，避免把旧选择覆盖掉（专用码 LAUNCH_CHOICES_UNREADABLE 待码表批登记）");
        }
        List<String> lines = new ArrayList<>();
        Map<String, String> remembered = new LinkedHashMap<>();
        for (ArbitrationChoices.Choice choice : stored.choices()) {
            if (KIND.equals(choice.kind())) {
                remembered.put(choice.fingerprint(), choice.chose());
            }
        }

        Map<String, String> choices = new LinkedHashMap<>();
        Set<String> used = new LinkedHashSet<>();
        for (LandingArbitration.Conflict conflict : analysis.conflicts()) {
            String fingerprint = conflict.fingerprint();
            String previous = remembered.get(fingerprint);
            if (previous != null) {
                // 指纹只由落点键与两侧计划键算出（不含字节）：内容变了也认同一条冲突，但必须留痕，
                // 否则玩家会以为加载器自己替他做了决定。
                choices.put(fingerprint, previous);
                used.add(fingerprint);
                lines.add("landing-choice reused fingerprint=" + fingerprint + " chose=" + previous
                        + " landing=" + conflict.landingKey() + "（沿用上次选择）");
                continue;
            }
            Optional<LaunchChoice> screen = ui;
            if (screen.isEmpty()) {
                return Resolved.refused(LaunchChoice.UNAVAILABLE,
                        "有注入落点冲突需要裁决，但当前环境没有可用的选择界面（无头启动或界面未装上）；"
                                + "加载器不替玩家挑边。落点 " + conflict.landingKey() + "，两侧 "
                                + conflict.first().planKey() + " / " + conflict.second().planKey());
            }
            List<String> question = questionLines(conflict, modByMixin, previous);
            int picked = screen.get().ask("Unimute: injection landing conflict", question, 2);
            if (picked < 0) {
                return Resolved.refused(LaunchChoice.UNAVAILABLE,
                        "玩家关窗或没有选择注入落点冲突；加载器不替玩家挑边。落点 " + conflict.landingKey());
            }
            String survivor = picked == 0 ? conflict.first().planKey() : conflict.second().planKey();
            record(choicesFile, conflict, survivor);
            choices.put(fingerprint, survivor);
            used.add(fingerprint);
            lines.add("landing-choice asked fingerprint=" + fingerprint + " chose=" + survivor
                    + " landing=" + conflict.landingKey());
        }
        for (Map.Entry<String, String> entry : remembered.entrySet()) {
            if (!used.contains(entry.getKey())) {
                // 制品升级、冲突消失、两侧换了版本：旧键不适用了。不许静默丢弃——玩家要知道他上次的选择为什么没生效。
                lines.add("landing-choice stale fingerprint=" + entry.getKey() + " chose=" + entry.getValue()
                        + "（上一条注入选择已不适用）");
            }
        }
        return new Resolved(choices, lines, Optional.empty(), "");
    }

    /** 选项正文：现场一行 + 两侧各一行（界面把最后两行当选项，前缀与排版由界面自己加）。 */
    private static List<String> questionLines(
            LandingArbitration.Conflict conflict, Map<String, String> modByMixin, String previous) {
        List<String> lines = new ArrayList<>();
        lines.add("Both mods inject at the same instruction, with different code:");
        lines.add("landing: " + conflict.landingKey());
        lines.add("difference: " + conflict.reason());
        lines.add("previous answer: " + (previous == null ? "none" : previous));
        lines.add("Keep " + describe(conflict.first(), modByMixin));
        lines.add("Keep " + describe(conflict.second(), modByMixin));
        return List.copyOf(lines);
    }

    private static String describe(LandingArbitration.Side side, Map<String, String> modByMixin) {
        String mod = modByMixin.getOrDefault(side.mixinClass(), "?");
        return mod + " " + side.planKey();
    }

    /** 落盘：先写文件才算选过（写不进去就带码停下，不许「问了但没记住」）。 */
    private static void record(Path choicesFile, LandingArbitration.Conflict conflict, String survivor) {
        ArbitrationChoices.Choice choice = new ArbitrationChoices.Choice(
                conflict.fingerprint(), KIND, conflict.landingKey(), survivor, survivor, "",
                Instant.now().toString(), List.of());
        try {
            ArbitrationChoices.record(choicesFile, choice);
        } catch (IOException failed) {
            throw new IllegalStateException("注入落点选择存不下来（" + choicesFile + "）：" + failed.getMessage()
                    + "——文件不会被动，下次启动会再问一遍而玩家以为已经选过了", failed);
        }
    }
}
