package dev.unimute.inject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 一个制品对宿主字节的<b>改写面</b>：它改了哪些类的哪些成员，各改了几次。
 *
 * <p>为什么需要它：玩家把 Sodium 这种「改了一堆东西」的制品和别的制品装在一起，冷冲突是必然的。
 * 冲突仲裁要能算出两件制品的<b>重叠面</b>——同名类、同名成员被两边同时改写——然后让玩家选「留它 / 留玩法」。
 * 那个计算只需要机器可比对的目标名，不需要注解原文，也不需要任何人的判断：所以本类型只输出数据。
 *
 * <p>数据来源是 {@link InjectionEngine.Outcome} 的台账，不另写一套解析：台账里 {@code APPLIED} 的行就是
 * 「字节真的被改了这一处」，{@code LOCATED} 是「定位到了但没改写」（不算改写面），{@code REFUSED}/{@code SKIPPED}
 * 是没落成。同一份台账喂给报表与喂给仲裁，两边不会各说一套。
 *
 * <p><b>命名</b>：{@code naming} 如实记下这些目标名用的是哪套命名（宿主类表的命名空间，例如 {@code intermediary}）。
 * 跨命名空间的制品（Fabric 的 {@code class_630} 与 Forge 的 {@code net.minecraft.client.model.geom.ModelPart}）
 * 必须先投到同一套命名下才能比对；不写这一栏，两份文件看起来「没有重叠」，实际是两套名字。
 */
