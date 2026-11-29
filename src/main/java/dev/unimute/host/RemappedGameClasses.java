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
        return new RemappedGameClasses(officialBytes, names, List.copyOf(libraries));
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
        byte[] rewritten = remapped.get(intermediaryInternalName);
        if (rewritten == null) {
            // 有自己的名字、却不在重写表里：只可能是「重写输入不是这份 jar」或「类名映射与重写表不同源」。
            // 两种情况都不是模组的问题，直接带证据拒，不许回退到未改写的字节。
            throw new IllegalStateException("重写表里没有这个类: official=" + officialOf(intermediaryInternalName)
                    + " intermediary=" + intermediaryInternalName + "（重写表大小=" + remapped.size() + "）");
        }
        // 每一份游戏类字节都过这两道门：签名不许少（少了是把泛型元数据抹掉），
        // 混淆名不许残留（残留是这份字节没走重写——名字没变的类最容易从这里漏出去）。
        SignaturePreservation.requirePreserved(intermediaryInternalName, original, rewritten);
        ObfuscatedNameResidue.requireNone(intermediaryInternalName, rewritten, names);
        return rewritten;
    }

    /** 计数口径：改写过的类数（报告用，不进可比输出）。 */
    int rewrittenCount() {
        return cache.size();
    }
}
