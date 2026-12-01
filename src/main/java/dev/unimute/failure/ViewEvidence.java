package dev.unimute.failure;

/**
 * 本次加载对**宿主内容**看过多少：这是「宿主里没有某物」这类否定能不能成立的唯一凭据。
 *
 * <p><b>为什么闸挂在 coverage 而不挂在 provenance</b>（这句话是这个类存在的唯一理由，别改）：
 * {@code coverage} 是「这个命名空间的索引是完整的」——只有它能为「类/成员/签名不存在」这句否定背书；
 * {@code provenance} 只是「这份索引能自证是哪一版产物」，它与「看全没看全」正交。最危险的一格是
 * <b>provenance 自证得很好、而索引一个库都没并进来（{@code libs=0}）</b>：挂在 provenance 上就会把这一格放行，
 * 于是我们拿一份没看过 Forge 补丁面的索引去判「模组签名对不上」。实测形态：iris / oculus 那次，
 * 宿主索引里 {@code net/minecraftforge/**} 0 条，日志抬头自己写着 {@code source=client-jar libs=0}。
 *
 * @param coverage    本次加载的索引对这个命名空间的完整度；{@code UNKNOWN} 与 {@code INCOMPLETE} 同等处理
 * @param libraryJars 并进索引的库 jar 数；{@code -1} 表示没取到（没取到不许当 0，也不许当完整）
 * @param source      索引来源的原文（{@code client-jar} / {@code client-jar+libraries} / {@code host-index-jar} …）
 */
public record ViewEvidence(Completeness coverage, int libraryJars, String source) {

    /** 与 preflight 的 {@code ClassCoverage} 同构，但归本包所有：判定归因的一侧不许依赖索引实现。 */
    public enum Completeness {
        /** 索引完整：类不在这里就是本版本没有。 */
        COMPLETE,
        /** 索引不全：查不到不能当结论。 */
        INCOMPLETE,
        /** 没表态（默认）：与 INCOMPLETE 同等处理，绝不当成完整。 */
        UNKNOWN
    }

    public ViewEvidence {
        if (coverage == null) {
            throw new IllegalArgumentException("视野证据必须表态（UNKNOWN 也是表态）: coverage");
        }
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("视野证据必须写清索引来源: source");
        }
        if (libraryJars < -1) {
            throw new IllegalArgumentException("库 jar 数只能是 -1（没取到）或非负: " + libraryJars);
        }
    }

    /** 没有正面证据：闸按「不许判模组有罪」处理。 */
    public static ViewEvidence unknown() {
        return new ViewEvidence(Completeness.UNKNOWN, -1, "unknown");
    }

    public boolean complete() {
        return coverage == Completeness.COMPLETE;
    }

    /** 降级留痕用的一行：读报表的人要能看出「凭什么把它降成我们的债」。 */
    public String describe() {
        return "view=" + coverage + " libs=" + (libraryJars < 0 ? "absent" : Integer.toString(libraryJars))
                + " source=" + source;
    }
}
