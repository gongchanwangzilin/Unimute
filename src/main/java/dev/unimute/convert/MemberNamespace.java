package dev.unimute.convert;

import java.util.regex.Pattern;

/**
 * 一个成员选择器写在哪个命名空间里。
 *
 * <p>为什么要显式标出来：refmap 会把命名成员换成 {@code m_267606_} 这种 <b>SRG</b> 名，而宿主索引是
 * intermediary；不标命名空间的话，「解析不到」会被当成「成员不存在」，那是假缺口。
 * 判不出来就标 {@link #UNKNOWN} 并保留原文——<b>「我们不知道」是合法值，猜出来的值不是。</b>
 *
 * <h2>这里为什么<b>不</b>读版本档案（{@code MappingProfile}）</h2>
 *
 * <p>本类型问的是「<b>这个名字长什么样</b>」，不是「<b>这个版本用哪套命名空间</b>」。前者是形态判据，
 * 后者才是档案回答的事；1.20.1 的制品里 {@code method_} / {@code m_} / 驼峰三种形态<b>同时存在</b>，
 * 只有判形态才能把「已经是运行期名」与「还是 SRG」分开——这正是本类存在的理由。
 *
 * <p>档案里没有「名字形态」这一槽，硬塞 {@code runtimeNamespace} 会让判据从「能分三类」退化成
 * 「只能分两类」（运行期名 / 不是运行期名），SRG 与 mojmap 混成一桶。<b>那是判据退化，比留一处
 * 字面量更坏。</b>
 *
 * <p><b>结论（已裁决）：形态判据不进档案，归本类。</b>理由不是「暂时没槽位」，而是槽位本身不该存在——
 * 名字形态不随 Minecraft 版本变（1.20.1 与将来的版本认的是同三种形态），把它搬进按版本分文件的档案，
 * 等于让同一份判据随版本各存一份，任何一版写漏都会那版整批成员归错空间。
 *
 * <p>所以此处留着形态字面量是<b>判据的选择</b>，不是未偿的债。
 */
public enum MemberNamespace {
    /** intermediary：{@code method_1234} / {@code field_1234} / {@code class_1234}。 */
    INTERMEDIARY,
    /** SRG（Forge 的中间名）：{@code m_267606_} / {@code f_12345_} / {@code p_1234_}。 */
    SRG,
    /** mojmap 或 yarn 的命名名：{@code add} / {@code moveToNextVertex}。 */
    MOJMAP,
    /** 模组自己的类成员：带 {@code $} 的自合成名、或带 mixin 包前缀。 */
    MOD_OWN,
    /** 判不出来。 */
    UNKNOWN;

    private static final Pattern INTERMEDIARY_NAME = Pattern.compile("(method|field|class)_\\d+");
    private static final Pattern SRG_NAME = Pattern.compile("[mfp]_\\d+_");

    /** 官方名（小驼峰标识符）：{@code tick}、{@code onInitialize}。其余形态判不出来，走 {@link #UNKNOWN}。 */
    private static final Pattern MOJMAP_NAME = Pattern.compile("[a-z][a-zA-Z0-9]*");

    /**
     * MCP 的「SRG + 类型后缀」形态：{@code f_92940_F}、{@code f_1234_I}。
     *
     * <p>它是 Forge 生产制品里的真实写法（{@code Jade-1.20.1-Forge-11.13.3} 的
     * {@code StringRenderOutputMixin} 五个 {@code @Shadow} 全是 {@code f_92940_F} … {@code f_92944_F}，
     * refmap 里没有这五条的键）：SRG 名再缀一个 MCP 基本类型码。只认 {@code [mfp]_<数字>_<单个类型码>}，
     * 不认别的尾巴——多认一格就是把普通名字吞进 SRG 桶。
     *
     * <p>不认它的直接后果：这五个 {@code @Shadow} 会带着 SRG 原文进合入阶段，宿主索引里当然没有
     * {@code f_92940_F}，于是报 {@code MERGE_SHADOW_MEMBER_ABSENT}——看起来像「成员不存在」，
     * 其实是我们没投影。
     */
    private static final Pattern SRG_TYPED_NAME = Pattern.compile("[mfp]_\\d+_[BCDFIJSZV]");

    /**
     * 去掉 MCP 的类型后缀：{@code f_92940_F} → {@code f_92940_}。其它形态原样返回。
     *
     * <p>映射表里没有带后缀的键（那一段是 MCP 的显示约定，不是成员名的一部分），查表前必须剥掉。
     */
    public static String srgBase(String member) {
        return member != null && SRG_TYPED_NAME.matcher(member).matches()
                ? member.substring(0, member.length() - 2) + "_"
                : member;
    }

    /**
     * 判一个选择器的命名空间：只看名字形态，不猜它指向谁。
     *
     * @param selector      {@code name} 或 {@code name(descriptor)} 或 {@code Lclass;name(...)}
     * @param modPackages   制品自己的包前缀（mixin 配置的 {@code package}），用于认出模组自有成员
     */
    /** Mixin 的「归属限定」选择器：{@code Lowner;name(desc)ret}，成员声明在那个 owner 上。 */
    public record QualifiedSelector(String owner, String member) {}

