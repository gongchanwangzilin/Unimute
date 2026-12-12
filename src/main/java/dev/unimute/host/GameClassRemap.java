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

    /**
     * 源与目标命名空间用**产品词汇**说（{@code official → intermediary}），到表头怎么拼由
     * {@link MappingNamespaces} 一处翻译：我们的 1.20.1 表头写的是 {@code mojmap intermediary}，
     * 把 {@code official} 直接当列名喂给 tiny-remapper，整份重写会在第一步抛
     * {@code invalid new source ns official}。
     */
    private static final String FROM_NAMESPACE = MappingNamespaces.OFFICIAL;

    private static final String TO_NAMESPACE = MappingNamespaces.INTERMEDIARY;

    private GameClassRemap() {}

    /** 输入 jar 里的类条目数：与输出项数一起打，才知道有没有少输出。 */
    private static java.util.List<String> classEntries(Path jar) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            return zip.stream()
                    .map(java.util.zip.ZipEntry::getName)
                    .filter(name -> name.endsWith(".class") && !name.startsWith("META-INF/"))
                    .map(name -> name.substring(0, name.length() - ".class".length()))
                    .sorted()
                    .toList();
        } catch (java.io.IOException failed) {
            throw new IllegalStateException("读不出输入 jar 的类条目: " + jar + " → " + failed, failed);
        }
    }

    /**
     * jar 的内容指纹前八位：两个「重写视图类条数不同」的调用只要把这一位并排打出来，
     * 「两份 jar」与「同一份 jar 重写不稳定」就当场分开，不用再猜（真机为这两个数猜了两轮）。
     */
    private static String jarSuffix(Path jar) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(java.nio.file.Files.readAllBytes(jar));
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < 4; index++) {
                text.append(String.format("%02x", digest[index]));
            }
            return text.toString();
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException failed) {
            throw new IllegalStateException("算不出宿主 jar 的指纹: " + jar + " → " + failed, failed);
        }
    }

    /**
     * 映射表里的「官方名 → intermediary 名」，只取 {@code c} 行（类级）。
     *
     * <p>为什么要在诊断里自己读一遍：{@code remapper.apply} 回调只给新名字，「哪个输入没被整份重写产出」
     * 只能拿输入名换成期望的产出名再查。少算这一层，报表上就只剩一句「少的那些走单类兜底」——
     * 而真机日志里一条 {@code REMAP_CLASS_FALLBACK} 都没有，那句话既不准确也无从核对。
     */
    private static java.util.Map<String, String> readClassMap(Path mappings, MappingNamespaces.Table header) {
        // 单元列号由表头解析出来，不写死 1/2：表头是 `mojmap intermediary` 时第 1 列是官方名，换成
        // `official intermediary` 也一样；但若某张表多一列（`official intermediary srg`），写死就会读错列。
        int from = 1 + header.columns().indexOf(MappingNamespaces.officialColumnOf(header));
        int to = MappingNamespaces.nameCellIndex(header, TO_NAMESPACE);
        java.util.Map<String, String> table = new java.util.HashMap<>();
        try {
            for (String line : java.nio.file.Files.readAllLines(mappings, java.nio.charset.StandardCharsets.UTF_8)) {
                String[] cells = line.split("	");
                if (cells.length > Math.max(from, to) && "c".equals(cells[0])) {
                    table.put(cells[from], cells[to]);
                }
            }
        } catch (java.io.IOException failed) {
            throw new IllegalStateException("读不出映射表的类级条目: " + mappings + " → " + failed, failed);
        }
        return table;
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
        // 表头先解析一次：命名的唯一来源，下面取列号与喂给 tiny-remapper 的都用它，不在这里再猜一遍。
        MappingNamespaces.Table header = MappingNamespaces.tableOf(mappings);
        // 这一份表只有一种形态：`tiny 2 0 official mojmap intermediary`。**没有挑表这一步**——
        // 今天这次事故的全部原因是喂错表（喂的是 mojmap→intermediary 的两列表），而输入 jar 里的是
        // 官方混淆名 `acs`。两列表在头一列写着 mojmap 时，`official` 这个产品词汇会经别名命中它，
        // 于是重写安静地跑完、一个类都没改名，`missing=0` 还照样成立。两份表就是同一次事故的下一次机会。
        String fromNamespace = MappingNamespaces.officialColumnOf(header);
        String toNamespace = MappingNamespaces.columnFor(header, TO_NAMESPACE);
        TinyRemapper remapper = TinyRemapper.newRemapper()
                .withMappings(TinyUtils.createTinyMappingProvider(mappings, fromNamespace, toNamespace))
                // 两线程：这台机器只有 16 GB，重写发生在起游戏之前，不能把内存从游戏那边借走。
                .threads(2)
                // 冲突不忽略：两份映射给出同一个名字是映射表的问题，静默挑一个会变成运行期的
                // AbstractMethodError，而那时证据已经没了。
                .ignoreConflicts(false)
                .build();
        java.util.List<String> inputs = classEntries(vanillaJar);
        // tiny-remapper 的 apply 回调**由它自己的 worker 线程调用**（.threads(2)），所以这张表必须并发安全：
        // 普通 HashMap 被两个线程同时 put 会撞出 `HashMap$Node cannot be cast to HashMap$TreeNode`
        // （真机在夹具里抛过），也会静默丢条目——表现正是「同一份 jar 两次重写出不同的数」。
        Map<String, byte[]> remapped = new java.util.concurrent.ConcurrentHashMap<>();
        try {
            remapper.readClassPath(vanillaJar);
            for (Path library : libraries) {
                remapper.readClassPath(library);
            }
            remapper.readInputs(vanillaJar);
            remapper.apply((name, bytes) -> remapped.put(name, bytes));
            // 逐类核对，而不是只报两个数：整份重写少产出的类必须点名，并说清它的期望产出名。
            // 真机代价：上一版只写「少的那些走单类兜底」，而整份日志一条 REMAP_CLASS_FALLBACK 都没有 ——
            // 那句话既不准确，也无法核对到底少了谁。
            // 判据必须是「这个输入**以任何一种名字**都不在产出里」，而不是「按映射表翻出来的那个名字不在」：
            // 映射表的第 1 列可能不是这份 jar 的命名（mojmap 表对 official jar），只比翻出来的名字会把
            // 正常产出大量误报成 missing（真机：7436 输入、out=7431，却报 missing=2874）。
            java.util.Map<String, String> classMap = readClassMap(mappings, header);
            java.util.List<String> missing = inputs.stream()
                    .filter(name -> !remapped.containsKey(name) && !remapped.containsKey(classMap.getOrDefault(name, name)))
                    .toList();
            // `in=N renamed=0` 必须是刺眼的：`missing` 这一栏对「整份重写什么都没做」是免疫的——
            // 空转时产出保留原名，于是「原名不在产出里」与「翻出来的名字不在产出里」两个条件同时为假，
            // missing 恒为 0。**任何计数只要能被「什么都不做」满足，它就不是检查。**
            java.util.Set<String> produced = remapped.keySet();
            long renamed = inputs.stream().filter(name -> !produced.contains(name)).count();
            System.out.println("remap classes jar=" + vanillaJar.getFileName() + " sha256=" + jarSuffix(vanillaJar)
                    + " in=" + inputs.size() + " renamed=" + renamed + " out=" + remapped.size()
                    + " missing=" + missing.size());
            for (String name : missing) {
                System.out.println("remap class missing input=" + name
                        + " expected=" + classMap.getOrDefault(name, name)
                        + " reason=整份重写没有产出该条目（单类兜底若接手会另报 REMAP_CLASS_FALLBACK）");
            }
            // 一个类都没改名，等于这张表不描述这份 jar：官方名到 intermediary 名一个都没变过。
            // 这不是「这个版本正好没有混淆」，而是「我们喂了另一套名字的表」——继续往下走，
            // 下游拿到的是 `acs` 这种名字，症状会出现在离这里很远的地方（BOOTSTRAP_FALLBACK_UNRESOLVED）。
            if (!inputs.isEmpty() && renamed == 0) {
                throw new IllegalStateException(MappingNamespaces.NAMESPACE_COLUMN_ABSENT
                        + " 整份重写在 in=" + inputs.size() + " 个类上一个都没改名（renamed=0）："
                        + "这张表描述的不是这份 jar 的命名（输入 " + vanillaJar.getFileName() + " 是官方混淆名，"
                        + "表头 " + header.headerLine().replace('	', ' ') + "）。"
                        + "改名数为 0 时 missing 恒为 0，所以这条判据不能靠 missing");
            }
        } catch (RuntimeException failed) {
            throw new IllegalStateException("原版 jar 重写失败（映射表 " + mappings.getFileName() + "）: " + failed, failed);
        } finally {
            remapper.finish();
        }
        return Map.copyOf(remapped);
    }
}
