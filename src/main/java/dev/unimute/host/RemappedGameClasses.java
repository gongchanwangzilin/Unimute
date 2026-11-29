package dev.unimute.host;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 游戏类的加载路径：原版 jar 的混淆字节 → 按 {@link IntermediaryNames} 改写成 intermediary → 定义。
 *
 * <p>本类只承担「读、改写、缓存」三件事，判定与报告留在 {@link HostClassLoader}：
 * <ul>
 *   <li>同一个类只取回一次（{@link #cache}）：整份重写只做一次，重复查表只是浪费；</li>
 *   <li>改写结果按 intermediary 内部名索引，注入层拿到的就是这张表；</li>
 *   <li><b>原版 jar 里的每一个类都走本路径</b>，不是「对照表里改得动名字的类」才走。判据是字节在不在
 *       原版 jar 里，不是名字在不在对照表里：{@code com/mojang/blaze3d/**} 这类类的名字本来就是明文，
 *       对照表不给它们 {@code class_} 名，但它们的<b>描述符里引用的混淆类型必须改写</b>。
 *       只改写「名字要变的类」，必然漏掉所有「名字不变却引用了混淆类型的类」；</li>
 *   <li>不在原版 jar 里的类（{@code libraries/} 下第三方库、JDK 类型）不进本路径——它们由父层提供，
 *       改名会破坏与真实依赖的二进制兼容。同一前缀下「原版 jar 的类改写、库 jar 的类原样」，
 *       分界是字节来源，不是包名。</li>
 * </ul>
 */
final class RemappedGameClasses {

    /** 内部类按「外部类 + $ + 原简单名」回退时打的降级码：用别的名字顶上去必须留痕。 */
    static final String INNER_NAME_DEGRADED = "REWRITE_INNER_NAME_DEGRADED";

    /** 整份重写没输出某一项时的单类兜底：这一类只改了名字，其余引用仍是混淆名。 */
    static final String REMAP_CLASS_FALLBACK = "REMAP_CLASS_FALLBACK";

    private final Map<String, byte[]> officialBytes;
    private final IntermediaryNames names;
    private final List<Path> libraries;
    private final Map<String, byte[]> cache = new HashMap<>();

    private RemappedGameClasses(
            Map<String, byte[]> officialBytes, IntermediaryNames names, List<Path> libraries) {
        this.officialBytes = officialBytes;
        this.names = names;
        this.libraries = libraries;
    }

    /** 预读原版 jar 的全部类字节（键为混淆内部名）；重写由 {@link IntermediaryNames} 那一份整 jar 结果供给。 */
    static RemappedGameClasses prepare(Map<String, byte[]> officialBytes, IntermediaryNames names) {
        return prepare(officialBytes, names, List.of());
    }

    /**
     * 带库的重写视图：库里才有 netty、brigadier 这些父类型，缺了它们继承链会在库边界断掉。
     *
     * @param libraries 参与层级解析的库 jar；只有本进程第一次建引擎的那份生效（见
     *                  {@link IntermediaryNames#remappedGameClasses}）
     */
    static RemappedGameClasses prepare(
            Map<String, byte[]> officialBytes, IntermediaryNames names, List<Path> libraries) {
        RemappedGameClasses game = new RemappedGameClasses(officialBytes, names, List.copyOf(libraries));
        game.reportShape();
        return game;
    }

    /**
     * 两份表的形状必须对得上：{@code officialBytes} 是「要定义的这份 jar」的类表，
     * 重写结果是「映射表 + {@code names} 记着的那份 jar」算出来的。两者不是同一份 jar 时，
     * 就会出现「要定义的这个类从来没被重写过」——那不是内部类的锅，是两只手拿了不同的 jar。
     * 所以这一行把两个数并排打出来，一眼能看出是不是同一份。
     */
    private void reportShape() {
        Map<String, byte[]> remapped = names.remappedGameClasses(libraries);
        System.out.println("rewrite-shape classes_in_jar=" + officialBytes.size() + " rewritten=" + remapped.size()
                + (officialBytes.size() == remapped.size() ? "" : " 不一致：两份表来自不同的 jar 或重写少输出"));
        if (officialBytes.size() != remapped.size()) {
            // 不一致必须当场停：少的那批类在运行期表现为 TARGET_METHOD_ABSENT（目标方法表读不到）
            // 与 host 侧 NoSuchMethodException，而那两个报错指向的是「类里没有这个方法」，不是「这个类根本没重写」。
            // 「已重写」把产出名翻回官方名再比：产出键是 intermediary 名，输入键是官方名，直接比会全都对不上。
            java.util.Set<String> rewrittenOfficials = remapped.keySet().stream()
                    .map(names::officialName)
                    .filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            java.util.List<String> lost = officialBytes.keySet().stream()
                    .filter(name -> !rewrittenOfficials.contains(name) && !remapped.containsKey(name))
                    .sorted()
                    .limit(10)
                    .toList();
            throw new IllegalStateException("rewrite-shape 不一致：要定义的 jar 有 " + officialBytes.size()
                    + " 个类，整份重写只产出 " + remapped.size() + " 个；前几个没被重写的类：" + lost
                    + "（两份表不是同一份 jar，或重写少输出——继续启动只会得到 TARGET_METHOD_ABSENT）");
        }
    }

    /**
     * 这个类能否由本路径给出：判据是**原版 jar 里有没有它的字节**，不是对照表里有没有它的名字。
     *
     * <p>名字这一维只在「请求名是 intermediary 名」时才需要翻回去；请求名本身已是明文
     * （{@code com/mojang/blaze3d/systems/RenderSystem}）时，它自己就是原版 jar 里的键。
     * 早先这里只认「翻得回去的名字」，于是 {@code com/mojang/**} 全家落到原始字节那条路，
     * 描述符里的混淆名原样带进运行期。
     */
    boolean covers(String intermediaryInternalName) {
        return officialBytes.containsKey(officialOf(intermediaryInternalName));
    }

    /** 请求名 → 原版 jar 里的键：intermediary 名翻回混淆名，翻不回去（明文类）就用它自己。 */
    private String officialOf(String name) {
        String official = names.officialName(name);
        return official == null ? name : official;
    }

    /**
     * 一份字节还残留混淆类名时的拒绝：交给加载器在定义前调用，任何一条绕过改写器的路都会撞上它。
     *
     * @param binaryName 点分二进制名，只用于证据
     * @param bytes      即将被定义的字节
     */
    void requireNoResidue(String binaryName, byte[] bytes) {
        ObfuscatedNameResidue.requireNone(binaryName, bytes, names);
    }

    /**
     * 取 intermediary 命名的字节。
     *
     * @return 该类不是游戏类、或原版 jar 里没有它的字节时返回 {@code null}
     */
    byte[] bytes(String intermediaryInternalName) {
        if (!covers(intermediaryInternalName)) {
            return null;
        }
        return cache.computeIfAbsent(intermediaryInternalName, this::rewrite);
    }

    /** 一次性把全部游戏类改写好：注入层的输入需要整张表，而不是等被问到才改写。 */
    Map<String, byte[]> allBytes() {
        Map<String, byte[]> all = new java.util.TreeMap<>();
        for (String official : officialBytes.keySet()) {
            byte[] rewritten = bytes(names.mapClass(official));
            if (rewritten != null) {
                all.put(names.mapClass(official), rewritten);
            }
        }
        return new java.util.LinkedHashMap<>(all);
    }

    private byte[] rewrite(String intermediaryInternalName) {
        byte[] original = officialBytes.get(officialOf(intermediaryInternalName));
        if (original == null) {
            throw new IllegalStateException("原版 jar 里没有这个类的字节: " + intermediaryInternalName);
        }
        Map<String, byte[]> remapped = names.remappedGameClasses(libraries);
        byte[] rewritten = lookup(remapped, intermediaryInternalName);
        if (rewritten != null) {
            // 每一份游戏类字节都过这两道门：签名不许少（少了是把泛型元数据抹掉），
            // 混淆名不许残留（残留是这份字节没走重写——名字没变的类最容易从这里漏出去）。
            SignaturePreservation.requirePreserved(intermediaryInternalName, original, rewritten);
            ObfuscatedNameResidue.requireNone(intermediaryInternalName, rewritten, names);
            return rewritten;
        }
        // 整份重写没给这一项：退到单类兜底，让游戏能起来，并把这一处缺口喊出来。
        // 这里**不过**混淆名残留那道门：兜底只改了类名与自引用，其余引用保持混淆名，过门必红——
        // 已知代价写在 {@link SingleClassRemap} 上，不是遗漏。签名那道门照过：少泛型元数据是另一码事。
        byte[] fallback = SingleClassRemap.rename(original, officialOf(intermediaryInternalName),
                intermediaryInternalName);
        SignaturePreservation.requirePreserved(intermediaryInternalName, original, fallback);
        System.out.println(REMAP_CLASS_FALLBACK + ": 整份重写里没有这一项，只改了这个类自己的名字 "
                + "official=" + officialOf(intermediaryInternalName) + " intermediary=" + intermediaryInternalName
                + " table=" + remapped.size() + "（这一类内部对其余游戏类的引用仍是混淆名）");
        return fallback;
    }

    /**
     * 在重写结果里取这一类的字节：先按官方名精确取，取不到再按内部类的形态回退。
     *
     * <p>内部类的 intermediary 名不一定是「外部类名 + {@code $} + 原简单名」——例如 {@code bch$a} 的官方名
     * 是 {@code class_6005$class_6006}（{@code $} 后整个换了）。回退只在我们能同时确认候选名在表里时才用，
     * 并且**每次都打一行降级**——用别的名字顶上去必须留痕，否则下一个人只能看到一个猜不到的名字。
     *
     * @return 取不到返回 {@code null}，由调用方决定兜底还是拒绝
     */
    private byte[] lookup(Map<String, byte[]> remapped, String intermediaryInternalName) {
        byte[] exact = remapped.get(intermediaryInternalName);
        if (exact != null) {
            return exact;
        }
        String official = officialOf(intermediaryInternalName);
        int dollar = official == null ? -1 : official.lastIndexOf('$');
        int intermediaryDollar = intermediaryInternalName.lastIndexOf('$');
        if (dollar > 0 && intermediaryDollar > 0) {
            String outerIntermediary = intermediaryInternalName.substring(0, intermediaryDollar);
            String candidate = outerIntermediary + "$" + official.substring(dollar + 1);
            byte[] fallback = remapped.get(candidate);
            if (fallback != null) {
                System.out.println(INNER_NAME_DEGRADED + ": 重写表里没有 " + intermediaryInternalName
                        + "（official=" + official + "），按内部类形态回退到 " + candidate
                        + "：两者都指向同一份外部类，但名字不是映射表给的那个，运行期按回退名链接");
                return fallback;
            }
        }
        return null;
    }

    /** 相似项：同一个外部类下的其它条目，最多三个；打印出来是为了让下一条日志自己带诊断。 */
    private static String similar(Map<String, byte[]> remapped, String intermediaryInternalName) {
        int dollar = intermediaryInternalName.lastIndexOf('$');
        String prefix = dollar > 0 ? intermediaryInternalName.substring(0, dollar + 1) : intermediaryInternalName;
        java.util.List<String> hits = new java.util.ArrayList<>();
        for (String key : new java.util.TreeSet<>(remapped.keySet())) {
            if (key.startsWith(prefix) && hits.size() < 3) {
                hits.add(key);
            }
        }
        return hits.isEmpty() ? "无" : String.join(",", hits);
    }

    /** 计数口径：改写过的类数（报告用，不进可比输出）。 */
    int rewrittenCount() {
        return cache.size();
    }
}