    /**
     * 解析归属限定形态（iris 全件都用它：{@code Lnet/minecraft/class_761;method_22710(...)V}）。
     *
     * <p>这是 Mixin 的**合法语法**，不是畸形选择器：它把「成员声明在哪个类上」写进了选择器里。
     * 不解析就会把整串当成成员名去查，于是查不到——那是我们没实现这种形态，不是成员不存在。
     * 只认 {@code L…;} 前缀且后面还有成员名的情况，其余原样交回调用方。
     */
    public static java.util.Optional<QualifiedSelector> parseQualified(String selector) {
        if (selector.isEmpty() || selector.charAt(0) != 'L') {
            return java.util.Optional.empty();
        }
        int semicolon = selector.indexOf(';');
        if (semicolon <= 1 || semicolon == selector.length() - 1) {
            return java.util.Optional.empty();
        }
        String owner = selector.substring(1, semicolon).replace('/', '.');
        String member = selector.substring(semicolon + 1);
        return member.isBlank()
                ? java.util.Optional.empty()
                : java.util.Optional.of(new QualifiedSelector(owner, member));
    }

    /**
     * 第三桶：**形态我们认不出**的选择器。
     *
     * <p>三个条件同时成立才算：目标是 {@code net.minecraft.*}（模组自己的类本来就不重映射，命名名是对的）、
     * 选择器不是通配也不是构造器、名字不是 intermediary/SRG。这种选择器配不上任何映射来源，
     * 我们既不能解析它，也不能断言它不存在——记我方债，不记模组缺陷。
     *
     * <p>反过来 {@code method_}/{@code field_} 形即使查不到也**不算**这一桶：那是索引缺接口/父类成员视图，
     * 出处是索引。两种混成一个数，就是把我们的账记到模组头上。
     */
    public static boolean unrecognizedShape(String targetClass, String selector, String modPackage) {
        if (!targetClass.startsWith("net.minecraft.")) {
            return false;
        }
        if (isWildcardQuantifier(selector)
                || selector.startsWith("<init>")
                || selector.startsWith("<clinit>")) {
            return false;
        }
        MemberNamespace space = classify(selector, java.util.List.of(modPackage));
        return space != INTERMEDIARY && space != SRG;
    }

    /**
     * 通配量词形态：{@code "*"}（全部）、{@code "name*"}（前缀）、{@code "name+"}（含子类/全部重载）。
     *
     * <p>它们是 Mixin 的合法写法，缺的是我们这边「一条注入对应多个落点」的多值入口。所以既不进
     * 「形态我们认不出」那一桶（那会变成假缺口指向模组），也不判死制品：由缺口键
     * {@code mixinSelector.wildcard} 逐条点名。
     */
    public static boolean isWildcardQuantifier(String selector) {
        return selector != null && (selector.endsWith("*") || selector.endsWith("+"));
    }

    /**
     * 本枚举到 IR 那一列的映射：{@link dev.unimute.ir.UmIr.MemberNamespace} 与这里同形，
     * 但两处各写一份 switch 会漂移（一边加值、另一边忘了），所以只在这里折一次。
     */
    public dev.unimute.ir.UmIr.MemberNamespace ir() {
        return switch (this) {
            case INTERMEDIARY -> dev.unimute.ir.UmIr.MemberNamespace.INTERMEDIARY;
            case SRG -> dev.unimute.ir.UmIr.MemberNamespace.SRG;
            case MOJMAP -> dev.unimute.ir.UmIr.MemberNamespace.MOJMAP;
            case MOD_OWN -> dev.unimute.ir.UmIr.MemberNamespace.MOD_OWN;
            case UNKNOWN -> dev.unimute.ir.UmIr.MemberNamespace.UNKNOWN;
        };
    }

    public static MemberNamespace classify(String selector, java.util.Collection<String> modPackages) {
        if (selector == null || selector.isBlank()) {
            return UNKNOWN;
        }
        String name = selector;
        int semicolon = selector.indexOf(';');
        if (selector.startsWith("L") && semicolon > 0) {
            name = selector.substring(semicolon + 1);
        }
        int paren = name.indexOf('(');
        if (paren > 0) {
            name = name.substring(0, paren);
        }
        // 字段形态 {@code field_34556:Lnet/minecraft/class_7522;}：描述符挂在冒号后面。
        int colon = name.indexOf(':');
        if (colon > 0) {
            name = name.substring(0, colon);
        }
        if (name.contains("$") && !name.startsWith("method_") && !name.startsWith("field_")) {
            return MOD_OWN;
        }
        for (String prefix : modPackages) {
            if (!prefix.isBlank() && name.startsWith(prefix)) {
                return MOD_OWN;
            }
        }
        if (INTERMEDIARY_NAME.matcher(name).matches()) {
            return INTERMEDIARY;
        }
        // SRG 一定是 <字母>_<数字>_ 三段式，且被下划线包住；先判它再判普通命名名，
        // 否则 m_267606_ 会被当成「带下划线的普通方法名」。
        if (SRG_NAME.matcher(name).matches() || SRG_TYPED_NAME.matcher(name).matches()) {
            return SRG;
        }
        if (name.chars().anyMatch(c -> Character.isUpperCase(c)) || name.contains("_")) {
            return MOJMAP;
        }
        // 走到这里只剩「不含大写、不含下划线」的名字。此前这一行写的是
        // `name.toLowerCase().equals(name) && !name.isEmpty() ? MOJMAP : UNKNOWN`——而上面那行的条件
        // 已经保证不含大写、`:144` 已保证非空，所以那个三元**恒真**，UNKNOWN 这一档从来没有产出过。
        // 恒真的代价是：`foo-bar`、`a b`、`Js$Thing.x` 这类我们其实判不出的形态，被静默标成官方名，
        // 然后拿它去查官方名索引；查不到时报表会写成「成员不存在」——那是把「我们判不出」记成制品缺陷。
        // 能解释成官方名的形态只有一种：小驼峰标识符。其余一律 UNKNOWN（「写了名字、判不出来」是合法值）。
        return MOJMAP_NAME.matcher(name).matches() ? MOJMAP : UNKNOWN;
    }
}
