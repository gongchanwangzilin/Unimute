package dev.unimute.host;

import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 「同一个模组 id 被谁声明了」的作用域判据：装载期与仲裁期共用这一份。
 *
 * <h2>为什么需要「作用域」</h2>
 *
 * <p>一个模组 id 出现两次，未必是冲突。制品把自己的依赖库打进 {@code META-INF/jars/}、
 * {@code META-INF/jarjar/} 是生态常态，于是同一个 <b>库</b> id（{@code mixinextras}、{@code fabric-api-base}…）
 * 会分别出现在好几个父制品里。把它们算成「两个制品声明同一个模组」会整批判死，
 * 而玩家手上这些文件本来就是一装一整套。
 *
 * <p>作用域因此定义为<b>父制品</b>：
 *
 * <table>
 *   <caption>四种形态与结局</caption>
 *   <tr><th>形态</th><th>结局</th></tr>
 *   <tr><td>两个顶层制品同 id</td><td>{@link Collision.Duplicate}</td></tr>
 *   <tr><td>嵌套库与顶层模组同 id</td><td>{@link Collision.Duplicate}</td></tr>
 *   <tr><td>同一个父制品里两份同 id 的库</td><td>{@link Collision.Duplicate}</td></tr>
 *   <tr><td>不同父制品各带一份同 id 的库</td><td>{@link Collision.Isolateless}：我方隔离债，不拒</td></tr>
 * </table>
 *
 * <h2>大小写</h2>
 *
 * <p>id 折叠大小写后归组：两个加载器的依赖解析都按大小写不敏感处理 id，
 * 这里若按字节比，{@code Sodium} 与 {@code sodium} 会在装载期并存、到注册期才撞——那是更难查的形态。
 * 报表里给出首次出现的拼写。
 */
public final class ModIdScopes {

    /** 嵌套件的来源写法：{@code 外层制品!/内层路径}（与 {@code convert/NestedModules} 一致）。 */
    public static final String NESTED_SEPARATOR = "!/";

    private ModIdScopes() {
    }

    /**
     * 一条「谁声明了这个 id」的事实。
     *
     * @param artifact {@code outer.jar} 或 {@code outer.jar!/META-INF/jars/inner.jar}
     * @param modId    声明里的 id 原文
     * @param version  声明里的版本原文（缺省 {@code "0"}，与 {@code UmIr.Identity} 同口径）
     */
    public record Claim(String artifact, String modId, String version) {
        public Claim {
            if (artifact == null || artifact.isBlank()) {
                throw new IllegalArgumentException("claim.artifact 不得为空：作用域要从它算");
            }
            if (modId == null || modId.isBlank()) {
                throw new IllegalArgumentException("claim.modId 不得为空");
            }
            version = version == null || version.isBlank() ? "0" : version;
        }

        public boolean nested() {
            return artifact.contains(NESTED_SEPARATOR);
        }

        /** 作用域：外层制品的文件名；顶层声明的作用域就是它自己。 */
        public String scope() {
            int cut = artifact.indexOf(NESTED_SEPARATOR);
            return cut < 0 ? artifact : artifact.substring(0, cut);
        }

        /** 台账里的一行：{@code 来源(版本)}。 */
        public String describe() {
            return artifact + "(" + version + ")";
        }
    }

    /** 一个 id 的碰撞结论。两种结局互斥，调用方必须都处理（不许只认其中一种）。 */
    public sealed interface Collision {

        /** 报表里的 id 拼写（首次出现的那个）。 */
        String modId();

        List<Claim> claims();

        /** 真正的冲突：同场加载无法决定谁生效。 */
        record Duplicate(String modId, List<Claim> claims) implements Collision {
            public Duplicate {
                claims = List.copyOf(claims);
            }
        }

        /**
         * 跨父同名库：不是制品的错，是我们还没有「同一 id 两份实现运行期隔离」的能力。
         *
         * <p>默认继续加载，但必须把两份来源与版本显式写出来——静默并进一个命名空间，
         * 会让模组按另一份实现的版本走分支。
         */
        record Isolateless(String modId, List<Claim> claims) implements Collision {
            public Isolateless {
                claims = List.copyOf(claims);
            }

            /** 涉及的外层制品，按名字排序（确定性：与线程调度无关）。 */
            public List<String> parents() {
                List<String> parents = new ArrayList<>();
                for (Claim claim : claims) {
                    if (!parents.contains(claim.scope())) {
                        parents.add(claim.scope());
                    }
                }
                parents.sort(Comparator.naturalOrder());
                return List.copyOf(parents);
            }
        }
    }

    /**
     * 按作用域给整批声明归类：只返回需要留痕的 id（声明一次的 id 不进结果）。
     *
     * <p>排序固定（id → 来源 → 版本），结果与输入顺序、线程调度无关。
     */
    public static List<Collision> classify(List<Claim> claims) {
        Map<String, List<Claim>> byId = new LinkedHashMap<>();
        List<Claim> ordered = new ArrayList<>(claims);
        ordered.sort(Comparator.comparing(Claim::modId, Comparator.comparing(ModIdScopes::fold))
                .thenComparing(Claim::artifact)
                .thenComparing(Claim::version));
        for (Claim claim : ordered) {
            byId.computeIfAbsent(fold(claim.modId()), key -> new ArrayList<>()).add(claim);
        }
        List<Collision> collisions = new ArrayList<>();
        for (List<Claim> sharing : byId.values()) {
            if (sharing.size() >= 2) {
                collisions.add(classifyOne(sharing));
            }
        }
        return List.copyOf(collisions);
    }

    /** 整批模组的声明（嵌套件的 artifact 已带 {@code !/} 前缀，作用域直接可算）。 */
    public static List<Claim> claimsOf(List<UmIr.Mod> mods) {
        List<Claim> claims = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            claims.add(new Claim(mod.artifact().fileName(), mod.mod().id(), mod.mod().version()));
        }
        return List.copyOf(claims);
    }

    private static Collision classifyOne(List<Claim> sharing) {
        String modId = sharing.get(0).modId();
        int top = 0;
        List<String> parents = new ArrayList<>();
        for (Claim claim : sharing) {
            if (!claim.nested()) {
                top++;
            } else if (!parents.contains(claim.scope())) {
                parents.add(claim.scope());
            }
        }
        // 顶层出现两次，或顶层与某个内嵌层同 id：都是同一个身份两个来源，同场无法决定谁生效。
        if (top >= 1) {
            return new Collision.Duplicate(modId, sharing);
        }
        // 全是内嵌库：同一个父里两份仍是冲突，跨父才是我们的隔离债。
        if (parents.size() == 1) {
            return new Collision.Duplicate(modId, sharing);
        }
        return new Collision.Isolateless(modId, sharing);
    }

    private static String fold(String modId) {
        return modId.toLowerCase(Locale.ROOT);
    }
}
