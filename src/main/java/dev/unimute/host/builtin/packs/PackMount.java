package dev.unimute.host.builtin.packs;

import dev.unimute.host.packs.ModResourceIndex;
import dev.unimute.host.packs.PackLedger;
import dev.unimute.host.packs.PackStackState;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.class_155;
import net.minecraft.class_2561;
import net.minecraft.class_3259;
import net.minecraft.class_3262;
import net.minecraft.class_3264;
import net.minecraft.class_3288;
import net.minecraft.class_5352;
import net.minecraft.class_7699;

/**
 * 把「每个被接受的模组 jar」挂成资源包与数据包，并保证栈顺序是**原版 &lt; 模组 &lt; 玩家资源包**。
 *
 * <p><b>数据从哪进</b>：装载期已接受的制品（{@link PackStackState#accepted()}），每个 jar 一个包，
 * 直接读 jar 本身（{@code class_3259} 包在 jar 的 zip 文件系统上），**不解包、不往玩家目录拷**
 * ——解包会让「这个条目属于哪个 jar」这条身份丢掉，而它正是拒绝时唯一能指的证据。
 *
 * <p><b>栈怎么排</b>：两处注入。`discoverAvailable` 的返回值里并入我们的包（`sources` 是 final 的
 * {@code ImmutableSet}，构造里追加不了，而 {@code reload()} 每次都会重算这张表，所以这里并入的包在
 * `/reload` 与数据包界面重算时一样在）；`rebuildSelected` 的返回值重排成
 * {@code [其它必需包] + [模组按加载序] + [玩家选中]}。
 *
 * <p><b>为什么「靠后者胜」是对的</b>：{@code FallbackResourceManager#getResource} 从自己的包列表
 * **末尾往前**取第一个命中（{@code libs/minecraft-1.20.1-intermediary.jar} 里 {@code class_3294} 的字节码：
 * 下标从 {@code size()-1} 递减），所以列表末尾是最高优先级。这条不是记忆，是字节码。
 *
 * <p>包格式号一律取**本机运行的游戏**（{@code SharedConstants.getCurrentVersion().getPackVersion(type)}），
 * 不写字面数字，也没有版本分支。
 */
public final class PackMount {

    private static Map<String, class_3288> packs;

    private static boolean recorded;

    private PackMount() {
    }

    private static final Set<FileSystem> OPEN_JARS = new LinkedHashSet<>();

    /**
     * 把我们的包并进 {@code discoverAvailable()} 的返回值：**返回一张新表，绝不改入参**。
     *
     * <p>为什么必须返回新表：上游那张表是 {@code ImmutableMap}。第六轮真实启动里直接 {@code putAll} 它的后果是
     * {@code UnsupportedOperationException: ImmutableMap.putAll} 死在 {@code Initializing game}——游戏连主循环都没到。
     * 就算那张表碰巧可写，改完也回不到上游：调用方用的是 {@code discoverAvailable()} 的返回值，不是我们手里这张。
     *
     * <p>顺序：原版在前、我们的包在后。<b>靠后者胜</b>（{@code FallbackResourceManager#getResource} 从列表末尾
     * 往前取第一个命中），所以我们的包必须排在末尾。副本用 {@link LinkedHashMap} 保序，最后套一层不可变视图——
     * {@code Map.copyOf} 不保证遍历顺序，用它会把优先级顺序丢掉。
     *
     * @param available 上游 {@code discoverAvailable()} 的返回值（可能是不可变表）；{@code null} 表示这次没拿到
     * @return 合并后的新表；{@code available} 为 {@code null} 时返回 {@code null}——**调用方据此不要 set**，
     *         只记缺口。往 null 上写、或伪造一张空表，都会把「我们没拿到」变成「上游没有包」
     */
    public static Map<String, class_3288> merged(Map<String, class_3288> available) {
        if (available == null) {
            System.out.println("pack-stack merged=0 reason=discoverAvailable 返回 null"
                    + " detail=我们注入的 RETURN 回调没有把原返回值写进 CallbackInfoReturnable（见 inject/**），"
                    + "调用方因此读到 null；与上游实现无关，本次不挂包");
            return null;
        }
        return merge(available, packs());
    }

    /**
     * 合并本身，两个入参都由调用方给：**纯函数，不碰上游那张表，也不碰我们的包表**。
     *
     * <p>为什么把它单列出来：{@link #packs()} 会去构造 {@code class_3288}（运行期客户端 jar 里的类型），
     * 于是「合并语义」在用例里根本没法验——测试源集没有那份 jar。合并的判据（原版在前、我们的包在后、
     * 返回新表、不改入参、不可写）与「包从哪来」是两件事，分开写才不会因为取包那一步把这一层挡住。
     *
     * @param available 上游 {@code discoverAvailable()} 的返回值
     * @param ours      我们自己的包（{@link #packs()} 的结果）
     * @return 不可变的新表：{@code available} 的条目在前、{@code ours} 在后（靠后者胜）
     */
    static Map<String, class_3288> merge(Map<String, class_3288> available, Map<String, class_3288> ours) {
        Map<String, class_3288> combined = new LinkedHashMap<>(available);
        combined.putAll(ours);
        PackStackState.record("pack-stack packs=" + ours.size() + " mods=" + ours.size()
                + " order=unimute:" + String.join(",", ours.keySet()), PackStackState.lines());
        return Collections.unmodifiableMap(combined);
    }

