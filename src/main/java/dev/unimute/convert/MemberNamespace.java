package dev.unimute.convert;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 一个成员选择器写在哪个命名空间里。
 *
 * <p>为什么要显式标出来：refmap 会把命名成员换成 {@code m_267606_} 这种 <b>SRG</b> 名，而宿主索引是
 * intermediary；不标命名空间的话，「解析不到」会被当成「成员不存在」，那是假缺口。
 * 判不出来就标 {@link #UNKNOWN} 并保留原文——<b>「我们不知道」是合法值，猜出来的值不是。</b>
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
        if (SRG_NAME.matcher(name).matches()) {
            return SRG;
        }
        if (name.chars().anyMatch(c -> Character.isUpperCase(c)) || name.contains("_")) {
            return MOJMAP;
        }
        return name.toLowerCase(Locale.ROOT).equals(name) && !name.isEmpty() ? MOJMAP : UNKNOWN;
    }
}
