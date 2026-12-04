package dev.unimute.preflight.selector;

import dev.unimute.failure.CapabilityGapCodes;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 选择器形态表：**同一批「选择器原文 → 属于哪一类 → 消费方该怎么办」的期望，解析器与消费方都必须通过它**。
 *
 * <h2>为什么要有这张表</h2>
 *
 * <p>仓里有三个选择器解析器（本包的 {@link SelectorResolver}、{@code inject/SelectorParser}、
 * {@code inject/…/ArgInjectionParser}）。形态判据只由 {@link SelectorResolver#parse} 出一份，本表在它之上给出
 * <b>期望与处置</b>；处置判据的消费者目前只有两处——{@code inject/SelectorParser} 与
 * {@code inject/…/ArgInjectionParser}（{@link #dispositionOf} 判合法/畸形/缺口，{@link #classOf} 写进理由）。
 * 三处各写一份形态判据、消费方各写一份处置判据，就是漂移的温床。
 * 今天的实例就发生过两次，而且都发生在**两步之间**而不是每步之内：
 *
 * <ul>
 *   <li>裸 {@code *} 与 {@code name+} 在解析这一侧被当成畸形（上游是合法的通配量词）；</li>
 *   <li>{@code name*} 解析对了，消费点仍按「语法不成立」硬拒——同一个写法，解析器说合法、消费方说畸形。</li>
 * </ul>
 *
 * <p>两个注册表<b>不是</b>本表的消费者，别在注释里把它们算进来：{@code preflight/host/JarInjectionTargetRegistry}
 * 与 {@code host/ViewTargetRegistry} 各自直接吃 {@link SelectorResolver#parse} 的形态结果（前者把通配多命中、
 * 正则落成自己的拒绝记录，后者只回答视图落点）。它们要是也来问处置，同一件事就有了两处判据。
 *
 * <p>所以期望只有一份，就是 {@link #rows()}；每一行同时钉住<b>形态</b>与<b>处置</b>。
 * 与它不一致的一方就是漂了，判它漂的用例必须**逐行**比，而不是只验几个代表。
 *
 * <h2>怎么用</h2>
 *
 * <pre>{@code
 * for (SelectorShapes.Row row : SelectorShapes.rows()) {
 *     assertEquals(row.shape(), myShapeOf(row.selector()), row.why());
 *     assertEquals(row.disposition(), myDispositionOf(row.selector()), row.why());
 * }
 * }</pre>
 *
 * <p>本包用它自证（{@code SelectorShapesTest} 逐行比 {@link #classOf} 与 {@link #dispositionOf}，
 * 另外在注册表上验消费点：通配落缺口、畸形硬拒）。加一种新形态时只改这里与两个枚举，
 * 各处的用例会在下一次构建里逐行报出谁没跟上。
 */
public final class SelectorShapes {

    /**
     * 选择器的形态分类。
     *
     * <p>{@link #WILDCARD_ANY} 与 {@link #WILDCARD_PLUS} 分开：上游 {@code MemberInfo} 用末尾字符区分
     * {@code *}（全部匹配）与 {@code +}（至少一个匹配），两者在「零匹配算不算失败」上相反。合成一类，
     * 下游就必须再去猜原文。{@link #MALFORMED} 与它们也是两件事：畸形是「形态本身不成立」。
     */
    public enum Shape {
        /** {@code name(descriptor)ret}：显式方法选择器，不需要宿主解析。 */
        EXPLICIT,
        /** {@code name:Ldesc;} / {@code name:I}：显式字段选择器。 */
        EXPLICIT_FIELD,
        /** {@code Lowner;name(descriptor)ret}：带声明者前缀，查找范围收窄到一个具体类型。 */
        QUALIFIED,
        /** 只有名字（含 {@code <init>} / {@code <clinit>}）：要对着宿主方法表解析。 */
        BARE_NAME,
        /** {@code name*} 或裸 {@code *}：全部匹配。 */
        WILDCARD_ANY,
        /** {@code name+} 或裸 {@code +}：至少一个匹配。 */
        WILDCARD_PLUS,
        /** {@code /pattern/}：正则选择器，v1 不解释。 */
        REGEX,
        /** 语法不成立：空串、含空白、括号不闭合等。 */
        MALFORMED
    }

    /**
     * 消费方对一种形态的处置。三档互斥，且**归因不同**——这是这条表存在的第二个理由：
     * 「我们没实现」与「模组写错了」的修复动作完全相反，压成一档就是错误归因。
     */
    public enum Disposition {
        /** 照解析结果往下走（该解析的解、该用描述符的用描述符）。 */
        CARRY,
        /** <b>我们没实现这种形态</b>：带码记缺口、继续加载，归因在我们这边。 */
        GAP,
        /** <b>形态本身不成立</b>：硬拒，归因在模组侧。 */
        REFUSE
    }

    /**
     * 选择器原文是从哪一格读出来的。**同一个写法在不同出处的结局不同**，
     * 所以它必须是一个显式维度，不能靠调用方「自己记得」。
     */
    public enum Where {
        /** {@code @Mixin} 的 {@code method}/{@code targets}：写在这里的裸名要对着宿主表解析，解不到才算宿主的事。 */
        MEMBER,
        /**
         * {@code @At} 的 {@code args}：选择器蜡在参数上。
         *
         * <p>上游按 {@code kind} 的运行期类型取值，**本来就不需要描述符**；
         * 同一位置有多个同类型重载时，“取哪一条”是我们少了按 kind 反推唯一参数的那一步。
         */
        AT_ARGS,
        /** {@code @At} 的 {@code kind}：选择器蜢在种类上，与上一档分处不同的解析分支。 */
        AT_KIND
    }

    /**
     * 一个选择器的判定：形态 + 处置 + （只有缺口才有）码。
     *
     * @param shape       形态分类
     * @param disposition 消费方应当怎么办
     * @param gapCode     {@link Disposition#GAP} 时要落账的码（已在 {@code failure/CapabilityGapCodes} 登记）
     */
    public record Decision(Shape shape, Disposition disposition, Optional<String> gapCode) {
        public Decision {
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(disposition, "disposition");
            Objects.requireNonNull(gapCode, "gapCode");
            if ((disposition == Disposition.GAP) != gapCode.isPresent()) {
                throw new IllegalArgumentException(
                        "缺口必须带码、码只能出现在缺口上：" + shape + " / " + disposition + " / " + gapCode);
            }
        }
    }

    /**
     * 表里的一行。
     *
     * @param selector    选择器原文（逐字，不改写）
     * @param shape       它应被归为哪一类
     * @param disposition 消费方应当怎么处置
     * @param why         为什么是这样——同时也是对拍失败时的报错文案
     */
    public record Row(String selector, Shape shape, Disposition disposition, String why) {
        public Row {
            Objects.requireNonNull(selector, "selector");
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(disposition, "disposition");
            Objects.requireNonNull(why, "why");
        }
    }

    private static final List<Row> ROWS = List.of(
            new Row("tick()V", Shape.EXPLICIT, Disposition.CARRY,
                    "显式方法选择器：名字 + 参数描述符 + 返回类型"),
            new Row("method_30836(Lnet/minecraft/class_1299;[I)Ljava/util/Optional;", Shape.EXPLICIT, Disposition.CARRY,
                    "带数组形参的显式方法选择器，仍是 EXPLICIT"),
            new Row("target:Lnet/minecraft/class_2338;", Shape.EXPLICIT_FIELD, Disposition.CARRY,
                    "字段选择器按 name:descriptor 记"),
            new Row("innerTexture:Ljava/lang/String;", Shape.EXPLICIT_FIELD, Disposition.CARRY,
                    "字段选择器不是畸形，也不是方法"),
            new Row("Lnet/minecraft/class_437;method_25426()V", Shape.QUALIFIED, Disposition.CARRY,
                    "带声明者前缀，查找范围收窄到该类型"),
            new Row("net/minecraft/class_437/method_25426()V", Shape.QUALIFIED, Disposition.CARRY,
                    "斜杠形态的同一件事（refmap 产出）"),
            new Row("tick", Shape.BARE_NAME, Disposition.CARRY,
                    "裸方法名要对着宿主方法表解析：解析不到才算宿主的事，不在这里按形态拒"),
            new Row("<init>", Shape.BARE_NAME, Disposition.CARRY,
                    "构造器是明写的名字，不是畸形"),
            new Row("<init>(I)V", Shape.EXPLICIT, Disposition.CARRY,
                    "带描述符的构造器是显式选择器"),
            new Row("method_18099*", Shape.WILDCARD_ANY, Disposition.GAP,
                    "名字 + 量词：上游 MemberInfo 的 Quantifier.ANY；我们不解释前缀匹配，记缺口继续加载"),
            new Row("*", Shape.WILDCARD_ANY, Disposition.GAP,
                    "裸量词 * = 全部方法（modernfix 的真实写法），同样是我们没实现，不是模组写错"),
            new Row("method_18099+", Shape.WILDCARD_PLUS, Disposition.GAP,
                    "名字 + 量词：上游 MemberInfo 的 Quantifier.PLUS（至少一个匹配）"),
            new Row("+", Shape.WILDCARD_PLUS, Disposition.GAP,
                    "裸量词 + = 至少一个"),
            new Row("/get.*/", Shape.REGEX, Disposition.GAP,
                    "正则选择器：合法形态，v1 不解释，记缺口"),
            new Row("tick(", Shape.MALFORMED, Disposition.REFUSE,
                    "括号不闭合：形态本身不成立，归因在模组侧"),
            new Row("a*b", Shape.MALFORMED, Disposition.REFUSE,
                    "量词只在末尾成立；中间的 * 不是通配"),
            new Row("   ", Shape.MALFORMED, Disposition.REFUSE,
                    "空串/纯空白：没有可解析的形态"));

    private SelectorShapes() {}

    /** 表本身：唯一一份期望。 */
    public static List<Row> rows() {
        return ROWS;
    }

    /** 本仓权威实现的分类：直接由 {@link SelectorResolver#parse} 判定，不另写一份判据。 */
    public static Shape classOf(String selector) {
        return shapeOf(SelectorResolver.parse(selector));
    }

    /** 消费方处置：由分类派生，**不许各消费点自己写一份**。 */
    public static Disposition dispositionOf(String selector) {
        return dispositionOf(classOf(selector));
    }

    /**
     * 选择器原文 + 它从哪一格读出来 → 完整判定。**消费方只调这一个入口**，
     * 不许各自去拼“没写描述符”与“写在 args/kind 上”这两件事：拼错一次，模组就会被告知去改一段本来合法的代码。
     */
    public static Decision decisionOf(String selector, Where where) {
        return decisionOf(classOf(selector), where);
    }

    /** 已分类的形态 + 出处 → 完整判定。 */
    public static Decision decisionOf(Shape shape, Where where) {
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(where, "where");
        if (where != Where.MEMBER && shape == Shape.BARE_NAME) {
            CapabilityGapCodes.Code code = where == Where.AT_ARGS
                    ? CapabilityGapCodes.Code.SELECTOR_DESCRIPTOR_UNDECLARED_AT_ARG
                    : CapabilityGapCodes.Code.SELECTOR_DESCRIPTOR_UNDECLARED_AT_KIND;
            return new Decision(shape, Disposition.GAP, Optional.of(code.code()));
        }
        Disposition disposition = dispositionOf(shape);
        return new Decision(shape, disposition, gapCodeOf(shape));
    }

    /**
     * 每一档缺口都必须带一个已登记的码。
     *
     * <p>没码的缺口在报表里只会被归进「其它」，而「其它」不会有人去偿——这就是一条永远不会归零的债。
     */
    private static Optional<String> gapCodeOf(Shape shape) {
        return switch (shape) {
            case WILDCARD_ANY, WILDCARD_PLUS -> Optional.of(
                    CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code());
            case REGEX -> Optional.of(
                    CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED.code());
            case EXPLICIT, EXPLICIT_FIELD, QUALIFIED, BARE_NAME, MALFORMED -> Optional.empty();
        };
    }

    /** 分类 → 处置的唯一映射。 */
    public static Disposition dispositionOf(Shape shape) {
        Objects.requireNonNull(shape, "shape");
        return switch (shape) {
            case EXPLICIT, EXPLICIT_FIELD, QUALIFIED, BARE_NAME -> Disposition.CARRY;
            case WILDCARD_ANY, WILDCARD_PLUS, REGEX -> Disposition.GAP;
            case MALFORMED -> Disposition.REFUSE;
        };
    }

    /** 把一个已解析出来的形态映射到表里的分类。 */
    public static Shape shapeOf(SelectorResolver.Parsed parsed) {
        Objects.requireNonNull(parsed, "parsed");
        if (parsed instanceof SelectorResolver.Parsed.Explicit) {
            return Shape.EXPLICIT;
        }
        if (parsed instanceof SelectorResolver.Parsed.ExplicitField) {
            return Shape.EXPLICIT_FIELD;
        }
        if (parsed instanceof SelectorResolver.Parsed.Qualified) {
            return Shape.QUALIFIED;
        }
        if (parsed instanceof SelectorResolver.Parsed.Descriptorless) {
            return Shape.BARE_NAME;
        }
        if (parsed instanceof SelectorResolver.Parsed.Wildcard wildcard) {
            return wildcard.quantifier() == SelectorResolver.Quantifier.PLUS ? Shape.WILDCARD_PLUS : Shape.WILDCARD_ANY;
        }
        if (parsed instanceof SelectorResolver.Parsed.Regex) {
            return Shape.REGEX;
        }
        return Shape.MALFORMED;
    }
}
