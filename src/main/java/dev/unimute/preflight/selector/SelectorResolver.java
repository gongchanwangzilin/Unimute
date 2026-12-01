package dev.unimute.preflight.selector;

import dev.unimute.preflight.host.HostClassIndex;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 无描述符选择器的两步处理：先分类，再对着宿主结构索引按「方法名 + 参数形态」唯一解析。
 *
 * <h2>两步为什么不能合并</h2>
 *
 * <p>转换阶段手里只有制品，没有宿主字节码；预检阶段才有 {@link HostClassIndex}。所以：
 *
 * <ol>
 *   <li><b>第一步</b>（{@link #parse(String)}，无宿主）：只判选择器的<b>形态</b>——显式 {@code name(descriptor)}、
 *       缺描述符的 {@code name}、正则 {@code /pattern/}、还是语法不成立。缺描述符的选择器在这一步<b>不再拒绝</b>，
 *       而是变成待解析候选；补描述符是猜测，第一阶段绝不补。</li>
 *   <li><b>第二步</b>（{@link #resolve}，需要宿主索引）：在宿主方法表里按方法名取候选，用参数形态（描述符）
 *       判定唯一性：唯一命中即放行并给出真实 {@code name+descriptor}；多个同名候选给出 {@link Code#SELECTOR_AMBIGUOUS}
 *       并<b>列出全部候选</b>；一个都没有给出 {@link Code#SELECTOR_UNRESOLVED}。</li>
 * </ol>
 *
 * <h2>与既有码的分工</h2>
 *
 * <p>这两个码回答的是「选择器写得够不够精确」，修复动作在模组侧（补描述符）；它们与插槽注册表的
 * {@code MIXIN_TARGET_*} 码回答的是「宿主里到底有没有这个成员」，修复动作可能在加载器侧（插槽代数）。
 * 混用会把两种修复动作压成一枚笼统码——那正是本仓库反复打回过的形态。
 *
 * <p>能力边界（写出来而不是省略）：候选只在目标类与其<b>直接父类</b>里取，与
 * {@code JarInjectionTargetRegistry} 的单层继承口径一致；更上层不在索引内时不推断，落入
 * {@link Code#SELECTOR_UNRESOLVED} 并写明已探查的层级。正则选择器（{@code /.../}）需要宿主方法表之外的匹配语义，
 * 本阶段不解释，按未解析处理而不是按名字猜。
 */
public final class SelectorResolver {

    /** 选择器解析失败的精确码。 */
    public enum Code {
        /** 方法名在宿主里对应多个参数形态：不猜，列出候选让模组侧补描述符。 */
        SELECTOR_AMBIGUOUS,
        /** 方法名在已探查的宿主层级里一个候选都没有。 */
        SELECTOR_UNRESOLVED,
        /** 前缀通配形态（{@code name*}）：合法但不做前缀匹配，需要模组侧给出精确成员。 */
        SELECTOR_WILDCARD_UNSUPPORTED;

        public String text() {
            return name();
        }
    }

    /**
     * 通配量词。上游 {@code org.spongepowered.asm.mixin.refmap.MemberInfo} 用<b>选择器末尾的一个字符</b>表达：
     * {@code *} = 全部（零个或多个），{@code +} = 至少一个。两者在「零匹配算不算失败」上相反，所以分成两档——
     * 合成一类，下游就必须回头去猜原文。
     */
    public enum Quantifier {
        /** {@code name*}：全部匹配。裸 {@code *} 的前缀为空。 */
        ANY("*"),
        /** {@code name+}：至少一个匹配。裸 {@code +} 的前缀为空。 */
        PLUS("+");

        private final String marker;

        Quantifier(String marker) {
            this.marker = marker;
        }

        /** 写在选择器末尾的那个字符。 */
        public String marker() {
            return marker;
        }
    }

    /** 第一步的形态分类：只描述选择器长什么样，不碰宿主。 */    public sealed interface Parsed {
        /** 显式 {@code name(descriptor)}：不需要宿主解析，原样通过。 */
        record Explicit(String name, String descriptor) implements Parsed {
            public String member() {
                return name + descriptor;
            }
        }

        /** 只有方法名，缺描述符：待宿主第二阶段解析。 */
        record Descriptorless(String name) implements Parsed {}

        /** {@code /pattern/} 形态的正则选择器：v1 不解释。 */
        record Regex(String pattern) implements Parsed {}

        /**
         * 通配选择器：{@code name*} / {@code name+} / 裸 {@code *} / 裸 {@code +}。Mixin 自己支持，v1 不做匹配。
         *
         * <p>它与「畸形」是两件事：通配是<b>合法形态但我们不解释</b>，畸形是<b>形态本身不成立</b>。
         * 压在一起会让模组侧收到「你写错了」的错误归因——真实制品里 {@code method_18099*}、
         * {@code <init>*}，以及 modernfix 的裸 {@code *} 都是这个形态。
         *
         * <p>{@code prefix} 为空表示「裸量词」：上游 {@code MemberInfo#quantifier} 里 {@code *} 就是「全部方法」，
         * 前缀为空是它的合法取值，不是缺名字。
         */
        record Wildcard(String prefix, Quantifier quantifier) implements Parsed {

            /** 只有 {@code *} 的便捷构造（既有的调用点与用例都用这一种）。 */
            public Wildcard(String prefix) {
                this(prefix, Quantifier.ANY);
            }

            /** 选择器原文：前缀 + 量词标记。 */
            public String selector() {
                return prefix + quantifier.marker();
            }
        }

        /**
         * 带声明者前缀的成员选择器：{@code Lowner;name(descriptor)ret}。
         *
         * <p>Mixin 允许这么写（{@code @At} 与部分 refmap 产出都是这个形态），它的语义是
         * 「这个成员声明在 owner 上」，比裸名更强而不是更弱——前缀不是要丢掉的噪声，
         * 它把查找范围从「目标类的整条继承链」收窄到一个具体类型。
         */
        record Qualified(String owner, String member, QualifierForm form) implements Parsed {

            /**
             * 兼容入口：既有调用点只认「{@code Lowner;member}」那种写法，按那一档记账。
             *
             * <p>新代码请用三参数构造器：形态本身是判定的一部分，默认值会把「这次是哪种写法」抹掉。
             */
            public Qualified(String owner, String member) {
                this(owner, member, QualifierForm.SEMICOLON);
            }
        }

        /**
         * 声明者前缀的两种写法。两者的语义相同（成员声明在 owner 上），但**来源不同**：
         * {@code Lowner;member} 是 Mixin 注解与部分 refmap 的写法，{@code owner/member} 是 refmap 的另一种产出形态。
         *
         * <p>为什么要记它：将来有人问「你们怎么理解 {@code a/b()V}」，答案必须是「按带 owner 的成员选择器理解，
         * 用的是斜杠形态」，而不是一句「我们认得」。留痕比多一个枚举值贵得多。
         */
        public enum QualifierForm {
            /** {@code Lnet/minecraft/class_437;method_25426()V} */
            SEMICOLON,
            /** {@code net/minecraft/class_437/method_25426()V} */
            SLASH,
            /**
             * {@code WorldChunk$WrappedBlockEntityTickInvoker.field_27228:Lnet/minecraft/class_5562;}。
             *
             * <p>上游 {@code MemberInfo.parse} 先按**最后一个** {@code .} 拆出 owner，再按 {@code :} 拆描述符；
             * 拒绝这个形态就是误杀——它和另外两种前缀写法语义相同，只是来源不同。
             */
            DOT
        }

        /**
         * 带描述符的字段选择器：{@code name:Ldesc;} / {@code name:I}。
         *
         * <p>这是 Mixin 的字段选择器语法，也是真实 refmap 里字段条目的原文字节。它必须与
         * {@link Malformed} 分开：摘掉方法那一支的判据会把制品原始数据判成「语法不成立」，
         * 真实制品 c2me 的 63 条字段选择器正是这么被误判成 MALFORMED 的。
         */
        record ExplicitField(String name, String descriptor) implements Parsed {
            public String member() {
                return name + ":" + descriptor;
            }
        }

        /** 语法不成立（空串、含空白、括号不闭合等）。 */
        record Malformed(String text) implements Parsed {}
    }

    /** 第二步的结果：唯一解析、多候选、无候选，三者互斥且都带证据。 */
    public sealed interface Resolution {
        /**
         * 唯一解析。
         *
         * @param member     真实的 {@code name+descriptor}
         * @param declaredBy 声明该方法的宿主类（目标类自身或其直接父类）
         */
        record Unique(String member, String declaredBy) implements Resolution {}

        /**
         * 同名多候选。
         *
         * @param name       选择器里的方法名
         * @param candidates 全部同名候选（{@code name+descriptor}，升序）
         */
        record Ambiguous(String name, List<String> candidates) implements Resolution {
            public Ambiguous {
                candidates = List.copyOf(candidates);
            }

            public Code code() {
                return Code.SELECTOR_AMBIGUOUS;
            }

            public String detail() {
                return "选择器 \"" + name + "\" 在宿主里有 " + candidates.size() + " 个同名候选取法（参数形态不同）: "
                        + String.join("、", candidates) + "；不按名字猜参数形态，需要模组侧补全方法描述符";
            }
        }

        /**
         * 前缀通配形态：合法形态、但我们不做前缀匹配。
         *
         * <p>单独一种记录而不是复用 {@link Unresolved}，因为它带着自己的码——把「我们不解释这种形态」
         * 混进 {@code SELECTOR_UNRESOLVED}（家在宿主里没有这个成员），模组侧会收到错误的修复动作。
         */
        record WildcardUnsupported(String selector, String reason) implements Resolution {
            public Code code() {
                return Code.SELECTOR_WILDCARD_UNSUPPORTED;
            }

            public String detail() {
                return "选择器 \"" + selector + "\" 是前缀通配形态: " + reason;
            }
        }

        /**
         * 已探查范围内没有候选。
         *
         * @param name      选择器里的方法名
         * @param reason    已探查到哪一层、为什么仍不成立
         */
        record Unresolved(String name, String reason) implements Resolution {
            public Code code() {
                return Code.SELECTOR_UNRESOLVED;
            }

            public String detail() {
                return "选择器 \"" + name + "\" 无法解析: " + reason;
            }
        }
    }

    private static final String VALUE_TYPE = "\\[*(?:[BCDFIJSZ]|L[^;\\s]+;)";
    private static final Pattern EXPLICIT = Pattern.compile(
            "([A-Za-z0-9_$<>]+)(\\((?:\\[*(?:[BCDFIJSZ]|L[^;\\s]+;))*\\)(?:" + VALUE_TYPE + "|V))");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_$<>]+");
    /** 字段选择器：{@code name:字段描述符}。方法那一支要求括号，字段这一支没有括号。 */
    private static final Pattern EXPLICIT_FIELD =
            Pattern.compile("([A-Za-z0-9_$<>]+):(" + VALUE_TYPE + ")");

    /** 声明者前缀里的类路径：内部名，可带前导 L。不是类路径的前缀（例如构造器描述符）不算。 */
    private static final Pattern CLASS_PATH = Pattern.compile("L?[A-Za-z0-9_$/]+");

    /** 点号 owner 的类路径：内部名或点号类名，可带前导 L。 */
    private static final Pattern DOTTED_PATH = Pattern.compile("L?[A-Za-z0-9_$./]+");
    private static final String ROOT_CLASS = "java.lang.Object";

    private SelectorResolver() {}

    /** 选择器末尾的量词字符：{@code *} = 全部，{@code +} = 至少一个；都不是就空。 */
    private static Optional<Quantifier> quantifierOf(String text) {
        if (text.endsWith(Quantifier.ANY.marker())) {
            return Optional.of(Quantifier.ANY);
        }
        if (text.endsWith(Quantifier.PLUS.marker())) {
            return Optional.of(Quantifier.PLUS);
        }
        return Optional.empty();
    }

    /** 第一步：分类选择器形态。绝不补描述符、绝不按名字猜成员。 */
    public static Parsed parse(String selector) {
        if (selector == null) {
            throw new IllegalArgumentException("选择器不得为空");
        }
        String text = selector.trim();
        if (text.isEmpty()) {
            return new Parsed.Malformed(text);
        }
        int qualifier = text.indexOf(';');
        if (qualifier > 1 && CLASS_PATH.matcher(text.substring(0, qualifier)).matches()) {
            int start = text.startsWith("L") ? 1 : 0;
            return new Parsed.Qualified(
                    text.substring(start, qualifier), text.substring(qualifier + 1), Parsed.QualifierForm.SEMICOLON);
        }
        // 斜杠形态：`owner/member`。refmap 产出里很常见，从前判 MALFORMED 会误杀正常模组——
        // 前缀不是噪声，它把查找范围收窄到那个类型，比裸名更强。
        int slash = text.lastIndexOf('/');
        if (slash > 0 && CLASS_PATH.matcher(text.substring(0, slash)).matches()) {
            String member = text.substring(slash + 1);
            if (NAME.matcher(member).matches()
                    || EXPLICIT.matcher(member).matches()
                    || EXPLICIT_FIELD.matcher(member).matches()) {
                return new Parsed.Qualified(text.substring(0, slash), member, Parsed.QualifierForm.SLASH);
            }
        }
        // 点号形态：`owner.member`。只有成员那一支**带描述符**才认：否则 `com.example.Foo` 这种裸类名
        // 会被拆成 owner+member，把「目标根本没写成员」说成另一个结论。
        int dot = text.lastIndexOf('.');
        if (dot > 0) {
            String owner = text.substring(0, dot);
            String member = text.substring(dot + 1);
            if (DOTTED_PATH.matcher(owner).matches()
                    && (EXPLICIT.matcher(member).matches() || EXPLICIT_FIELD.matcher(member).matches())) {
                return new Parsed.Qualified(owner, member, Parsed.QualifierForm.DOT);
            }
        }
        if (text.length() > 1 && text.startsWith("/") && text.endsWith("/")) {
            return new Parsed.Regex(text.substring(1, text.length() - 1));
        }
        Optional<Quantifier> quantifier = quantifierOf(text);
        if (quantifier.isPresent()) {
            String head = text.substring(0, text.length() - 1);
            if (head.isEmpty() || NAME.matcher(head).matches()) {
                // 裸量词（前缀为空）也是合法形态：上游 * 就是「全部方法」，不是缺了名字。
                return new Parsed.Wildcard(head, quantifier.get());
            }
            return new Parsed.Malformed(text);
        }
        if (NAME.matcher(text).matches()) {
            return new Parsed.Descriptorless(text);
        }
        Matcher explicit = EXPLICIT.matcher(text);
        if (explicit.matches()) {
            return new Parsed.Explicit(explicit.group(1), explicit.group(2));
        }
        Matcher field = EXPLICIT_FIELD.matcher(text);
        if (field.matches()) {
            return new Parsed.ExplicitField(field.group(1), field.group(2));
        }
        return new Parsed.Malformed(text);
    }

    /**
     * 第二步：对着宿主结构索引解析选择器。
     *
     * <p>显式描述符原样通过（放行判据由插槽注册表负责）；缺描述符的按方法名取候选，唯一才放行。
     * 正则与畸形选择器不解析：它们的修复动作是重写选择器，不是补描述符。
     */
    public static Resolution resolve(HostClassIndex index, String targetClass, String selector) {
        if (index == null) {
            throw new IllegalArgumentException("宿主类索引不得为空");
        }
        if (targetClass == null || targetClass.isBlank()) {
            throw new IllegalArgumentException("解析选择器必须给出目标类");
        }
        Parsed parsed = parse(selector);
        if (parsed instanceof Parsed.Explicit explicit) {
            return new Resolution.Unique(explicit.member(), targetClass.replace('/', '.'));
        }
        if (parsed instanceof Parsed.ExplicitField field) {
            return new Resolution.Unique(field.member(), targetClass.replace('/', '.'));
        }
        if (parsed instanceof Parsed.Regex regex) {
            return new Resolution.Unresolved(
                    "/" + regex.pattern() + "/",
                    "正则选择器需要宿主方法表之外的匹配语义，v1 不做正则匹配推断");
        }
        if (parsed instanceof Parsed.Wildcard wildcard) {
            return new Resolution.WildcardUnsupported(
                    wildcard.selector(),
                    "通配量词 " + wildcard.quantifier().marker() + "（"
                            + (wildcard.quantifier() == Quantifier.PLUS ? "至少一个匹配" : "全部匹配")
                            + "）要在宿主方法表上做多重命中，v1 不做；这是「我们不解释这种形态」，不是「宿主里没有这个成员」，"
                            + "修复动作在模组侧补精确成员名或描述符");
        }
        if (parsed instanceof Parsed.Malformed malformed) {
            return new Resolution.Unresolved(malformed.text(), "选择器语法不成立，既不是 name(descriptor) 也不是裸方法名");
        }
        if (parsed instanceof Parsed.Qualified qualified) {
            return resolve(index, qualified.owner().replace('/', '.'), qualified.member());
        }
        Parsed.Descriptorless descriptorless = (Parsed.Descriptorless) parsed;
        return resolveName(index, targetClass.replace('/', '.'), descriptorless.name());
    }

    private static Resolution resolveName(HostClassIndex index, String className, String name) {
        Optional<HostClassIndex.ClassFacts> facts = index.facts(className);
        if (facts.isEmpty()) {
            return new Resolution.Unresolved(name, "宿主字节码索引里没有类 " + className);
        }
        HostClassIndex.ClassFacts own = facts.get();
        Resolution ownCandidates = byName(own.methods(), name, className);
        if (ownCandidates != null) {
            return ownCandidates;
        }
        Optional<String> superName = own.superClassName().filter(candidate -> !ROOT_CLASS.equals(candidate));
        if (superName.isPresent()) {
            String parentName = superName.get();
            Optional<HostClassIndex.ClassFacts> parent = index.facts(parentName);
            if (parent.isPresent()) {
                Resolution inherited = byName(parent.get().methods(), name, parentName);
                if (inherited != null) {
                    return inherited;
                }
                return new Resolution.Unresolved(
                        name,
                        "宿主类 " + className + " 与直接父类 " + parentName + " 都没有名为 " + name
                                + " 的方法；继承推断只做一层（v1 能力边界），更上层不在本次探查范围内");
            }
            return new Resolution.Unresolved(
                    name,
                    "宿主类 " + className + " 没有名为 " + name + " 的方法，直接父类 " + parentName
                            + " 不在宿主索引内，无法判定它是否声明在更上层");
        }
        return new Resolution.Unresolved(
                name, "宿主类 " + className + " 没有名为 " + name + " 的方法，且其直接父类为 " + ROOT_CLASS + "（或无父类）");
    }

    /**
     * 按方法名取候选并判唯一性。
     *
     * @return {@code null} 表示该类一个同名方法都没有，交由调用方继续探查父类
     */
    private static Resolution byName(Set<String> methods, String name, String declaredBy) {
        Set<String> candidates = new TreeSet<>();
        String prefix = name + "(";
        for (String method : methods) {
            if (method.startsWith(prefix)) {
                candidates.add(method);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() == 1) {
            return new Resolution.Unique(candidates.iterator().next(), declaredBy);
        }
        return new Resolution.Ambiguous(name, List.copyOf(new LinkedHashSet<>(candidates)));
    }
}
