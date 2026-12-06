package dev.unimute.inject.at;

/**
 * 一条 Access Transformer 声明，<b>原文形态</b>：类名与成员名都还是 cfg 里写的命名空间
 * （Forge 1.20.1 的实际形态是「mojmap 类名 + SRG 成员名 + mojmap 描述符」）。
 *
 * <p>解析与解析后的名称投影分两步走：{@link AccessTransformerParser} 只认语法，
 * {@link dev.unimute.preflight.host.AccessTransformerResolver} 负责把名字翻到 intermediary。
 * 两者分开的理由是错误形态不同——语法不成形是模组的缺陷（{@code MOD_DEFECT}），
 * 名字翻不过去是我们的视野缺口（带码缺口、继续），混在一个步骤里会让报表分不清是哪一种。
 *
 * @param kind 目标种类：类 / 字段 / 方法
 * @param access 目标可见性（{@code public} / {@code protected} / {@code private} / {@code default}）
 * @param finalMode {@code final} 位怎么动：保持 / 去掉（{@code -f}）/ 加上（{@code +f}）
 * @param targetClass 原文里的类名，已把 {@code .} 换成 {@code /}（cfg 用点号写，字节里是斜杠）
 * @param member 原文里的成员名；类级规则为空串
 * @param descriptor 原文里的描述符（mojmap 拼写）；没写就是空串
 * @param source 来源，形如 {@code <jar>!META-INF/accesstransformer.cfg}
 * @param line 该行在来源文件里的行号（1 起），自证行靠它把规则指回原文
 * @param raw 去掉注释后的原文行，出问题时贴的就是它
 */
public record AccessTransformerRule(
        Target kind,
        AccessLevel access,
        FinalMode finalMode,
        String targetClass,
        String member,
        String descriptor,
        String source,
        int line,
        String raw) {

    /** 规则指向的字节形态。类级规则没有成员名。 */
    public enum Target {
        CLASS,
        FIELD,
        METHOD
    }

    /**
     * 可见性四档。<b>顺序即宽窄</b>：{@link #rank()} 用来做「取更宽的那个」——两个模组对同一目标
     * 要求不同档位时，宽的那个胜（上游行为），不是先到先得。
     */
    public enum AccessLevel {
        PRIVATE,
        DEFAULT,
        PROTECTED,
        PUBLIC;

        public int rank() {
            return ordinal();
        }

        /** 字节里的 access 位 → 这一档；{@code default}（包内可见）就是三个位都没设。 */
        public static AccessLevel of(int access) {
            if ((access & 0x0001) != 0) {
                return PUBLIC;
            }
            if ((access & 0x0004) != 0) {
                return PROTECTED;
            }
            if ((access & 0x0002) != 0) {
                return PRIVATE;
            }
            return DEFAULT;
        }

        /** 写进自证行的词：与 cfg 里能写的那四个词一一对应。 */
        public String word() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** {@code final} 后缀：没写后缀就不动这一位（{@code public} 不等于「顺手清 final」）。 */
    public enum FinalMode {
        KEEP,
        REMOVE,
        ADD
    }

    public AccessTransformerRule {
        java.util.Objects.requireNonNull(kind, "kind");
        java.util.Objects.requireNonNull(access, "access");
        java.util.Objects.requireNonNull(finalMode, "finalMode");
        java.util.Objects.requireNonNull(targetClass, "targetClass");
        java.util.Objects.requireNonNull(member, "member");
        java.util.Objects.requireNonNull(descriptor, "descriptor");
        java.util.Objects.requireNonNull(source, "source");
        java.util.Objects.requireNonNull(raw, "raw");
        if (targetClass.isEmpty()) {
            throw new IllegalArgumentException("AT 规则没有类名：" + raw);
        }
        if (kind == Target.CLASS && !member.isEmpty()) {
            throw new IllegalArgumentException("类级 AT 规则却带着成员名：" + raw);
        }
        if (kind != Target.CLASS && member.isEmpty()) {
            throw new IllegalArgumentException("成员级 AT 规则没有成员名：" + raw);
        }
    }

    /** 来源定位：{@code <jar>!…cfg:行号}。 */
    public String origin() {
        return source + ":" + line;
    }
}
