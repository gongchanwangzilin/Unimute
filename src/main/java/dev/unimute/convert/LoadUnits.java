package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.forge.ModsTomlSections;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 制品 → 装载单元的展开：**一个制品里每一份描述符声明都成为一个单元**，一份都不合并、一份都不去重。
 *
 * <h2>这一层做什么，不做什么</h2>
 *
 * <p>做两件事：① 把制品里每一份声明（{@code fabric.mod.json}，以及 {@code META-INF/mods.toml} /
 * {@code META-INF/neoforge.mods.toml} 的每一个 {@code [[mods]]} 节）摊成一个 {@link UmIr.LoadUnit}，
 * 每个单元带自己的来源描述符与节指针、归属加载器、modId/版本/侧别、以及「与别人共享同一份字节」的标记；
 * ② 在两份<b>都被代码实质化</b>的声明给同一个 modId 写了<b>两个不同版本</b>时显式拒绝。
 *
 * <p><b>不做</b>：合、去重、挑一个赢家。同一个 id 的两份声明指向同一批字节时，两个单元都在，
 * 共享关系写在 {@link UmIr.UnitSharing} 上。唯一性由计划期产生（roadmap A3）——装载期去重会把计划期的
 * 错误藏到运行期，而且那层判据一旦判错，症状是运行期少注册一个物品。
 *
 * <h2>为什么版本冲突拒绝、侧别冲突不拒绝</h2>
 *
 * <p>版本是 {@link UmIr.Identity#version()} 这一格的取值：{@code Mod} 级只有一个版本字符串，两份声明说两个
 * 版本时我们无法同时兑现，静默选一份就是替制品做一个它自己都没做的决定 → 显式拒绝，并把两份原文都列出来。
 * 侧别则是<b>逐单元</b>的（{@link UmIr.LoadUnit#side()}），两个单元各带各的侧别，谁也没被丢掉 →
 * 不构成拒绝理由，只在 {@link Plan#notes()} 里留一行。真实语料里这条分界有实例：BadOptimizations 的
 * {@code fabric.mod.json} 写 {@code environment="client"}，同一 jar 的 {@code mods.toml} 不声明侧别
 * （Forge 1.20.1 的缺省＝两侧）。按侧别拒绝会把一件正常制品判死，那是误杀。
 *
 * <p>比较版本时还排除两类节：<b>未被实质化的声明</b>（作者故意放的桩，例如 journeymap 那份
 * {@code journeymap-wrongloader}；桩本身不可装载，拿它去否定真声明是误杀）与<b>版本含占位符</b>的节
 * （{@code ${file.jarVersion}} 的代入发生在转换器的 Mod 级解析里，这里没有可比值）。两类排除都留说明行。
 */
public final class LoadUnits {

    /** 展开结果。失败分支必须被消费：调用方要么拿到单元清单，要么拿到一条带码的拒绝。 */
    public sealed interface Plan {
        List<UmIr.LoadUnit> units();

        List<String> notes();
    }

    /** 展开成功：单元清单 + 说明行（说明行不是拒绝，逐条进启动摘要）。 */
    public record Expanded(List<UmIr.LoadUnit> units, List<String> notes) implements Plan {
        public Expanded {
            units = List.copyOf(units);
            notes = List.copyOf(notes);
        }
    }

    /** 展开失败：同一 modId 的两份实质化声明写了两个不同版本。 */
    public record Refused(LoadRefusal refusal, List<String> notes) implements Plan {
        public Refused {
            notes = List.copyOf(notes);
        }

        @Override
        public List<UmIr.LoadUnit> units() {
            return List.of();
        }
    }

    /** 拒绝记录里的「我们核过哪几份描述符」：与 LoaderClaims 同一句话，两处不各写一份。 */
    private static final String METADATA_SPEC = "fabric.mod.json、META-INF/neoforge.mods.toml 与 "
            + "META-INF/mods.toml 里同一 modId 的版本声明";

    /** Forge 的版本占位符：代入发生在转换器的 Mod 级解析里，本层没有可比值。 */
    private static final String PLACEHOLDER = "${";

    private static final ObjectMapper JSON = new ObjectMapper();

    private LoadUnits() {}

    /**
     * 把一个制品展开成装载单元。
     *
     * @param jar 已打开的制品；只读<b>顶层</b>条目——内嵌 jar 是另一件制品（由 {@code NestedModules} 展开），
     *            把它算进本制品的单元会让「一个制品」与「一批制品」混成一个
     * @return 展开成功给出单元清单，同一 id 两个版本时给出拒绝；两者都带说明行
     * @throws IOException 制品条目读不出来（{@code fabric.mod.json} 不是合法 JSON 走的是拒绝，不是这条）
     */
    public static Plan expand(SourceJar jar) throws IOException {
        List<String> notes = new ArrayList<>();
        List<Declared> declared = new ArrayList<>();
        for (LoaderClaims.Claim claim : LoaderClaims.allClaims(jar)) {
            switch (claim.format()) {
                case FABRIC -> {
                    Optional<Declared> fabric;
                    try {
                        fabric = fabricDeclaration(jar, claim, notes);
                    } catch (IOException malformed) {
                        // 描述符读不成 JSON：这是一条带码的拒绝，不是「这个制品没有声明」。
                        // 与 FabricConverter 同一个码、同一句话，呼叫方先跑到哪一条路都得到同一个结论。
                        notes.add("装载单元：fabric.mod.json 无法解析为 JSON 文档（" + malformed.getMessage()
                                + "），不展开任何单元");
                        return new Refused(refuseUnreadable(jar, malformed), notes);
                    }
                    fabric.ifPresent(declared::add);
                }
                case FORGE, NEOFORGE -> tomlDeclarations(jar, claim, declared, notes);
            }
        }
        Optional<LoadRefusal> conflict = versionConflict(jar, declared);
        if (conflict.isPresent()) {
            return new Refused(conflict.get(), notes);
        }
        notes.addAll(divergences(declared));
        UmIr.UnitSharing sharing = declared.size() > 1 ? UmIr.UnitSharing.SHARED : UmIr.UnitSharing.EXCLUSIVE;
        List<UmIr.LoadUnit> units = new ArrayList<>();
        for (Declared one : declared) {
            units.add(new UmIr.LoadUnit(
                    one.loader(),
                    one.modId(),
                    one.version(),
                    one.side(),
                    one.descriptor(),
                    one.pointer(),
                    one.substantiated(),
                    sharing));
        }
        // 固定排序：与描述符扫描顺序、枚举顺序都无关，同一份输入永远给出同一份清单。
        units.sort(Comparator.comparing(UmIr.LoadUnit::loader)
                .thenComparing(UmIr.LoadUnit::descriptor)
                .thenComparing(UmIr.LoadUnit::pointer));
        if (units.isEmpty()) {
            notes.add("装载单元：制品里没有读到任何可展开的描述符声明（正式判决由转换器那条路给出）");
        }
        return new Expanded(units, notes);
    }

    /**
     * 一份已读到的声明。{@code pointer} 是「这一节在描述符里的位置」：JSON 文档根是 {@code /}，
     * toml 的第 n 个 {@code [[mods]]} 节是 {@code /mods/n}。
     */
    private record Declared(
            String loader,
            String modId,
            String version,
            UmIr.Side side,
            String descriptor,
            String pointer,
            boolean substantiated) {

        String id() {
            return descriptor + "#" + pointer;
        }
    }

    /**
     * {@code fabric.mod.json} 是<b>一份</b>文档，所以它只展开出一个单元——不论它里面写了几个入口点。
     * 入口点是同一份声明的内部结构，不是「另一个可独立装载的单元」。
     */
    private static Optional<Declared> fabricDeclaration(
            SourceJar jar, LoaderClaims.Claim claim, List<String> notes) throws IOException {
        JsonNode root = JSON.readTree(new String(jar.requireEntry(claim.descriptor()), StandardCharsets.UTF_8));
        String modId = root.path("id").asText("");
        String version = root.path("version").asText("");
        if (modId.isBlank() || version.isBlank()) {
            // 「这一份声明没写 id/版本」与「我们没读出来」不是一回事：这里是前者，取值就是空。
            // 不产单元，因为一个无名单元没法被任何下游使用；FabricConverter 会对同一份描述符给出正式拒绝。
            notes.add("装载单元：" + claim.descriptor() + " 缺 " + (modId.isBlank() ? "id" : "version")
                    + "，这一份声明无法成为一个单元");
            return Optional.empty();
        }
        return Optional.of(new Declared(
                claim.format().name(),
                modId,
                version,
                fabricSide(root.path("environment").asText("*"), claim.descriptor(), notes),
                claim.descriptor(),
                "/",
                claim.substantiated()));
    }

    /** Fabric 的 {@code environment}：{@code "*"} 两侧、{@code client}/{@code server} 单侧；其余取值我们不解释。 */
    private static UmIr.Side fabricSide(String environment, String descriptor, List<String> notes) {
        if ("*".equals(environment)) {
            return UmIr.Side.BOTH;
        }
        if ("client".equals(environment)) {
            return UmIr.Side.CLIENT;
        }
        if ("server".equals(environment)) {
            return UmIr.Side.SERVER;
        }
        // 上游只有三个取值；别的取值没人定义过语义，按两侧记并说明——不猜成单侧，
        // 猜窄了是漏载，猜宽了是多载，两种都不能当成「没声明」静默处理。
        notes.add("装载单元：" + descriptor + " 的 environment=\"" + environment
                + "\" 不是 \"*\" / \"client\" / \"server\"，侧别按两侧记录（该描述符的正式判决由转换器给出）");
        return UmIr.Side.BOTH;
    }

    /**
     * 一份 toml 描述符可以声明<b>多个模组</b>（{@code [[mods]]} 多节，实测 embeddium 同时声明
     * {@code embeddium} 与 {@code rubidium}），所以它展开出的是「每节一个单元」，不是「每份一个」。
     */
    private static void tomlDeclarations(
            SourceJar jar, LoaderClaims.Claim claim, List<Declared> into, List<String> notes) {
        String toml = new String(jar.requireEntry(claim.descriptor()), StandardCharsets.UTF_8);
        ModsTomlSections.Result result = ModsTomlSections.of(toml, claim.descriptor());
        notes.addAll(result.notes());
        for (ModsTomlSections.Section section : result.sections()) {
            into.add(new Declared(
                    claim.format().name(),
                    section.modId(),
                    section.version(),
                    section.side(),
                    claim.descriptor(),
                    "/mods/" + section.index(),
                    claim.substantiated()));
        }
    }

    /**
     * 同一 modId 的两份<b>实质化</b>声明写了两个不同版本 → 拒绝。
     *
     * <p>排除两类节，两类都留说明行（见 {@link #divergences(List)}）：未实质化的桩与含占位符的版本。
     */
    private static Optional<LoadRefusal> versionConflict(SourceJar jar, List<Declared> declared) {
        Map<String, List<Declared>> byModId = new LinkedHashMap<>();
        for (Declared one : declared) {
            if (!one.substantiated() || one.version().contains(PLACEHOLDER)) {
                continue;
            }
            byModId.computeIfAbsent(one.modId(), unused -> new ArrayList<>()).add(one);
        }
        for (Map.Entry<String, List<Declared>> group : byModId.entrySet()) {
            Set<String> versions = new TreeSet<>();
            for (Declared one : group.getValue()) {
                versions.add(one.version());
            }
            if (versions.size() < 2) {
                continue;
            }
            List<String> locations = new ArrayList<>();
            for (Declared one : group.getValue()) {
                locations.add(one.id() + " version=\"" + one.version() + "\"");
            }
            String detail = "制品 " + jar.fileName() + " 给模组 id \"" + group.getKey() + "\" 写了 "
                    + versions.size() + " 个不同的版本：" + String.join(" 与 ", locations)
                    + "。同一个 id 只能有一个版本，而两份声明都被制品自己的代码实质化了——"
                    + "这是制品前后不一致，不是两份不同的模组。按既定口径显式拒绝：不静默选一份，"
                    + "也不把两份合成一个不存在的版本号";
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.MOD_ID_DECLARED_TWICE,
                    jar.fileName(),
                    "CLS-006",
                    detail,
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, List.copyOf(locations)))));
        }
        return Optional.empty();
    }

    /**
     * 不构成拒绝、但必须说出来的不一致——两条都是「我们没拿它做判决，原因写清楚」。
     *
     * <p>为什么不留成静默：{@code 装载单元} 这一层下游要拿这些数去排装载顺序（A5）与产唯一性（A3），
     * 「这一份没参与比较」与「这一份比过了、一致」在下游是两个完全不同的前提。
     */
    private static List<String> divergences(List<Declared> declared) {
        List<String> notes = new ArrayList<>();
        Map<String, List<Declared>> byModId = new LinkedHashMap<>();
        for (Declared one : declared) {
            byModId.computeIfAbsent(one.modId(), unused -> new ArrayList<>()).add(one);
        }
        for (Map.Entry<String, List<Declared>> group : byModId.entrySet()) {
            if (group.getValue().size() < 2) {
                continue;
            }
            Set<UmIr.Side> sides = new TreeSet<>();
            StringBuilder where = new StringBuilder();
            for (Declared one : group.getValue()) {
                sides.add(one.side());
                where.append(where.isEmpty() ? "" : " ").append(one.id()).append('=').append(one.side());
            }
            if (sides.size() > 1) {
                notes.add("装载单元：modId=" + group.getKey() + " 的声明侧别不同（" + where
                        + "），各单元保留自己的侧别，不在此处选一个");
            }
            for (Declared one : group.getValue()) {
                if (one.version().contains(PLACEHOLDER)) {
                    notes.add("装载单元：modId=" + group.getKey() + " 的 " + one.id() + " 版本含占位符 \""
                            + one.version() + "\"，代入在转换器的 Mod 级解析里，本层跳过版本一致性比较");
                }
                if (!one.substantiated()) {
                    notes.add("装载单元：modId=" + group.getKey() + " 的 " + one.id()
                            + " 未被制品代码实质化（桩形态），不参与版本一致性比较，单元仍然展开");
                }
            }
        }
        return notes;
    }

    /** {@code fabric.mod.json} 读不成 JSON：与 {@code FabricConverter} 同一个码、同一句话。 */
    private static LoadRefusal refuseUnreadable(SourceJar jar, IOException malformed) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.MOD_METADATA_UNREADABLE,
                jar.fileName(),
                "CLS-006",
                "fabric.mod.json 无法解析为 JSON 文档: " + malformed.getMessage(),
                new Attribution.SingleModArtifact(
                        jar.fileName(), METADATA_SPEC, List.of(LoaderClaims.FABRIC_DESCRIPTOR + " (JSON 语法)"))));
    }
}
