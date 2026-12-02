package dev.unimute.preflight;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * 宿主侧注入目标注册表：由我们定义哪些类/成员是可注入的插槽。
 * 解析不到即插槽代数不完备，属于加载器缺陷（CLS-005）。
 *
 * <p>判定结果是结构化的，不存在"只回答布尔值"的入口：可解析时带出真实声明者，
 * 不可解析时带出一条具体失败码与证据齐全的拒绝记录。这样调用方无法用一个笼统的
 * "不可解析"把真实原因（类缺失 / 成员缺失 / 描述符不一致 / 能力边界）压平。
 */
public interface InjectionTargetRegistry {

    /**
     * 目标类所在命名空间的索引完整度，由注册表实现回答。
     *
     * <p>这条回答只影响<b>归因</b>，不影响「能不能解析」：required=true 的目标解析不到时，
     * 只有 {@link ClassCoverage#COMPLETE} 能支撑「本版本确实没有这个类」（模组缺陷）；
     * 其余一律是「我们没看清」（加载器缺陷）。把举证责任放在我们这边，是因为反过来错分的代价更大——
     * 玩家会拿着一个其实能跑的模组去骂模组作者。
     */
    enum ClassCoverage {

        /** 该命名空间的类索引是完整的：类不在这里就是本版本没有。 */
        COMPLETE,

        /** 索引覆盖不全：查不到不能当结论。 */
        INCOMPLETE,

        /** 未表态（默认）：与 INCOMPLETE 同等处理，绝不当成完整。 */
        UNKNOWN
    }

    /**
     * 目标类所在命名空间的索引完整度。
     *
     * <p>默认 {@link ClassCoverage#UNKNOWN}：没有表态的实现不会被当成「我们的索引是完整的」。
     */
    default ClassCoverage classCoverage(String targetClass) {
        return ClassCoverage.UNKNOWN;
    }

    /**
     * 一次调用同时给出完整度与它的依据（{@code libs} = 建注册表时并入的库 jar 条数）。
     *
     * <p>为什么不许调用方分两次查：两次之间状态可能变，那一行就会自相矛盾——例如
     * {@code coverage=COMPLETE} 配 {@code libs=0}。我们判「这是模组的缺陷」时，必须能当着人的面说出依据，
     * 而「依据的依据」与依据本身必须是同一瞬间的快照。
     */
    default CoverageEvidence coverageEvidence(String targetClass) {
        return new CoverageEvidence(classCoverage(targetClass), libraryJarCount(), indexSource());
    }

    /**
     * 这份索引是从哪儿建的，以及它带不带 provenance 指纹。
     *
     * <p>为什么要单立一条：{@link ClassCoverage#COMPLETE} 是我们愿意把责任推给模组的依据，而「我们的视野
     * 从哪儿来」是这个依据的依据——原始客户端 jar + 库清单这条路<b>没有</b>索引 jar 的 provenance 指纹，
     * 它就查不出「{@code super_class} 被写成 0」这类能解析但事实错的形态。在这样的索引上把责任推给模组，
     * 必须让人同时看见这一点，否则那份判定看起来比它实际更硬。
     *
     * <p>默认 {@code source=unknown provenance=none}：没表态的实现不许被当成「有指纹的索引」。
     */
    default IndexSource indexSource() {
        return IndexSource.unknown();
    }

    /**
     * 建注册表时并入的库 jar 条数：这是 {@link ClassCoverage#COMPLETE} 的依据。
     *
     * <p><b>没表态就是空，不是 0。</b>{@code 0} 是一个事实（「一条库都没并」），{@code -1} 是哨兵值，
     * 两者都能被任何消费方悄悄当成测量结果：拿它去比大小、算比例、写进报表，就等于造了一个不存在的数。
     * 用类型表达缺席，编译器替我们守这条——想用这个数的人必须先回答「没有值的时候你要怎么办」。
     *
     * <p>覆盖它的实现必须与 {@link #classCoverage} 同源——只有「客户端 jar + 已解析的库清单」这种完整源
     * 才能同时说出「完整」与「并入了几条库」。
     */
    default OptionalInt libraryJarCount() {
        return OptionalInt.empty();
    }