public record InjectionSurface(
        String artifact, String naming, List<Entry> entries, int classesChanged, int overwrites, int unresolved) {

    public InjectionSurface {
        artifact = Objects.requireNonNull(artifact, "surface.artifact");
        naming = Objects.requireNonNull(naming, "surface.naming");
        entries = List.copyOf(entries);
        if (classesChanged < 0 || overwrites < 0 || unresolved < 0) {
            throw new IllegalArgumentException("改写面的计数不能为负：classesChanged=" + classesChanged
                    + " overwrites=" + overwrites + " unresolved=" + unresolved);
        }
    }

    /** 仲裁关心的改写种类：把 {@link InjectionKind} 的八种归成五档。 */
    public enum Kind {
        OVERWRITE,
        REDIRECT,
        INJECT,
        ACCESSOR,
        /** {@code @ModifyArg} / {@code @ModifyVariable} / {@code @ModifyConstant}：都只改方法体里的一个点。 */
        OTHERS
    }

    /**
     * 一条改写面：目标（{@code 类#成员+描述符}）与它被改写的次数。
     *
     * @param target 宿主侧目标的最终运行期名字，{@code 点分类名#成员名+描述符}；{@code @Accessor} 一类给的是目标字段选择器
     * @param kind   改写种类
     * @param count  这个目标上落成的处数（一处注入点算一次；同一成员被两条 {@code @Inject} 打中就是 2）
     */
    public record Entry(String target, Kind kind, int count) {

        public Entry {
            target = Objects.requireNonNull(target, "surface.entry.target");
            Objects.requireNonNull(kind, "surface.entry.kind");
            if (count < 1) {
                throw new IllegalArgumentException("改写面的处数必须 ≥1（没落成的行不进改写面）：" + count);
            }
        }
    }

    /**
     * 从一次注入的结果里取出改写面。
     *
     * <p>只数 {@code APPLIED}：{@code LOCATED} 是「注入点定位到了、字节没改」，把它算进改写面会让仲裁以为
     * 两件制品在同一个成员上打架，而其中一件其实什么都没写。
     */
    public static InjectionSurface of(String artifact, String naming, InjectionEngine.Outcome outcome) {
        return of(artifact, naming, outcome, mixinClass -> true);
    }

    /**
     * 同一次注入里按制品切：只数 {@code 这个 Mixin 类属于本制品} 的那些行。
     *
     * <p>产品是一次把全部制品的 Mixin 一起注入的，逐件重跑一遍注入只为出一份报表是浪费；台账每一行都带着
     * 声明它的 Mixin 类名，按它归属制品即可。{@code classesChanged} 因此必须从<b>本制品自己的</b>行里数，
     * 不能取整次注入改写过的类数——那个数是所有制品的和，写进单件的报表就是虚报。
     */
    public static InjectionSurface of(
            String artifact,
            String naming,
            InjectionEngine.Outcome outcome,
            java.util.function.Predicate<String> mixinBelongsToArtifact) {
        Objects.requireNonNull(outcome, "surface.outcome");
        Objects.requireNonNull(mixinBelongsToArtifact, "surface.mixinBelongsToArtifact");
        Map<String, int[]> counts = new TreeMap<>();
        Map<String, Kind> kinds = new LinkedHashMap<>();
        java.util.Set<String> changed = new java.util.TreeSet<>();
        int unresolved = 0;
        for (InjectionEngine.LedgerEntry entry : outcome.ledger()) {
            if (!mixinBelongsToArtifact.test(entry.mixinClass())) {
                continue;
            }
            if (entry.status() != InjectionEngine.Status.APPLIED) {
                unresolved++;
                continue;
            }
            Kind kind = kindOf(entry.kind());
            String target = targetOf(entry);
            kinds.put(target, kind);
            counts.computeIfAbsent(target, unused -> new int[1])[0]++;
            changed.add(entry.targetClass());
        }
        List<Entry> entries = new ArrayList<>();
        int overwrites = 0;
        for (Map.Entry<String, int[]> counted : counts.entrySet()) {
            Kind kind = kinds.get(counted.getKey());
            entries.add(new Entry(counted.getKey(), kind, counted.getValue()[0]));
            if (kind == Kind.OVERWRITE) {
                overwrites += counted.getValue()[0];
            }
        }
        entries.sort(Comparator.comparing(Entry::target).thenComparing(entry -> entry.kind().name()));
        return new InjectionSurface(artifact, naming, entries, changed.size(), overwrites, unresolved);
    }

    /** 台账里的目标：{@code 类#成员}；解析期就没取到成员的行只有类名。 */
    private static String targetOf(InjectionEngine.LedgerEntry entry) {
        return entry.targetMember().isEmpty()
                ? entry.targetClass()
                : entry.targetClass() + "#" + entry.targetMember();
    }

    private static Kind kindOf(String ledgerKind) {
        for (InjectionKind known : InjectionKind.values()) {
            if (known.name().equals(ledgerKind)) {
                return switch (known) {
                    case OVERWRITE -> Kind.OVERWRITE;
                    case REDIRECT -> Kind.REDIRECT;
                    case INJECT -> Kind.INJECT;
                    case ACCESSOR, INVOKER -> Kind.ACCESSOR;
                    case MODIFY_ARG, MODIFY_VARIABLE, MODIFY_CONSTANT -> Kind.OTHERS;
                };
            }
        }
        return Kind.OTHERS;
    }

    /**
     * 机器可比对的 JSON：键序固定、条目按目标排序，同一个制品两次运行逐字节相同。
     *
     * <p>不输出注解原文（{@code method = "…"}）：那是作者写的话，不是运行期身份；仲裁拿它比不出重叠。
     */
    public String toJson() {
        StringBuilder json = new StringBuilder(256 + entries.size() * 96);
        json.append("{\n");
        json.append("  \"artifact\": ").append(quote(artifact)).append(",\n");
        json.append("  \"naming\": ").append(quote(naming)).append(",\n");
        json.append("  \"classesChanged\": ").append(classesChanged).append(",\n");
        json.append("  \"overwrites\": ").append(overwrites).append(",\n");
        json.append("  \"unresolved\": ").append(unresolved).append(",\n");
        json.append("  \"entries\": [");
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            json.append(i == 0 ? "\n" : ",\n");
            json.append("    {\"target\": ").append(quote(entry.target()))
                    .append(", \"kind\": ").append(quote(entry.kind().name()))
                    .append(", \"count\": ").append(entry.count()).append('}');
        }
        json.append(entries.isEmpty() ? "]\n" : "\n  ]\n");
        json.append("}\n");
        return json.toString();
    }

    private static String quote(String text) {
        StringBuilder quoted = new StringBuilder(text.length() + 2);
        quoted.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c < 0x20) {
                        quoted.append(String.format("\\u%04x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }
}
