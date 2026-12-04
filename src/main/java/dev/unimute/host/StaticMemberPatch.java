package dev.unimute.host;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「首次 {@code defineClass} 之前给原版类补静态成员」的机械接口。
 *
 * <p><b>为什么必须有这一层</b>：上游给原版类打的那些补丁（{@code class_4696#getRenderLayers}、
 * {@code class_4603#renderFluid} 这类）对模组来说就是**原版类上的静态成员**，模组字节码里是直接
 * {@code invokestatic} 打到那个类上的。我们新建任何自己的类都接不到这条调用——成员必须真的长在
 * 原版类上，而且必须在它被第一次定义之前长上去，因为类一旦定义，字节就定死了。
 *
 * <p><b>这一层只管机制，不管语义</b>：哪个类要补哪些成员、补成什么样，是渲染侧的事
 * （{@code ClientRenderTypeRegistry} 那一边）；这里只做三件事：装一张按内部名索引的表、
 * 在 {@link HostClassLoader#findClass} 定义前查表、以及把「声明了要补却什么都没补上」变成一次带码的失败。
 *
 * <p><b>三条判据（写死在这里，不靠调用方自觉）</b>：
 *
 * <ol>
 *   <li><b>不许静默缺席</b>：表里声明了某个类，补丁却没有改变它的字节 → 抛
 *       {@link #CLIENT_RENDER_TYPE_PATCH_ABSENT}，让它在链接期响，而不是让模组撞
 *       {@code NoSuchMethodError} 之后把账算到模组头上。</li>
 *   <li><b>幂等</b>：同一个类被补第二次是执行器的缺陷（两次追加会产生重复成员，JVM 直接
 *       {@code ClassFormatError}）。这里记账并抛，不做「再补一遍」。</li>
 *   <li><b>一个类只能有一个补丁</b>：安装时按目标类去重，两个补丁声明同一个类 → 安装即失败并点名两个来源。</li>
 * </ol>
 *
 * <p>表在第一个原版类被定义之前安装（与 AT 同一个时机：拿到制品清单发生在装载入口，与本加载器的
 * 构造时机不同），装一次、只读。
 */
public interface StaticMemberPatch {

    /**
     * 补丁在 {@code CLIENT_RENDER_TYPE_PATCH_ABSENT} 上的证据形态：声明了补丁，字节却没变。
     *
     * <p>由 L1 登记（{@code 主} 已在码表里加上这一条）；这里持常量是为了让产出点与登记逐字一致。
     */
    String CLIENT_RENDER_TYPE_PATCH_ABSENT = "CLIENT_RENDER_TYPE_PATCH_ABSENT";

    /** 这份补丁负责的类（内部名，{@code net/minecraft/class_4696} 这种形态）。 */
    Set<String> targetClasses();

    /**
     * 给一份字节补上静态成员。
     *
     * @param internalName 目标类内部名
     * @param original 定义前的原始字节
     * @return 补完的字节；**必须与 {@code original} 不同**，否则由 {@link #apply} 判成
     *         {@link #CLIENT_RENDER_TYPE_PATCH_ABSENT}
     */
    byte[] patch(String internalName, byte[] original);

    /**
     * 安装点：装一次、只读。装载入口在打开 {@link HostClassLoader} 之前调用。
     *
     * @param patches 补丁列表；目标类重复直接失败并点名两个来源
     */
    static void install(Collection<StaticMemberPatch> patches) {
        Objects.requireNonNull(patches, "patches");
        Map<String, StaticMemberPatch> byClass = new LinkedHashMap<>();
        for (StaticMemberPatch patch : patches) {
            Objects.requireNonNull(patch, "patch");
            for (String internal : patch.targetClasses()) {
                StaticMemberPatch previous = byClass.putIfAbsent(internal, patch);
                if (previous != null && previous != patch) {
                    throw new IllegalStateException("类 " + internal + " 被两份静态成员补丁声明（"
                            + previous.getClass().getName() + " 与 " + patch.getClass().getName()
                            + "）：一次定义只能补一次，两份补丁追加出来的成员会重复");
                }
            }
        }
        Installed.byClass = Map.copyOf(byClass);
        Installed.applied.clear();
        // 装配自证：几个目标类、每个类由哪份补丁负责。只报个数时，「补的是哪几个类」要靠人去读字节——
        // 而这一行的用处正是让人一眼看出「这次哪些原版类会长出成员」，以及哪一份补丁在负责它们。
        // 0 也照打：`targets=0` 与「装配点根本没被调用」在日志里是两件事，必须分得开。
        System.out.println("static-member-patches targets=" + Installed.byClass.size()
                + (Installed.byClass.isEmpty()
                        ? "（本次启动没有装配任何静态成员补丁：上游补丁的成员一个都不会长出来）"
                        : " list=" + String.join(",", targets().stream()
                                .map(internal -> internal + "@"
                                        + Installed.byClass.get(internal).getClass().getName())
                                .toList())));
    }

    /** 接口字段是 {@code static final}，可变状态放这个持有者里：装载点是静态的，与 AT 同一时机。 */
    final class Installed {

        /** 内部名 → 补丁。空表是合法状态（没有渲染类被声明时就是空的）。 */
        static volatile Map<String, StaticMemberPatch> byClass = Map.of();

        /** 已经补过的类（内部名）。第二次命中是执行器缺陷，见判据 2。 */
        static final Set<String> applied = ConcurrentHashMap.newKeySet();

        private Installed() {}
    }

    /** 这个类有没有声明补丁。给 {@link HostClassLoader#supplies} 与摘要用。 */
    static boolean covers(String internalName) {
        return Installed.byClass.containsKey(internalName);
    }

    /** 本次装了几个目标类（0 也要能报 0）。 */
    static int targetCount() {
        return Installed.byClass.size();
    }

    /**
     * 定义前调用：命中就补，没命中原样返回。
     *
     * @param internalName 目标类内部名
     * @param bytes 定义前的字节（AT 加宽之后、写回校验之前）
     * @return 要交给 JVM 的字节
     */
    static byte[] apply(String internalName, byte[] bytes) {
        StaticMemberPatch patch = Installed.byClass.get(internalName);
        if (patch == null) {
            return bytes;
        }
        if (!Installed.applied.add(internalName)) {
            throw new IllegalStateException("类 " + internalName + " 被补丁了第二次（"
                    + patch.getClass().getName() + "）：重复追加静态成员会让 JVM 以 ClassFormatError 拒绝整份字节");
        }
        byte[] patched = patch.patch(internalName, bytes);
        if (patched == bytes) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": " + internalName
                    + " 声明了静态成员补丁（" + patch.getClass().getName() + "），但补丁返回的是原始字节——"
                    + "成员没长上去，模组会撞 NoSuchMethodError；归 LOADER_DEFECT（补丁数据与机制对不上）");
        }
        return patched;
    }

    /**
     * 哪些类会在这场启动里被补（按内部名排序，键是唯一真值）。
     *
     * <p>读者是 {@link #install} 的装配自证行 {@code static-member-patches … list=…}：
     * 只报个数时，「补的是哪几个类」得靠人去读字节才知道。
     */
    static List<String> targets() {
        List<String> names = new ArrayList<>(Installed.byClass.keySet());
        names.sort(String::compareTo);
        return names;
    }

    /** 空 Optional 只在没声明时出现；给需要区分的调用方（测试与摘要）用。 */
    static Optional<StaticMemberPatch> patchFor(String internalName) {
        return Optional.ofNullable(Installed.byClass.get(internalName));
    }
}
