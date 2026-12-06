package dev.unimute.host;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

/**
 * 原版类的 <b>access 位摘除白名单</b>：只改白名单里点名的类、只摘点名的位，白名单外一个字节都不动。
 *
 * <p><b>为什么需要它。</b>Forge 有几处 API 成立的前提是加载期把原版的 <b>类级</b>修饰符改掉：
 * {@code AbstractIngredient extends Ingredient}（原版 {@code Ingredient} 是 {@code final}）、
 * {@code EnchantmentCategory.create(...)} 要 {@code new} 一个新实例（原版这个枚举是
 * {@code ACC_ABSTRACT}，14 个常量各带 body）。不改这两处，对应的模组调用在链接期/运行期失败，
 * 而报错指向模组自己。
 *
 * <p><b>为什么是白名单而不是「按规则扫」。</b>「把所有 final 类都放开」这种判据会让整份原版面失去 final 语义，
 * 而我们没有任何证据说明那些类需要被继承。白名单的每一行都要写清：摘哪个位、为什么、挂哪条契约——
 * 三样缺一不许进表。
 *
 * <p><b>只摘类级 access 位。</b>{@code private} 构造与包内可见的嵌套类型<b>不开洞</b>：Forge 自己也没给模组
 * 直接 {@code new Ingredient()} 或实现 {@code Ingredient$Value} 的能力，替它开这个口子等于替上游扩面。
 *
 * <p><b>每一次变换都要留痕。</b>启动时打一遍白名单（装配自证），命中时逐条打
 * {@code class-transform target=… removed=… reason=…}，并且这些行进「我们改了什么」那一节
 * （{@link HostLauncher#reportAbandoned}）。静默改字节是本项目里最贵的一类行为：读日志的人会以为
 * 自己看到的是原版。
 */
final class ClassTransforms {

    /**
     * 一行白名单。
     *
     * @param internalName 目标类内部名（{@code net/minecraft/class_1856} 这种形态）
     * @param bits         要摘除的 access 位（{@link Opcodes} 的 {@code ACC_*} 常量按位或）
     * @param removed      那些位的名字，人读用（日志里原样打出来）
     * @param reason       一句话说清为什么这一位必须摘（写给读日志的人，不写给编译器）
     * @param clause       挂的契约条款（必须真实存在于 {@code contracts/clauses.json}）
     */
    record Rule(String internalName, int bits, String removed, String reason, String clause) {

        Rule {
            if (bits == 0) {
                throw new IllegalArgumentException(internalName + " 这一行没有点名要摘的 access 位："
                        + "空行只能是漏写，变换会变成「白名单命中了却什么都不做」");
            }
        }

        String line() {
            return "class-transform target=" + internalName + " removed=" + removed + " reason=" + reason;
        }
    }

    /**
     * 白名单本体。
     *
     * <p>每一条的依据都写在 {@code reason} 里，逐条可复核；要加第三条之前先问：这个类真的需要摘位吗，
     * 还是我们某个补丁的实现写错了？摘位是最贵的修法，它改的是原版语义。
     */
    private static final List<Rule> RULES = List.of(
            new Rule("net/minecraft/class_1856", Opcodes.ACC_FINAL, "ACC_FINAL",
                    "原版 Ingredient 是 ACC_FINAL，Forge 的 AbstractIngredient extends Ingredient"
                            + "（ForgeJavaDocs 1.20.1 Ingredient 页的 Direct Known Subclasses 就是它）；"
                            + "不摘 final 的话 AbstractIngredient 在链接期 NoClassDefFoundError，"
                            + "而报错指向模组。只摘类级 final，private 构造与包内可见的嵌套类型不开洞",
                    "CLS-003"),
            new Rule("net/minecraft/class_1886", Opcodes.ACC_ABSTRACT, "ACC_ABSTRACT",
                    "原版 EnchantmentCategory 是 ACC_ABSTRACT 的枚举（14 个常量各带 body）；"
                            + "Forge 补的 create(String, Predicate) 要 new 一个新实例（见 host/patch/"
                            + "ProgrammaticDonors），abstract 类不能 new。只摘类级 ABSTRACT；"
                            + "成员级（canEnchant 由抽象换具体）由补丁面那一行负责，这里不动任何成员",
                    "CLS-003"));

    private ClassTransforms() {}

    /** 已生效的变换（一行一条，给启动摘要那一节）。 */
    private static final List<String> APPLIED = Collections.synchronizedList(new ArrayList<>());

    /** 命中白名单但目标位上本来就没设——同样要留一行，否则「白名单过期」与「一切正常」长得一样。 */
    private static final List<String> SKIPPED = Collections.synchronizedList(new ArrayList<>());

    /** 同一个类只记一次（重复 define 是执行器缺陷，别让日志被同一个类刷满）。 */
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    private static volatile boolean installed;

    /**
     * 装配点：只打一行白名单自证，不做别的。与 AT / 静态成员补丁同一个时机调用。
     *
     * <p>0 行也照打：{@code entries=0} 与「装配点根本没被调用」在日志里是两件事。
     */
    static void install() {
        if (installed) {
            return;
        }
        installed = true;
        System.out.println("class-transform-whitelist entries=" + RULES.size()
                + (RULES.isEmpty() ? "（本次启动不摘任何原版 access 位）" : ""));
        for (Rule rule : RULES) {
            System.out.println("class-transform-rule " + rule.line() + " clause=" + rule.clause());
        }
    }

    /**
     * 定义前调用：白名单命中就摘位，其余原样返回。
     *
     * <p>返回同一份数组表示「没改」，调用方据此决定要不要报「应用了」。判据用<b>位</b>不用类名：
     * 类名只回答「该不该看」，位才回答「改没改」。
     */
    static byte[] apply(String internalName, byte[] bytes) {
        return ruleFor(internalName).map(rule -> transform(rule, bytes)).orElse(bytes);
    }

    private static Optional<Rule> ruleFor(String internalName) {
        return RULES.stream().filter(rule -> rule.internalName().equals(internalName)).findFirst();
    }

    private static byte[] transform(Rule rule, byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        int before = node.access;
        int after = before & ~rule.bits();
        if (after == before) {
            if (SEEN.add(rule.internalName())) {
                String line = "class-transform target=" + rule.internalName() + " skipped=none removed="
                        + rule.removed() + "（原版字节里这位本来就没设，可能换了 jar 或我们看错了类）";
                SKIPPED.add(line);
                System.out.println(line);
            }
            return bytes;
        }
        node.access = after;
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        byte[] transformed = writer.toByteArray();
        if (SEEN.add(rule.internalName())) {
            APPLIED.add(rule.line() + " clause=" + rule.clause());
            System.out.println(rule.line() + " clause=" + rule.clause());
        }
        return transformed;
    }

    /** 「我们改了什么」那一节的数据：本次启动真正摘过位的原版类，逐条一行。 */
    static List<String> appliedLines() {
        synchronized (APPLIED) {
            return List.copyOf(APPLIED);
        }
    }

    /** 白名单命中但没改的那几行；摘要里单列，不许并进 {@link #appliedLines()}（改与没改是两件事）。 */
    static List<String> skippedLines() {
        synchronized (SKIPPED) {
            return List.copyOf(SKIPPED);
        }
    }

    /** 白名单本身，给摘要与测试读；顺序与装配时打出来的那条一致。 */
    static List<Rule> rules() {
        return RULES;
    }
}
