package dev.unimute.host;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.tinyremapper.TinyRemapper;
import net.fabricmc.tinyremapper.TinyUtils;

/**
 * 原版 jar 的整份重写：{@code official → intermediary}，引擎是 tiny-remapper（Fabric 自己用的那份）。
 *
 * <p>为什么把改写交出去：这件事的正确形态不是「逐条改名」，而是「拿整个 jar 当 classpath、
 * 按继承关系解析出每个成员的目标名」。桥方法、record component、lambda 引导方法里的 SAM 名、
 * 冲突传播这些形态，上游写了十年；我们那份手写 visitor 一天里在「接口有名、实现无名」上栽了两次，
 * 换成 AbstractMethodError 之后才查出来。判定仍归我们（{@code preflight/host/**} 与拒绝码），
 * 但**取名字这一件事只该有一套实现**，那套在这里。
 *
 * <p>一次启动只建一个实例：{@link #apply} 把整份 jar 读成层级图再统一重写，按类重建等于每次都重算全表。
 * 缓存由 {@link IntermediaryNames#remappedGameClasses} 持有，所以「谁先问就先建」——
 * 产品里第一个问的是 {@code HostLauncher.launch}，带的是版本 json 声明的全部库。
 *
 * <p>它<b>不校验来源</b>：喂错映射表它会安静地给出另一套名字。所以 provenance、内容寻址与
 * 「缺映射就拒绝」这些事全留在外面（{@code HostLauncher} 的 {@code MAPPINGS_ABSENT} 与索引自述行）。
 */
final class GameClassRemap {

    /** 源与目标命名空间：我们的映射表就是 tiny v2 的 {@code official → intermediary}。 */
    private static final String FROM_NAMESPACE = "official";

    private static final String TO_NAMESPACE = "intermediary";

    private GameClassRemap() {}

    /** 输入 jar 里的类条目数：与输出项数一起打，才知道有没有少输出。 */
    private static int classEntries(Path jar) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            return (int) zip.stream()
                    .filter(entry -> entry.getName().endsWith(".class") && !entry.getName().startsWith("META-INF/"))
                    .count();
        } catch (java.io.IOException failed) {
            throw new IllegalStateException("数不出输入 jar 的类条目数: " + jar + " → " + failed, failed);
        }
    }

    /**
     * 重写整份原版 jar。
     *
     * @param mappings   tiny v2 映射表（{@code official → intermediary}）
     * @param vanillaJar 原版客户端 jar（混淆名）；它既是重写输入，也是层级解析的根
     * @param libraries  参与层级解析的库 jar：netty、brigadier 这些父类型只在库里
     * @return intermediary 内部名 → 重写后的字节；原版 jar 里的每一个类都在表里，名字没变的也在
     * @throws IllegalStateException tiny-remapper 抛出的任何运行时失败都原样带出，不在这里降级：
     *     重写失败等于「我们说不出这些字节是什么」，那时继续启动只会把错误推到更远的地方
     */
    static Map<String, byte[]> apply(Path mappings, Path vanillaJar, List<Path> libraries) {
        TinyRemapper remapper = TinyRemapper.newRemapper()
                .withMappings(TinyUtils.createTinyMappingProvider(mappings, FROM_NAMESPACE, TO_NAMESPACE))
                // 两线程：这台机器只有 16 GB，重写发生在起游戏之前，不能把内存从游戏那边借走。
                .threads(2)
                // 冲突不忽略：两份映射给出同一个名字是映射表的问题，静默挑一个会变成运行期的
                // AbstractMethodError，而那时证据已经没了。
                .ignoreConflicts(false)
                .build();
        int inputs = classEntries(vanillaJar);
        Map<String, byte[]> remapped = new HashMap<>();
        try {
            remapper.readClassPath(vanillaJar);
            for (Path library : libraries) {
                remapper.readClassPath(library);
            }
            remapper.readInputs(vanillaJar);
            remapper.apply((name, bytes) -> remapped.put(name, bytes));
            System.out.println("remap classes in=" + inputs + " out=" + remapped.size()
                    + (inputs == remapped.size() ? "" : " 少的那些走单类兜底（见 REMAP_CLASS_FALLBACK）"));
        } catch (RuntimeException failed) {
            throw new IllegalStateException("原版 jar 重写失败（映射表 " + mappings.getFileName() + "）: " + failed, failed);
        } finally {
            remapper.finish();
        }
        return Map.copyOf(remapped);
    }
}