    /**
     * 索引的建源：{@code kind} 是建源类型（{@code client-jar+libraries} / {@code index-jar} /
     * {@code class-directory} / {@code unknown}），{@code hasProvenance} 表示它带不带索引 jar 的 provenance 指纹。
     */
    record IndexSource(String kind, boolean hasProvenance) {

        public IndexSource {
            Objects.requireNonNull(kind, "indexSource.kind");
            if (kind.isBlank()) {
                throw new IllegalArgumentException("indexSource.kind 不能为空串");
            }
        }

        /** 未表态：与「没有指纹」同等处理，绝不当成有指纹的索引。 */
        public static IndexSource unknown() {
            return new IndexSource("unknown", false);
        }

        /** 与 {@link CoverageEvidence#describe()} 同一行里的那一段。 */
        public String describe() {
            return "source=" + kind + " provenance=" + (hasProvenance ? "present" : "none");
        }
    }

    /**
     * 完整度与它的依据：{@code coverage} / {@code libs} / {@code source} / {@code provenance} 四栏必须同源同刻。
     *
     * <p>为什么四栏必须一次取出：分两次查会印出自相矛盾的行（{@code coverage=COMPLETE} 配一份别的索引的
     * 来源），而那种行比没有更糟——它看起来像个证据。
     */
    record CoverageEvidence(ClassCoverage coverage, Integer libraryJarCount, IndexSource source) {

        public CoverageEvidence {
            Objects.requireNonNull(coverage, "coverageEvidence.coverage");
            Objects.requireNonNull(source, "coverageEvidence.source");
            if (libraryJarCount != null && libraryJarCount < 0) {
                throw new IllegalArgumentException(
                        "coverageEvidence.libraryJarCount 不能为负: " + libraryJarCount);
            }
        }

        /**
         * 兼容入口：接收 {@code OptionalInt}，转调规范构造器。**仅为既有调用点保留。**
         *
         * <p>为什么这条必须存在：{@code OptionalInt} 进 Jackson 会直接抛
         * 「Java 8 optional type java.util.OptionalInt not supported」，而这条记录会被序列化进报告。
         * 规范构造器收 {@code Integer}（{@code null} = 没取到库条数），序列化边界上就只剩 JDK 基础类型。
         */
        public CoverageEvidence(ClassCoverage coverage, OptionalInt libraryJarCount, IndexSource source) {
            this(
                    coverage,
                    libraryJarCount.isPresent() ? Integer.valueOf(libraryJarCount.getAsInt()) : null,
                    source);
        }

        /**
         * 日志与拒绝理由里的同一行写法：
         * {@code coverage=COMPLETE libs=3 source=client-jar+libraries provenance=none}。
         *
         * <p>没有库条数时印 {@code libs=?}，**不印 {@code libs=0}**：那一栏的用途是「我们凭什么说索引完整」，
         * 一个没取到的 0 会把「不知道」读成「一条都没并」，而后者恰恰是「索引不全」的证据——同一行字，
         * 两个相反的结论。问号让人回去补证据，0 让人直接下判断。
         */
        public String describe() {
            String libs = libraryJarCount != null ? Integer.toString(libraryJarCount) : "?";
            return "coverage=" + coverage + " libs=" + libs + " " + source.describe();
        }
    }

    /**
     * 一次目标解析的结构化结果：可解析、命中多个、或者带一条拒绝记录说明为什么不可解析。
     *
     * <p>**「命中多个」不是一种失败。** 裸名选择器在上游是合法写法，语义就是「所有同名成员全部命中、
     * 全部注入」。把它记成歧义缺口，等于把玩家本来该有的几处注入删掉，而日志里只剩一行
     * 「我们不知道选哪个」——那是我们的判断失误，不是模组的声明有问题。结局只由 {@code require}
     * 与实际命中数决定：命中数不足才拒，零命中且 {@code require >= 1} 才拒。
     */
    sealed interface Resolution {

        /**
         * 目标可解析。
         *
         * @param targetClass 请求解析的目标类
         * @param member      请求解析的成员（name+descriptor）
         * @param declaredBy  真实声明该成员的宿主类：目标类自身，或（一层继承命中时）其直接父类
         */
        record Resolved(String targetClass, String member, String declaredBy) implements Resolution {
            public Resolved {
                requireText(targetClass, "targetClass");
                requireText(member, "member");
                requireText(declaredBy, "declaredBy");
            }
        }

