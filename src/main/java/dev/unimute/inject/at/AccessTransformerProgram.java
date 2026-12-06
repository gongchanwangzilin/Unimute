package dev.unimute.inject.at;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 一次启动的 Access Transformer 程序：已解析、已投影到 intermediary 的规则表 + 类变换。
 *
 * <h2>一条规则命中时打什么</h2>
 *
 * <p>每一处命中一行自证：
 * {@code access-transform target=<类> member=<名+描述符> from=<旧访问> to=<新访问> source=<来源>:<行号>}。
 * 没有这一行，「AT 规则读进来了但一条没命中」与「一切正常」在日志里长得一样——上一轮就是这样
 * 隔着整整一轮才发现 457 条规则一条没生效。
 *
 * <h2>访问位怎么改（按上游 {@code getFixedAccess}）</h2>
 *
 * <p>可见性<b>只会变宽、不会变窄</b>：规则要 {@code private} 而成员现在是 {@code public} 时保持
 * {@code public}（上游 {@code AccessTransformer#getFixedAccess} 就是这么写的）。因此「两个模组对同一目标
 * 要求不同档位」天然收敛到更宽的那个；我们额外打一行 {@code access-transform-conflict} 把这件事实说出来，
 * 不让它成为「碰巧先到的那条赢了」。
 *
 * <p>{@code final} 只在规则带 {@code -f}/{@code +f} 时动——{@code public} 不等于「顺手清 final」。
 *
 * <h2>不改非目标的访问</h2>
 *
 * <p>成员按<b>名字 + 描述符</b>精确匹配；规则没写描述符时（字段，或老写法的方法）才按名字匹配，
 * 且会在 {@code access-transform-name-only} 行里说明这条规则可能命中同名重载。
 */
public final class AccessTransformerProgram {

    /** 已投影到宿主命名空间的一条规则。 */
    public record ResolvedRule(
            String target,
            AccessTransformerRule.Target kind,
            Set<String> memberNames,
            String descriptor,
            AccessTransformerRule.AccessLevel access,
            AccessTransformerRule.FinalMode finalMode,
            String source,
            int line,
            String raw) {

        public ResolvedRule {
            java.util.Objects.requireNonNull(target, "target");
            java.util.Objects.requireNonNull(kind, "kind");
            memberNames = Set.copyOf(memberNames);
            java.util.Objects.requireNonNull(descriptor, "descriptor");
            java.util.Objects.requireNonNull(access, "access");
            java.util.Objects.requireNonNull(finalMode, "finalMode");
            java.util.Objects.requireNonNull(source, "source");
            java.util.Objects.requireNonNull(raw, "raw");
            if (kind == AccessTransformerRule.Target.CLASS && !memberNames.isEmpty()) {
                throw new IllegalArgumentException("类级规则不该带成员名：" + raw);
            }
            if (kind != AccessTransformerRule.Target.CLASS && memberNames.isEmpty()) {
                throw new IllegalArgumentException("成员级规则没有解析出成员名：" + raw);
            }
        }

        /** 自证行里的 {@code member=}。 */
        public String memberLabel() {
            if (kind == AccessTransformerRule.Target.CLASS) {
                return "<class>";
            }
            String name = memberNames.size() == 1 ? memberNames.iterator().next() : memberNames.toString();
            return name + descriptor;
        }

        public String origin() {
            return source + ":" + line;
        }

        String targetKey() {
            return target + "#" + (kind == AccessTransformerRule.Target.CLASS ? "<class>" : memberLabel());
        }
    }

    /** 一条具名缺口：目标类/成员在宿主里不存在，或这条规则一次都没命中。 */
    public record Gap(String code, String subject, String detail) {

        public String line() {
            return "access-transform-gap code=" + code + " subject=" + subject + " detail=" + detail;
        }
    }

    private final Map<String, List<ResolvedRule>> byTarget;

    private final Set<String> nestedTargets;

    private final List<Gap> gaps = Collections.synchronizedList(new ArrayList<>());

    private final Set<String> reportedGaps = Collections.synchronizedSet(new LinkedHashSet<>());

    private final java.util.concurrent.atomic.AtomicInteger alreadyWider =
            new java.util.concurrent.atomic.AtomicInteger();

    private final java.util.concurrent.atomic.AtomicInteger innerEntries =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * 已经打出去的 {@code access-transform} 自证行数。
     *
     * <p>这个数必须与日志里 {@code access-transform target=} 的行数<b>逐条相等</b>——它是「摘要里的 applied
     * 到底对应多少行证据」的唯一判据。内嵌类那条只计数不打印，所以另记 {@link #innerEntries}，
     * 两者相加才是真正改写的处数。
     */
    private final java.util.concurrent.atomic.AtomicInteger witnessed =
            new java.util.concurrent.atomic.AtomicInteger();

    private volatile boolean appliedReported;

    public AccessTransformerProgram(List<ResolvedRule> rules) {
        Map<String, List<ResolvedRule>> grouped = new LinkedHashMap<>();
        for (ResolvedRule rule : rules) {
            grouped.computeIfAbsent(rule.target(), unused -> new ArrayList<>()).add(rule);
        }
        Map<String, List<ResolvedRule>> immutable = new LinkedHashMap<>();
        grouped.forEach((target, list) -> immutable.put(target, List.copyOf(list)));
        this.byTarget = Collections.unmodifiableMap(immutable);
        Set<String> nested = new LinkedHashSet<>();
        for (String target : byTarget.keySet()) {
            if (target.indexOf('$') >= 0) {
                nested.add(target);
            }
        }
        this.nestedTargets = Collections.unmodifiableSet(nested);
        reportConflicts();
    }

    public int ruleCount() {
        return byTarget.values().stream().mapToInt(List::size).sum();
    }

    /** 这个类（intermediary）有几条规则；0 表示它不归 AT 管。 */
    public int ruleCount(String target) {
        return byTarget.getOrDefault(target, List.of()).size();
    }

    public int classCount() {
        return byTarget.size();
    }

    /** 已打出的 {@code access-transform target=} 行数；摘要里的 {@code applied=} 就是它。 */
    public int appliedCount() {
        return witnessed.get();
    }

    /** 这个类的字节要不要过 {@link #apply}：自己有规则，或它的常量池点到了某个被放宽的嵌套类。 */
    public boolean needsTransform(String internalName, byte[] bytes) {
        if (byTarget.containsKey(internalName)) {
            return true;
        }
        for (String nested : nestedTargets) {
            if (contains(bytes, nested)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 应用规则。没有命中任何变化时返回<b>同一个数组对象</b>：调用方据此区分「改了」与「没改」，
     * 也保证白名单外/无规则类一个字节不动。
     */
    public byte[] apply(String internalName, byte[] bytes) {
        List<ResolvedRule> rules = byTarget.getOrDefault(internalName, List.of());
        boolean innerReference = false;
        for (String nested : nestedTargets) {
            if (contains(bytes, nested)) {
                innerReference = true;
                break;
            }
        }
        if (rules.isEmpty() && !innerReference) {
            return bytes;
        }
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        Visitor visitor = new Visitor(internalName, rules, writer);
        reader.accept(visitor, 0);
        if (!visitor.changed) {
            visitor.reportUnmatched();
            return bytes;
        }
        if (!appliedReported) {
            appliedReported = true;
            System.out.println("access-transformers applied class=" + internalName + " rules=" + rules.size()
                    + " hits=" + visitor.hits + "（首次真正改写字节；逐条自证见其后的 access-transform 行）");
        }
        visitor.reportUnmatched();
        return writer.toByteArray();
    }

    /**
     * 把解析结果整批打一行：读过多少处、多少条、多少类。0 条也要打——{@code rules=0} 与
     * 「装配点根本没被调用」在日志里是两件事。
     */
    public String summary() {
        return "access-transformers applied sites=" + appliedCount() + " classes=" + classCount()
                + " rules=" + ruleCount() + " inner-entries=" + innerEntries.get()
                + " already-wider=" + alreadyWider.get() + " gaps=" + gaps.size()
                + "（applied 必须等于日志里 access-transform target= 的行数；"
                + "inner-entries 只改引用方 InnerClasses 表、不逐条打印）";
    }

    /** 两条规则要不同的可见性时，把「取更宽的那个」这件事说出来（上游行为，但必须可见）。 */
    private void reportConflicts() {
        Map<String, List<ResolvedRule>> byTargetKey = new LinkedHashMap<>();
        for (List<ResolvedRule> rules : byTarget.values()) {
            for (ResolvedRule rule : rules) {
                byTargetKey.computeIfAbsent(rule.targetKey(), unused -> new ArrayList<>()).add(rule);
            }
        }
        for (Map.Entry<String, List<ResolvedRule>> entry : byTargetKey.entrySet()) {
            List<ResolvedRule> rules = entry.getValue();
            if (rules.size() < 2) {
                continue;
            }
            AccessTransformerRule.AccessLevel widest = widest(rules);
            boolean differs = rules.stream().anyMatch(rule -> rule.access() != widest);
            boolean finalConflict = rules.stream().anyMatch(rule -> rule.finalMode() == AccessTransformerRule.FinalMode.ADD)
                    && rules.stream().anyMatch(rule -> rule.finalMode() == AccessTransformerRule.FinalMode.REMOVE);
            if (!differs && !finalConflict) {
                continue;
            }
            System.out.println("access-transform-conflict target=" + rules.get(0).target()
                    + " member=" + rules.get(0).memberLabel()
                    + " chosen=" + widest.word()
                    + " levels=" + rules.stream().map(rule -> rule.access().word()).distinct().toList()
                    + " sources=" + rules.stream().map(ResolvedRule::origin).distinct().toList()
                    + "（同一目标被多条规则要求不同级别：取更宽的那个，上游行为；" 
                    + (finalConflict ? "final 同时出现 +f 与 -f，按 -f 取" : "final 无冲突") + "）");
        }
    }

    private static AccessTransformerRule.AccessLevel widest(List<ResolvedRule> rules) {
        AccessTransformerRule.AccessLevel widest = AccessTransformerRule.AccessLevel.PRIVATE;
        for (ResolvedRule rule : rules) {
            if (rule.access().rank() > widest.rank()) {
                widest = rule.access();
            }
        }
        return widest;
    }

    private void recordGap(String code, String subject, String detail) {
        if (reportedGaps.add(subject + "|" + detail)) {
            gaps.add(new Gap(code, subject, detail));
        }
    }

    /** ASCII 串是否出现在字节里（内部名在常量池里就是原样的 UTF-8）。 */
    private static boolean contains(byte[] haystack, String needle) {
        if (needle.isEmpty() || needle.length() > haystack.length) {
            return false;
        }
        byte[] pattern = needle.getBytes(StandardCharsets.UTF_8);
        int last = haystack.length - pattern.length;
        for (int start = 0; start <= last; start++) {
            if (haystack[start] != pattern[0]) {
                continue;
            }
            int offset = 1;
            while (offset < pattern.length && haystack[start + offset] == pattern[offset]) {
                offset++;
            }
            if (offset == pattern.length) {
                return true;
            }
        }
        return false;
    }

    private final class Visitor extends ClassVisitor {

        private final String internalName;

        private final List<ResolvedRule> rules;

        private final Set<ResolvedRule> matched = Collections.synchronizedSet(new LinkedHashSet<>());

        private boolean changed;

        private int hits;

        Visitor(String internalName, List<ResolvedRule> rules, ClassVisitor delegate) {
            super(Opcodes.ASM9, delegate);
            this.internalName = internalName;
            this.rules = rules;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName,
                String[] interfaces) {
            int widened = access;
            for (ResolvedRule rule : rules) {
                if (rule.kind() != AccessTransformerRule.Target.CLASS) {
                    continue;
                }
                widened = applyRule(widened, rule, "<class>", true);
                matched.add(rule);
            }
            super.visit(version, widened, name, signature, superName, interfaces);
        }

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {
            int widened = access;
            for (ResolvedRule rule : byTarget.getOrDefault(name, List.of())) {
                if (rule.kind() != AccessTransformerRule.Target.CLASS) {
                    continue;
                }
                widened = applyRule(widened, rule, "<class>", false);
            }
            if (widened != access) {
                innerEntries.incrementAndGet();
            }
            super.visitInnerClass(name, outerName, innerName, widened);
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            int widened = widenMembers(access, AccessTransformerRule.Target.FIELD, name, descriptor);
            return super.visitField(widened, name, descriptor, signature, value);
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                String[] exceptions) {
            int widened = widenMembers(access, AccessTransformerRule.Target.METHOD, name, descriptor);
            return super.visitMethod(widened, name, descriptor, signature, exceptions);
        }

        private int widenMembers(int access, AccessTransformerRule.Target kind, String name, String descriptor) {
            int widened = access;
            for (ResolvedRule rule : rules) {
                if (rule.kind() != kind || !rule.memberNames().contains(name)) {
                    continue;
                }
                if (!rule.descriptor().isEmpty() && !rule.descriptor().equals(descriptor)) {
                    continue;
                }
                if (rule.descriptor().isEmpty()) {
                    System.out.println("access-transform-name-only target=" + internalName + " member=" + name
                            + descriptor + " source=" + rule.origin()
                            + "（这条规则没写描述符，按名字匹配；同名重载会被一起处理）");
                }
                matched.add(rule);
                widened = applyRule(widened, rule, name + descriptor, true);
            }
            return widened;
        }

        /**
         * 应用一条规则。
         *
         * @param witness true 时产出自证行（成员级与类级都算「这一处命中」；{@code InnerClasses} 表那条
         *     只计数不逐条打印——同一个嵌套类会在每个引用方各出现一次，逐条打印会把启动日志刷满）
         */
        private int applyRule(int access, ResolvedRule rule, String member, boolean witness) {
            int widened = AccessTransformerProgram.access(access, rule.access());
            widened = AccessTransformerProgram.finalBit(widened, rule.finalMode());
            if (widened == access) {
                if (witness) {
                    alreadyWider.incrementAndGet();
                    System.out.println("access-transform skipped target=" + internalName + " member=" + member
                            + " requested=" + rule.access().word() + " actual="
                            + AccessTransformerRule.AccessLevel.of(access).word() + " source=" + rule.origin()
                            + "（上游语义：可见性只会变宽；这条是更窄的请求）");
                }
                return access;
            }
            changed = true;
            hits++;
            if (witness) {
                witnessed.incrementAndGet();
                System.out.println("access-transform target=" + internalName + " member=" + member + " from="
                        + AccessTransformerRule.AccessLevel.of(access).word() + " to="
                        + AccessTransformerRule.AccessLevel.of(widened).word()
                        + finalSuffix(access, widened) + " source=" + rule.origin());
            }
            return widened;
        }

        private String finalSuffix(int before, int after) {
            boolean wasFinal = (before & Opcodes.ACC_FINAL) != 0;
            boolean nowFinal = (after & Opcodes.ACC_FINAL) != 0;
            if (wasFinal == nowFinal) {
                return "";
            }
            return nowFinal ? " final=added" : " final=removed";
        }

        /** 规则解析成功但一份字节里一个成员都没命中：这是缺口，不是正常形态。 */
        void reportUnmatched() {
            for (ResolvedRule rule : rules) {
                if (matched.contains(rule)) {
                    continue;
                }
                recordGap(AccessTransformerCodes.TARGET_ABSENT, rule.target() + "#" + rule.memberLabel(),
                        "AT 规则在这份字节里没有命中任何成员：" + rule.raw() + "（来源 " + rule.origin()
                                + "；成员可能声明在父类上，或我们的成员名投影与字节不一致）");
            }
        }
    }

    /**
     * 可见性只变宽：请求比当前窄时保持当前（上游 {@code getFixedAccess}）。{@code default} 是三个位都没设。
     */
    static int access(int access, AccessTransformerRule.AccessLevel requested) {
        AccessTransformerRule.AccessLevel current = AccessTransformerRule.AccessLevel.of(access);
        AccessTransformerRule.AccessLevel chosen = requested.rank() > current.rank() ? requested : current;
        int cleared = access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
        return switch (chosen) {
            case PUBLIC -> cleared | Opcodes.ACC_PUBLIC;
            case PROTECTED -> cleared | Opcodes.ACC_PROTECTED;
            case PRIVATE -> cleared | Opcodes.ACC_PRIVATE;
            case DEFAULT -> cleared;
        };
    }

    /** {@code -f} 去、{@code +f} 加，没后缀不动。 */
    static int finalBit(int access, AccessTransformerRule.FinalMode mode) {
        return switch (mode) {
            case REMOVE -> access & ~Opcodes.ACC_FINAL;
            case ADD -> access | Opcodes.ACC_FINAL;
            case KEEP -> access;
        };
    }
}
