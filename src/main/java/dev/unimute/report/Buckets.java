package dev.unimute.report;

import dev.unimute.failure.CodeLabels;
import dev.unimute.failure.HostCodes;
import java.util.Optional;

/**
 * 「这一条算谁的」的玩家侧翻译：把码翻成四类归属之一，并给出一句能行动的话。
 *
 * <p>存在理由：码表里已经有归属（{@link CodeLabels.Owner}）与第二个码表（{@link HostCodes}），
 * 但玩家看到的是<b>一页纸</b>——那一页必须先回答「该找谁」，再回答「证据是什么」。
 * 归属与措辞只能在<b>一处</b>决定：报告、崩溃页、模组屏三处各写一遍，迟早出现同一码在三处三种说法。
 *
 * <p>三条判据：
 * <ol>
 *   <li><b>先查 {@link CodeLabels}</b>：它带的是给玩家的原句与按归属定形的指路；</li>
 *   <li><b>再查 {@link HostCodes}</b>：宿主/界面码不进拒绝码表，但它们同样会出现在崩溃页上，
 *       人话取它的描述，归属按它自己写的那一栏（「能力缺口 / 我方缺陷 / 环境 / 冲突 / 记录行」）判；</li>
 *   <li><b>两张表都没有时归 {@link Zone#UNCLASSIFIED} 并明说</b>：不许猜成「我们的」或「模组的」——
 *       归错一次，玩家就会去找模组作者，作者会说不是他的问题，两边都输。</li>
 * </ol>
 */
public final class Buckets {

    /**
     * 玩家侧的归属。措辞按「玩家接下来做什么」分，不按我们的枚举分：
     * 同一个 {@code OUR_DEBT} 与 {@code OUR_DEFECT} 对玩家的区别是「什么都不用做」与「把报告交给我们」。
     */
    public enum Zone {
        /** 能力缺口：模组没写错，我们没做到。 */
        OUR_DEBT("加载器",
                "这一类叫能力缺口：模组写得没错，是加载器还没做到这一块。",
                "你不需要做任何事。这一条已经登记为加载器的债，修好之后这件模组自动恢复。"),
        /** 加载器自身出错：我们坏了，不是没做。 */
        OUR_DEFECT("加载器",
                "加载器自己出了错，和这件模组的写法无关。",
                "把这一页和附带的报告文件交给加载器开发者；模组作者无需改动。"),
        /** 模组自身的描述或代码不合规范。 */
        MOD_DEFECT("模组作者",
                "这个模组的描述或代码不符合平台规范，主流加载器同样会拒绝它。",
                "把这一页贴给模组作者，让他们改；换成上一个能用的版本通常可以先玩上。"),
        /** 两件模组撞车。 */
        CONFLICT("两件模组之间",
                "这两件模组各自单独都能用，装在一起才冲突；替它们挑一个等于把崩溃推迟到运行期。",
                "去掉其中一个再启动。这一页的「证据」里写着两边的名字，去掉哪个由你决定。"),
        /** 版本、前置或运行环境不满足。 */
        ENVIRONMENT("运行环境",
                "游戏版本、前置依赖或运行环境对不上，不是代码的问题。",
                "按「证据」里指出的那一项装/升级/对齐，再启动一次。"),
        /** 只记录，不影响加载。 */
        OBSERVATION("与加载无关",
                "这一条只是记录，不影响加载。",
                "你不需要做任何事。"),
        /** 两张码表都没有：不许猜。 */
        UNCLASSIFIED("加载器的（暂未归类）",
                "这次失败的归属加载器还没算出来，所以不猜它是不是模组的问题。",
                "把这一页和附带的报告文件交给加载器开发者，不要去找模组作者。");

        private final String blamed;
        private final String meaning;
        private final String action;

        Zone(String blamed, String meaning, String action) {
            this.blamed = blamed;
            this.meaning = meaning;
            this.action = action;
        }

        /** 「这一条算谁的」那一栏的取值，给玩家读的写法。 */
        public String blamed() {
            return blamed;
        }

        /** 这一类是什么，一句人话。 */
        public String meaning() {
            return meaning;
        }

        /** 玩家接下来做什么。 */
        public String action() {
            return action;
        }
    }