        /**
         * 裸名选择器命中多个成员：计数是**事实**，不是判决。
         *
         * <p>裸名选择器（{@code method = "tick"}，没有描述符）在上游是合法写法，语义就是
         * 「所有同名成员全部命中、全部注入」。把它折成 {@link Resolved} 只给第一条，等于把玩家本来该有的
         * 几处注入静默删掉，而日志里只剩一行「我们选了第一条」——那是我们替上游拍板，不是模组的声明有问题。
         *
         * <p>调用方按 {@link #matches()} 全部落地，把 {@link #count()} 写进台账与启动摘要；
         * 不许在这里替调用方挑一条，也不许把这一档折成 {@link Unresolved}。
         *
         * @param targetClass 请求解析的目标类
         * @param requested   请求原文（那条裸名选择器），与 {@link Resolved#member()} 的口径对齐
         * @param matches     命中的成员，**顺序固定**：按 name、descriptor 升序，再按 access（没取到访问位排最前）
         */
        record Multiple(String targetClass, String requested, List<Member> matches) implements Resolution {
            public Multiple {
                requireText(targetClass, "targetClass");
                requireText(requested, "requested");
                Objects.requireNonNull(matches, "matches");
                if (matches.size() < 2) {
                    // 一条命中就是 Resolved：让它走这一档，调用方会以为「多命中」是常态而不再核对计数。
                    throw new IllegalArgumentException(
                            "Multiple 至少有两条命中；一条命中的情形是 Resolved：" + matches.size());
                }
                List<Member> sorted = new ArrayList<>(matches);
                sorted.sort(Comparator.comparing(Member::name)
                        .thenComparing(Member::descriptor)
                        .thenComparing(member -> member.access() == null ? -1 : member.access()));
                matches = List.copyOf(sorted);
            }

            /** 命中几条。台账与启动摘要印的就是这个数。 */
            public int count() {
                return matches.size();
            }
        }

        /**
         * 一条命中的成员。
         *
         * <p>只给名字不够：注入层要按注解种类判断能不能打在这个成员上（{@code @Redirect} 与
         * {@code @ModifyArg} 要分清 static 与实例，bridge/synthetic 要排除）。
         *
         * @param access 访问位；{@code null} 表示这份索引只有名字事实、没取到访问位。
         *               **不许写 0**——0 是「没有任何访问标记」这个事实，与「没取到」是两件事
         */
        record Member(String name, String descriptor, Integer access) {
            public Member {
                requireText(name, "member.name");
                requireText(descriptor, "member.descriptor");
            }
        }

        /** 目标不可解析；拒绝记录里的 code 必须是具体码，detail 必须携带判定证据。 */
        record Unresolved(LoadRefusal refusal) implements Resolution {
            public Unresolved {
                Objects.requireNonNull(refusal, "不可解析必须携带拒绝记录，不得静默返回 false");
            }
        }

        private static void requireText(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("解析结果字段不得为空: " + field);
            }
        }
    }

    /**
     * 解析一个注入目标：四种结局互不重叠。
     *
     * <p>带描述符的请求命中一条 → {@link Resolution.Resolved}；裸名请求命中一条 → 也是
     * {@link Resolution.Resolved}；裸名请求命中多条 → {@link Resolution.Multiple}（全部落地、计数如实报）；
     * 一条都没命中或没取到成员表 → {@link Resolution.Unresolved}，带具体码与证据。
     * {@code Multiple} 不许被实现方折成 {@code Unresolved}：那是把上游的「全部注入」翻成我们的拒绝。
     *
     * @param targetClass 目标类全限定名，例如 net.minecraft.client.MinecraftClient
     * @param member      目标成员描述（{@code name+descriptor}），或只有名字的裸名选择器
     * @return 结构化解析结果；不可解析时拒绝记录已带具体失败码与证据
     */
    Resolution resolve(String targetClass, String member);

    /**
     * 宿主自身的侧别：预检只按它与模组声明是否兼容来判侧别，不做别的推断。
     *
     * <p>v1 的宿主是客户端与服务端同进程的整合宿主，因此缺省为 {@link UmIr.Side#BOTH}——客户端模组在该宿主上
     * 真实可加载。单侧宿主由实现覆盖这个默认值（例如只装了服务端类索引的宿主）。
     */
    default UmIr.Side hostSide() {
        return UmIr.Side.BOTH;
    }
}
