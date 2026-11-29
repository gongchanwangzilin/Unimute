package dev.unimute.inject;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code @Accessor} / {@code @Invoker} 的目标名推定。
 *
 * <p>上游 {@code AccessorInfo.AccessorName} 在注解没写 {@code value} 时按<b>方法名前缀</b>推出目标成员名：
 * {@code getMouseX} → {@code mouseX}、{@code setMouseX} → {@code mouseX}、{@code callTick} → {@code tick}。
 * 三条规则必须与上游逐字一致，否则同一个模组在 Fabric 上能跑、在我们这里会去读一个不存在的字段：
 *
 * <ol>
 *   <li>前缀表是<b>四组并集</b>（{@code get|is|set|call|invoke|new|create}），不按注解种类收窄：上游
 *       {@code AccessorInfo.java:149} 的 {@code PATTERN} 由 {@code getPrefixList()} 拼出四个
 *       {@code AccessorType} 的并集，所有注解共用；前缀与注解类型不匹配时
 *       {@code AccessorInfo.java:402} 只在 verbose 下警告，照样返回推出的名字。收窄成「@Accessor 只认 get/is/set」
 *       会把 {@code @Accessor callFoo()} 判成推不出目标名——上游能跑、我们判死，是误杀。
 *       {@code new|create} 的<b>原样保留</b>只用于对象工厂的类名比对（{@link #inflectVerbatim}），
 *       出处 {@code InvokerInfo.java:57} 的 {@code AccessorName.of(this.method.name, false)}。</li>
 *   <li>前缀之后必须紧跟一个大写字母（上游正则 {@code ^(prefix)(([A-Z])(.*?))(_\$md.*)?$}）；
 *       小写开头不推——那是模组自己起的名字，猜了就会去读写一个我们编出来的字段。</li>
 *   <li>首字母转小写，<b>但整段全大写时不转</b>（{@code getITEM_ID} → {@code ITEM_ID}）。上游的
 *       {@code isUpperCase} 判断就是这条：常量名不该被拆成 {@code iTEM_ID}。</li>
 * </ol>
 *
 * <p>推不出来时返回空，由解析器带码拒绝；这里不猜、不退回方法名本身。
 */
final class GeneratedNames {

    private GeneratedNames() {}

    /** 按前缀表从方法名推定目标成员名；推不出来返回空。 */
    static Optional<String> inflect(String methodName, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (!methodName.startsWith(prefix)) {
                continue;
            }
            String rest = methodName.substring(prefix.length());
            int marker = rest.indexOf("_$md");
            if (marker >= 0) {
                rest = rest.substring(0, marker);
            }
            if (rest.isEmpty() || !Character.isUpperCase(rest.charAt(0))) {
                continue;
            }
            boolean allUpperCase = rest.equals(rest.toUpperCase(Locale.ROOT));
            return Optional.of(allUpperCase ? rest : Character.toLowerCase(rest.charAt(0)) + rest.substring(1));
        }
        return Optional.empty();
    }

    /**
     * 只为对象工厂判定：前缀之后的名字<b>原样保留</b>，不做首字母小写。
     *
     * <p>上游 {@code InvokerInfo.initType} 用的是 {@code AccessorName.of(method.name, false)}——第二个参数
     * {@code toMemberCase=false} 就是这个意思；而普通转发（{@code getTargetName}）才用会转小写的那一版。
     * 少了这一条，{@code createHost} 会被推成 {@code host}，与目标类简单名 {@code Host} 比不上，
     * 于是一个真正的对象工厂被当成普通转发，目标方法 {@code host} 当然不存在。
     */
    static Optional<String> inflectVerbatim(String methodName, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (!methodName.startsWith(prefix)) {
                continue;
            }
            String rest = methodName.substring(prefix.length());
            int marker = rest.indexOf("_$md");
            if (marker >= 0) {
                rest = rest.substring(0, marker);
            }
            if (rest.isEmpty() || !Character.isUpperCase(rest.charAt(0))) {
                continue;
            }
            return Optional.of(rest);
        }
        return Optional.empty();
    }

    /** 类名最后一段（对象工厂按它判断「造的是不是目标类本身」）。 */
    static String simpleName(String className) {
        String normalized = className.replace('/', '.');
        int dot = normalized.lastIndexOf('.');
        String simple = dot < 0 ? normalized : normalized.substring(dot + 1);
        int nested = simple.lastIndexOf('$');
        return nested < 0 ? simple : simple.substring(nested + 1);
    }
}