    /**
     * 一条码的玩家侧三样。
     *
     * @param zone       归属
     * @param sentence   发生了什么（人话；不含码名与类名）
     * @param fix        下一步（按归属定形）
     * @param clause     条款号；没有条款时是 {@code "-"}
     * @param registered 两张码表里至少登记过一张；false 表示这一页只能求助，不能指路
     */
    public record Placement(Zone zone, String sentence, String fix, String clause, boolean registered) {
        public Placement {
            if (zone == null) {
                throw new IllegalArgumentException("placement.zone 不得为空");
            }
            requireText(sentence, "placement.sentence");
            requireText(fix, "placement.fix");
            requireText(clause, "placement.clause");
        }
    }

    private Buckets() {}

    /** 取一条码的玩家侧三样；两张表都没有时归 {@link Zone#UNCLASSIFIED}，不抛（崩溃页此刻不能二次崩）。 */
    public static Placement place(String code) {
        requireText(code, "code");
        Optional<CodeLabels.Label> label = CodeLabels.of(code);
        if (label.isPresent()) {
            CodeLabels.Label registered = label.get();
            Zone zone = zoneOf(registered.owner());
            return new Placement(zone, registered.player(), registered.fix(), registered.clause(), true);
        }
        Optional<String> described = HostCodes.describe(code);
        if (described.isPresent()) {
            Zone zone = zoneOfHostAttribution(HostCodes.attribution(code).orElse(""));
            String fix = zone == Zone.UNCLASSIFIED ? Zone.UNCLASSIFIED.action() : zone.action();
            return new Placement(zone, described.get(), fix, "-", true);
        }
        return new Placement(
                Zone.UNCLASSIFIED,
                "加载器还没能给这次失败归类，暂时只记下了它发生过。",
                Zone.UNCLASSIFIED.action(),
                "-",
                false);
    }

    /** {@link CodeLabels.Owner} → 玩家侧归属。六档一一对应，没有默认值——新增一档必须在这里表态。 */
    static Zone zoneOf(CodeLabels.Owner owner) {
        return switch (owner) {
            case LOADER_DEBT -> Zone.OUR_DEBT;
            case LOADER_DEFECT -> Zone.OUR_DEFECT;
            case MOD_DEFECT -> Zone.MOD_DEFECT;
            case MOD_CONFLICT -> Zone.CONFLICT;
            case ENVIRONMENT -> Zone.ENVIRONMENT;
            case OBSERVATION -> Zone.OBSERVATION;
        };
    }

    /**
     * {@link HostCodes#attribution(String)} 的人话栏 → 玩家侧归属。
     *
     * <p>按顺序判：先判更具体的（我方缺陷 / 环境 / 冲突 / 模组缺陷），最后才是「我方债」。
     * 反过来会让 {@code "我方缺陷（INTERNAL_DEFECT，exit 3）"} 先命中「我方债」，把 bug 说成待偿清单。
     */
    static Zone zoneOfHostAttribution(String attribution) {
        if (attribution.contains("环境")) {
            return Zone.ENVIRONMENT;
        }
        if (attribution.contains("冲突")) {
            return Zone.CONFLICT;
        }
        if (attribution.contains("模组缺陷")) {
            return Zone.MOD_DEFECT;
        }
        if (attribution.contains("记录行")) {
            return Zone.OBSERVATION;
        }
        // 判到这一步时，「环境 / 冲突 / 模组缺陷 / 记录行」都已经返回，所以剩下的「缺陷」只可能是
        // 加载器自己的、「债」只可能是加载器的债。按这两个中性词判，是为了不再把「我方缺陷 / 我方债」
        // 这类**表键片段**抄进本类：那些标签正在被重写成第三方口吻（UNIM-131），抄片段等于把本类
        // 钉在别人的措辞上，改一次表就要回来改一次这里。
        if (attribution.contains("缺陷") || attribution.contains("INTERNAL_DEFECT")) {
            return Zone.OUR_DEFECT;
        }
        if (attribution.contains("能力缺口")
                || attribution.contains("债")
                || attribution.contains("记账")
                || attribution.contains("报表缺口")
                || attribution.contains("显示限制")) {
            return Zone.OUR_DEBT;
        }
        return Zone.UNCLASSIFIED;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("归属字段不得为空: " + field);
        }
    }
}