    /**
     * 重排成 `[其它必需包] + [模组按加载序] + [玩家选中]`。
     *
     * <p>{@code selected} 就是玩家的选择序；`unimute/` 开头的 id 从玩家那一桶里剔回模组那一桶，
     * 否则重启一次顺序就会变（它们会被写进 {@code options.txt} 再读回来）。
     */
    public static List<class_3288> reorder(Collection<String> selected, List<class_3288> current) {
        Map<String, class_3288> ours = packs();
        if (ours.isEmpty()) {
            return current;
        }
        Set<String> chosen = new LinkedHashSet<>(selected);
        List<class_3288> others = new ArrayList<>();
        List<class_3288> mine = new ArrayList<>();
        List<class_3288> players = new ArrayList<>();
        Set<String> present = new LinkedHashSet<>();
        for (class_3288 pack : current) {
            String id = pack.method_14463();
            present.add(id);
            if (ours.containsKey(id)) {
                mine.add(pack);
            } else if (chosen.contains(id)) {
                players.add(pack);
            } else {
                others.add(pack);
            }
        }
        for (Map.Entry<String, class_3288> entry : ours.entrySet()) {
            if (!present.contains(entry.getKey())) {
                mine.add(entry.getValue());
            }
        }
        List<class_3288> ordered = new ArrayList<>(others);
        ordered.addAll(mine);
        ordered.addAll(players);
        if (!recorded) {
            recorded = true;
            PackStackState.record("pack-stack packs=" + ours.size() + " others=" + others.size()
                    + " mods=" + mine.size() + " players=" + players.size()
                    + " order=vanilla<mods<players", PackStackState.lines());
        }
        return ordered;
    }

    /** 每个模组一个包：id 稳定（`unimute/<modId>`），加载序即优先级序。 */
    private static synchronized Map<String, class_3288> packs() {
        if (packs != null) {
            return packs;
        }
        Map<String, class_3288> built = new LinkedHashMap<>();
        List<PackStackState.Accepted> accepted = PackStackState.accepted();
        List<ModResourceIndex.Artifact> scanned = new ArrayList<>();
        for (PackStackState.Accepted mod : accepted) {
            try {
                scanned.add(new ModResourceIndex.Artifact(mod.modId(), mod.fileName(),
                        Files.readAllBytes(mod.jar())));
            } catch (IOException unreadable) {
                throw new UncheckedIOException("读不出制品字节: " + mod.fileName(), unreadable);
            }
        }
        PackLedger ledger = PackLedger.of(ModResourceIndex.scan(scanned));
        for (PackStackState.Accepted mod : accepted) {
            String id = "unimute/" + mod.modId();
            built.put(id, pack(id, mod));
        }
        List<String> lines = new ArrayList<>();
        lines.add(ledger.summary());
        lines.addAll(ledger.allLines());
        PackStackState.record("pack-stack packs=" + built.size() + " mods=" + built.size()
                + " order=unimute:" + String.join(",", built.keySet()), lines);
        // 摘要的这一节在**挂载那一刻**打，而不是启动参数解析之前：包里有没有东西要等游戏来问才知道，
        // 提前打出来的只能是「我们打算挂几个」——那是意图，不是事实。
        System.out.println(PackStackState.stackLine());
        for (String line : lines) {
            System.out.println(line);
        }
        packs = Map.copyOf(built);
        return packs;
    }

    private static class_3288 pack(String id, PackStackState.Accepted mod) {
        class_3262 resources = openJar(id, mod);
        class_3288.class_7680 supplier = openedId -> resources;
        class_3288.class_7679 info = new class_3288.class_7679(
                class_2561.method_43470("Unimute: " + mod.modId()),
                formatOf(clientResources()),
                class_7699.method_45397());
        return class_3288.method_14456(id, class_2561.method_43470(mod.modId()), true, supplier, info,
                clientResources(), topPosition(), true, class_5352.field_25347);
    }

    private static class_3262 openJar(String id, PackStackState.Accepted mod) {
        try {
            FileSystem zip = FileSystems.newFileSystem(Path.of(mod.jar().toString()), Map.of());
            OPEN_JARS.add(zip);
            return new class_3259(id, zip.getPath("/"), true);
        } catch (IOException unreadable) {
            throw new UncheckedIOException("打不开制品 zip: " + mod.fileName(), unreadable);
        }
    }

    /**
     * 两个枚举常量按**名字**取，不按字段名。
     *
     * <p>字段名（{@code field_16431} 这类）是映射产物的编号，写错了要到运行期才炸；枚举常量的名字由 Java
     * 语言保证，且这两个名字是上游 API 的一部分。用 {@code Enum.valueOf} 取，就没有「猜编号」这一格。
     */
    private static class_3264 clientResources() {
        return Enum.valueOf(class_3264.class, "CLIENT_RESOURCES");
    }

    private static class_3288.class_3289 topPosition() {
        return Enum.valueOf(class_3288.class_3289.class, "TOP");
    }

    /** 运行期读包格式号：这一版游戏自己的数字，不写字面 15，也不按版本分支。 */
    private static int formatOf(class_3264 type) {
        return class_155.method_16673().method_48017(type);
    }
}
