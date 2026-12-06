package dev.unimute.inject.at;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code META-INF/accesstransformer.cfg} 的**语法**解析（上游 FMLAT 规范的子集，逐条对齐）。
 *
 * <h2>规范（按上游，不按印象）</h2>
 *
 * <pre>
 * &lt;access&gt; &lt;class&gt;                        # 类级
 * &lt;access&gt; &lt;class&gt; &lt;field&gt;              # 字段
 * &lt;access&gt; &lt;class&gt; &lt;method&gt;(&lt;params&gt;)&lt;ret&gt; # 方法
 * </pre>
 *
 * <ul>
 *   <li>{@code access} ∈ {{@code public}, {@code protected}, {@code private}, {@code default}}，
 *       可带 {@code -f}（去掉 {@code final}）或 {@code +f}（加上 {@code final}）。上游只有这两档后缀
 *       （{@code FMLAT.md}：<i>Any access transform can have {@code +f} or {@code -f} appended</i>）；
 *       cfg 里出现的任何其它写法都按语法错误拒绝，不猜。</li>
 *   <li>{@code #} 之后是注释，空行跳过。</li>
 *   <li>方法的分隔写法有两种，都要接受：描述符紧贴名字（真机模组那份 49 行全是这种），或者用空格分开
 *       （上游解析器 {@code parts.size()==4} 的那种老写法）。</li>
 * </ul>
 *
 * <h2>为什么语法错误必须单独成一个桶</h2>
 *
 * <p>语法不成形是<b>模组写坏了</b>（{@code MOD_DEFECT}），名字翻不过去是我们视野缺口（带码缺口、继续）。
 * 合在一起会让「我们读不懂」被记成「模组写错」，或者反过来把模组的坏行记成我们的债——两种归因错一次，
 * 玩家就会拿着错的结论去找模组作者。
 */
public final class AccessTransformerParser {

    /** 一条不成形的行：带原文，拒绝时原样贴出来。 */
    public record Defect(String source, int line, String raw, String reason) {

        /** 拒绝码：语法坏是模组缺陷，不是我们的能力缺口。 */
        public static final String CODE = "MOD_DEFECT";

        /** 拒绝时原样贴出来的那一行。 */
        public String report() {
            return "access-transform-defect code=" + CODE + " source=" + source + ":" + line
                    + " raw=\"" + raw + "\" reason=" + reason;
        }
    }

    /** 一次解析的结果：能用的规则 + 不成形的行（0 条也要能说出来）。 */
    public record Parsed(List<AccessTransformerRule> rules, List<Defect> defects) {

        public Parsed {
            rules = List.copyOf(rules);
            defects = List.copyOf(defects);
        }
    }

    private AccessTransformerParser() {}

    /**
     * 解析一份 cfg 的全文。
     *
     * @param text 文件内容（UTF-8 读出来的字符串）
     * @param source 来源标签，进自证行与缺口行（{@code <jar>!META-INF/accesstransformer.cfg}）
     */
    public static Parsed parse(String text, String source) {
        List<AccessTransformerRule> rules = new ArrayList<>();
        List<Defect> defects = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            int lineNumber = index + 1;
            String raw = strip(lines[index]);
            if (raw.isEmpty()) {
                continue;
            }
            AccessTransformerRule rule = ruleOf(raw, source, lineNumber, defects);
            if (rule != null) {
                rules.add(rule);
            }
        }
        return new Parsed(rules, defects);
    }

    /** {@code #} 之后是注释（真机那份文件每行都带一句原文注释）。 */
    private static String strip(String line) {
        int hash = line.indexOf('#');
        String head = hash < 0 ? line : line.substring(0, hash);
        return head.trim();
    }

    private static AccessTransformerRule ruleOf(String raw, String source, int lineNumber, List<Defect> defects) {
        String[] parts = raw.split("\\s+");
        if (parts.length < 2) {
            defects.add(new Defect(source, lineNumber, raw,
                    "只有「修饰符」一段，没有类名（类级规则至少两段：<access> <class>）"));
            return null;
        }
        if (parts.length > 4) {
            defects.add(new Defect(source, lineNumber, raw,
                    "分段过多（最多四段：<access> <class> <member> [<descriptor>]，实际 " + parts.length + " 段）"));
            return null;
        }
        AccessTransformerRule.AccessLevel access = accessOf(parts[0], raw, source, lineNumber, defects);
        if (access == null) {
            return null;
        }
        AccessTransformerRule.FinalMode finalMode = finalModeOf(parts[0]);
        String targetClass = parts[1].replace('.', '/');
        if (parts.length == 2) {
            return new AccessTransformerRule(AccessTransformerRule.Target.CLASS, access, finalMode, targetClass,
                    "", "", source, lineNumber, raw);
        }
        String memberToken = parts[2];
        if (parts.length == 4) {
            if (memberToken.indexOf('(') >= 0) {
                defects.add(new Defect(source, lineNumber, raw,
                        "成员段已经带描述符，又出现了第四段（描述符只能写一次）"));
                return null;
            }
            String descriptor = parts[3];
            if (!validDescriptor(descriptor)) {
                defects.add(new Defect(source, lineNumber, raw,
                        "第四段不是成形的方法描述符（必须以 '(' 开头、以返回类型结尾）：" + descriptor));
                return null;
            }
            return new AccessTransformerRule(AccessTransformerRule.Target.METHOD, access, finalMode, targetClass,
                    memberToken, descriptor, source, lineNumber, raw);
        }
        int paren = memberToken.indexOf('(');
        if (paren < 0) {
            // 上游规范：不带括号的成员段就是字段。方法必须写描述符，否则我们无从知道是哪一个重载。
            return new AccessTransformerRule(AccessTransformerRule.Target.FIELD, access, finalMode, targetClass,
                    memberToken, "", source, lineNumber, raw);
        }
        String name = memberToken.substring(0, paren);
        String descriptor = memberToken.substring(paren);
        if (name.isEmpty()) {
            defects.add(new Defect(source, lineNumber, raw, "方法名是空串：" + memberToken));
            return null;
        }
        if (!validDescriptor(descriptor)) {
            defects.add(new Defect(source, lineNumber, raw, "方法描述符不成形：" + descriptor));
            return null;
        }
        return new AccessTransformerRule(AccessTransformerRule.Target.METHOD, access, finalMode, targetClass,
                name, descriptor, source, lineNumber, raw);
    }

    private static AccessTransformerRule.AccessLevel accessOf(String token, String raw, String source, int lineNumber,
            List<Defect> defects) {
        String level = token;
        if (level.endsWith("-f") || level.endsWith("+f")) {
            level = level.substring(0, level.length() - 2);
        }
        AccessTransformerRule.AccessLevel access = switch (level.toLowerCase(Locale.ROOT)) {
            case "public" -> AccessTransformerRule.AccessLevel.PUBLIC;
            case "protected" -> AccessTransformerRule.AccessLevel.PROTECTED;
            case "private" -> AccessTransformerRule.AccessLevel.PRIVATE;
            case "default" -> AccessTransformerRule.AccessLevel.DEFAULT;
            default -> null;
        };
        if (access == null) {
            defects.add(new Defect(source, lineNumber, raw,
                    "修饰符不认识（只接受 public/protected/private/default，可带 -f 或 +f）：" + token));
        }
        return access;
    }

    private static AccessTransformerRule.FinalMode finalModeOf(String token) {
        if (token.endsWith("-f")) {
            return AccessTransformerRule.FinalMode.REMOVE;
        }
        if (token.endsWith("+f")) {
            return AccessTransformerRule.FinalMode.ADD;
        }
        return AccessTransformerRule.FinalMode.KEEP;
    }

    /**
     * 方法描述符成形判据：{@code (参数表)返回类型}，逐字符读，不构造 ASM 对象。
     *
     * <p>不用 {@code Type.getMethodType} 再捕异常来判：那个写法把「输入不合法」表达成一个 catch，
     * 与本仓库「catch 必须给出带码结论」的口径冲突，也会让静态检查把它读成静默兜底。
     */
    private static boolean validDescriptor(String descriptor) {
        if (descriptor.isEmpty() || descriptor.charAt(0) != '(') {
            return false;
        }
        int end = typeList(descriptor, 1, ')' );
        if (end < 0) {
            return false;
        }
        return singleType(descriptor, end + 1, descriptor.length());
    }

    /** 从 {@code from} 读一串类型直到 {@code terminator}；返回终止符下标，读不动给 -1。 */
    private static int typeList(String text, int from, char terminator) {
        int index = from;
        while (index < text.length() && text.charAt(index) != terminator) {
            int next = oneType(text, index);
            if (next < 0) {
                return -1;
            }
            index = next;
        }
        return index < text.length() ? index : -1;
    }

    /** 单个类型位于 {@code [from, to)}：读得完给 true。 */
    private static boolean singleType(String text, int from, int to) {
        return oneType(text, from) == to;
    }

    /** 读一个类型，返回它的下一个下标；不成形给 -1。 */
    private static int oneType(String text, int from) {
        if (from >= text.length()) {
            return -1;
        }
        char head = text.charAt(from);
        switch (head) {
            case 'B', 'C', 'D', 'F', 'I', 'J', 'S', 'Z', 'V':
                return from + 1;
            case '[':
                return oneType(text, from + 1);
            case 'L': {
                int semi = text.indexOf(';', from + 1);
                return semi > from + 1 ? semi + 1 : -1;
            }
            default:
                return -1;
        }
    }
}
