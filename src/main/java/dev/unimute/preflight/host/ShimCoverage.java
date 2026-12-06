package dev.unimute.preflight.host;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 垫片面覆盖的**唯一刻度**：分母是需求面（本次加载里被点名过的 distinct 垫片类），不是库存。
 *
 * <p>这个数要回答的是「制品要一个成员、我们答不上时，那是不是我们的锅」，不是「垫片面完成度」。
 * 拿库存当分母有两个毛病：补 29 个 {@code IForge*} 只动 3.4%（刻度失灵），而且垫片面越大刻度越不动，
 * 谁看都会以为没进展。所以分母只收被真正点名过的类。库存（{@link #shimFaceClasses}）单独一格、不进比值。
 *
 * <p>三种结局互斥、相加等于分母：
 *
 * <ul>
 *   <li>{@link #complete()}：点名的垫片类在场且成员面已核全（可以判「成员不存在」）；</li>
 *   <li>{@link #partial()}：在场但成员面没核全（只能记我方未证）；</li>
 *   <li>{@link #absent()}：点名的是垫片包里的类，索引里根本没有它——比 PARTIAL 更差，**也进分母**。</li>
 * </ul>
 *
 * <p>{@link #missingMembers()} 是「差哪些成员」：只给计数的话，下一次要补的人还得再查一遍。
 */
public record ShimCoverage(
        int classes,
        int complete,
        int partial,
        int absent,
        int notShim,
        int shimFaceClasses,
        Map<String, List<String>> missingMembers) {

    /** 分母：被点名、且确实是垫片面的那些类。 */
    public int demanded() {
        return classes;
    }

    /** 需求面全答得上（成员面核全）才算覆盖住；分母为 0 时不算「全覆盖」，那是没需求，不是满分。 */
    public boolean coversEverythingDemanded() {
        return classes > 0 && complete == classes;
    }

    /**
     * 一行自述（格式固定，L5 的启动摘要与 UNIM-112 的脚本都按这一行抄）：
     * {@code shim.demand classes=<D> complete=<C> partial=<P> absent=<A> cov=<0.xxxx>}。
     *
     * <p>{@code skipped.notShim} 另起一格：点名了但不是垫片的类不进分母，得能看出有多少个被这样跳过，
     * 否则分母小的时候读的人分不出「需求少」与「我们把一批点名单方面算成了 notShim」。
     */
    public String line() {
        return "shim.demand classes=" + classes
                + " complete=" + complete
                + " partial=" + partial
                + " absent=" + absent
                + " cov=" + String.format(Locale.ROOT, "%.4f", ratio())
                + " skipped.notShim=" + notShim;
    }

    /** 库存：垫片面一共有多少个类。只作背景，**不进任何比值**。 */
    public String inventoryLine() {
        return "shim.face.classes=" + shimFaceClasses;
    }

    /** C/D；分母为 0 时返回 0（没有需求，不是满分）。 */
    public double ratio() {
        return classes == 0 ? 0d : (double) complete / classes;
    }

    /**
     * 「差哪些成员」：格式 {@code 类#成员}，按类名与成员名升序，同一个成员只出现一次。
     *
     * <p>只列**我们的债**（PARTIAL / ABSENT 的垫片类）。COMPLETE 的类上缺成员是模组点错了，
     * 列进来会让「要补哪些垫片成员」这张清单混进不属于它的条目。
     */
    public List<String> missingMemberLines() {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : missingMembers.entrySet()) {
            for (String member : entry.getValue()) {
                lines.add(entry.getKey() + "#" + member);
            }
        }
        return List.copyOf(lines);
    }

    /**
     * 按需求面统计：{@code demanded} 是本次加载里被点名过的类名（点分或内部名均可），重复只算一次。
     *
     * <p>索引里查不到的类按**包前缀**判它是不是垫片面的债：{@code net/minecraftforge/**} 这类前缀下的点名
     * 是垫片需求（L5 的 {@code IForge*} 补丁接口就在这一栏），别的包查不到属于「我们自己 / 制品自有的类」，
     * 不进这个刻度。前缀判据与生成器取垫片面时是同一份（{@link HostIndexJarBuilder#isShimPackage}）。
     */
    public static ShimCoverage of(HostClassIndex index, Collection<String> demanded) {
        Map<String, Set<String>> byClass = new LinkedHashMap<>();
        for (String name : demanded) {
            byClass.computeIfAbsent(name, key -> new TreeSet<>());
        }
        return of(index, byClass);
    }

    /**
     * 同上，并且记住**每个类被要过哪些成员**：{@code demand} 的键是类名，值是成员选择器
     * （{@code name(desc)} 或裸名）。缺的成员由索引的成员表如实判出来，不由调用方转述。
     */
    public static ShimCoverage of(HostClassIndex index, Map<String, ? extends Collection<String>> demand) {
        Map<String, Set<String>> distinct = new TreeMap<>();
        for (Map.Entry<String, ? extends Collection<String>> entry : demand.entrySet()) {
            String canonical = index.canonicalName(entry.getKey());
            distinct.computeIfAbsent(canonical, key -> new TreeSet<>()).addAll(entry.getValue());
        }
        int complete = 0;
        int partial = 0;
        int absent = 0;
        int notShim = 0;
        Map<String, List<String>> missing = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : distinct.entrySet()) {
            String name = entry.getKey();
            java.util.Optional<HostClassIndex.SourceKind> kind = index.kindOf(name);
            if (kind.isEmpty()) {
                if (HostIndexJarBuilder.isShimPackage(name)) {
                    absent++;
                    // 类都不在索引里：它被要过的每个成员都答不上，一个都不能漏。
                    missing.put(name, new ArrayList<>(entry.getValue()));
                } else {
                    notShim++;
                }
                continue;
            }
            boolean shim = kind.get() == HostClassIndex.SourceKind.SHIM
                    || kind.get() == HostClassIndex.SourceKind.SHIM_VERIFIED;
            if (!shim) {
                notShim++;
                continue;
            }
            if (index.memberCoverage(name) == HostClassIndex.MemberCoverage.COMPLETE) {
                complete++;
                continue;
            }
            partial++;
            missing.put(name, index.absentMembers(name, entry.getValue()));
        }
        return new ShimCoverage(
                distinct.size() - notShim, complete, partial, absent, notShim, index.shimFaceClasses(), Map.copyOf(missing));
    }
}
