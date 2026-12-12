package dev.unimute.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 成员命名空间（P5）：**默认一个名字都不改**，只在两个单元往同一个 owner 的同一个新成员上撞时，
 * 按确定性规则改「排序靠后那一方」自己声明的那个成员。
 *
 * <h2>为什么默认不改名</h2>
 *
 * <p>全面改名会打断所有按名字的反射/序列化/数据包引用，收益为零、代价不可控。所以本类的正常结局是
 * {@link Decision#renames()} 为空——45 件真实语料跑完必须如此（主验收），有改名才说明真撞上了。
 *
 * <h2>谁被改，跨运行必须一样</h2>
 *
 * <p>排名（{@link MemberAddition#rank()}）只在本轮有意义；玩家装卸一件模组就会变。所以「这一格改谁」
 * 落盘在 {@code config/unimute/member-namespace.json}，键是
 * {@code "MEMBER_NAMESPACE_CONFLICT|<slot>|<规则指纹>|<两侧身份>"} 的 sha256 前 16 位。命中就沿用，
 * 摘要留一行 {@code MEMBER_NAMESPACE_REUSED}——不沿用会让人以为这次又算了一遍。
 *
 * <p><b>为什么单独一个文件</b>：{@code conflict-choices.json} 的不变式是「每一条都是玩家选过的」，而改名是
 * 我们自己的默认裁定，混进去会让「沿用上次选择」被读成玩家选过。
 *
 * <p><b>指纹算法与 {@code host/arbitration/ArbitrationChoices#fingerprintOf} 同形</b>（kind|subject|规则|重叠|身份排序），
 * 哈希都取 sha256 前 16 位；差别只有 kind 名不进它的枚举——那枚举进的是会问玩家的冲突，P5 的裁定不问玩家。
 *
 * <h2>存盘只增不删</h2>
 *
 * <p>旧键不因为「这一格本次没有冲突」被删掉：键是指纹（kind|槽位|规则|两侧身份），不同批次、不同格子的裁定
 * 互不相交。曾经按「本次没撞上就删」整理，结果是 45 件单跑共用一份 store 时每件都把上一件的裁定删掉
 * （末次只剩空表），跨运行稳定随之失效。留着无效键的代价是文件变长，删掉的代价是跨运行稳定。
 */
public final class MemberNamespacePlan {

    /** 存盘文件版本。读不认识的版本按「没有记录」处理并留一行，不猜。 */
    public static final int VERSION = 1;

    /** 存盘位置（相对游戏目录）：与 A4 的 {@code conflict-choices.json} 同目录，文件名不同。 */
    public static final String STORE_RELATIVE = "config/unimute/member-namespace.json";

    /** 指纹前缀里的 kind 名：与 A4 的 {@code INJECTION_LANDING_CONFLICT} 并列，但属于另一类裁定。 */
    public static final String KIND = "MEMBER_NAMESPACE_CONFLICT";

    private static final ObjectMapper JSON = new ObjectMapper();

    private MemberNamespacePlan() {}

    /**
     * 计划期裁定结果。
     *
     * @param renames  要改的成员 → 新名（空 = 默认没改任何名字）
     * @param ledger   逐条台账（排序固定，可直接进启动摘要）
     * @param risks    风险/缺口行（不拒：渲染三查与不可改名项走这里）
     * @param store    本次写入的存盘路径；没有要写的就为空
     */
    public record Decision(
            Map<MemberKey, String> renames, List<String> ledger, List<String> risks, Optional<Path> store) {

        public Decision {
            Map<MemberKey, String> copy = new TreeMap<>(java.util.Comparator.comparing(MemberKey::slot));
            copy.putAll(renames);
            renames = Map.copyOf(copy);
            ledger = List.copyOf(ledger);
            risks = List.copyOf(risks);
            store = store == null ? Optional.empty() : store;
        }

        /** 改名条数：主验收读它（必须为 0）。 */
        public int renamed() {
            return renames.size();
        }

        public static Decision none(List<String> risks) {
            return new Decision(Map.of(), List.of(), risks, Optional.empty());
        }
    }

    /**
     * 对**整批**单元裁定（跨制品：冲突两侧常在不同制品里）。
     *
     * @param rulesFingerprint 规则集指纹（进决策指纹，规则改了就该重算而不是沿用旧裁定）
     * @param additions        全部新增成员事实；同一 key 有多条即候选冲突
     * @param gameDir          游戏目录（存盘根）；为 {@code null} 表示不落盘
     */
    /**
     * 一条渲染档风险：哪个落点、涉及哪几个单元、三查各自「我们看不到什么」。
     *
     * <p><b>它是第三栏，不是缺口</b>：不进 {@code gaps=} 计数、不进 {@code DEBT} 汇总、不改变任何判决。
     * 渲染档只说「我们的证据只能到静态」，把它算成缺口会让 sodium/iris 这类制品永远不可能通过；
     * 而它也确实不是「我们没做到」——静态判据已经是这一层能拿到的全部证据。
     */
    public record RenderRisk(MemberKey key, List<String> units, List<String> queries) {
        public RenderRisk {
            units = List.copyOf(units);
            queries = List.copyOf(queries);
        }
    }

    /**
     * 渲染档风险行：只对「渲染包里的 owner 且真的有多方争用」的落点产行。
     *
     * <p>单独成方法而不是塞进 {@link Decision}：它与改名/拒绝是两条轴，混进同一个 record 迟早有人拿它去
     * 影响判决（那一格的口径见类注释与 {@code docs/known-gaps.md}）。
     */
    public static List<RenderRisk> renderRisks(List<MemberAddition> additions) {
        Map<MemberKey, List<MemberAddition>> byKey = group(additions);
        List<RenderRisk> risks = new ArrayList<>();
        byKey.forEach((key, same) -> {
            if (!RenderTier.isRenderClassName(key.owner()) || same.size() < 2) {
                return;
            }
            List<String> units = new ArrayList<>();
            for (MemberAddition addition : same) {
                units.add(addition.unitId());
            }
            java.util.Collections.sort(units);
            risks.add(new RenderRisk(key, units, RenderTier.falseNegatives()));
        });
        risks.sort(java.util.Comparator.comparing(risk -> risk.key().slot()));
        return List.copyOf(risks);
    }

    /**
     * 一条渲染风险行：<b>带既有码</b>，三查各对一枚（线程亲和 / 初始化时序 / hook 顺序），归属 {@code LOADER_DEBT}。
     *
     * <p>这里的码不是新造的：{@code RenderTier#classify} 产的就是这三枚，本方法只是把同一个落点的三查
     * 摊成三行，让摘要与 JSON 有稳定的行结构。**它仍然不改 {@code gaps} 的数值来源**——印刷面只展示。
     */
    public record RenderRiskLine(String code, String text) {}

    /** 把每个渲染风险摊成三行（顺序固定：线程亲和 → 初始化时序 → hook 顺序），每行带对应码。 */
    public static List<RenderRiskLine> renderRiskLines(List<MemberAddition> additions) {
        List<String> queries = RenderTier.falseNegatives();
        List<String> codes = List.of(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN,
                PlanCodes.RENDER_INIT_ORDER_UNPROVEN,
                PlanCodes.RENDER_HOOK_ORDER_UNDECIDED);
        List<RenderRiskLine> lines = new ArrayList<>();
        for (RenderRisk risk : renderRisks(additions)) {
            for (int i = 0; i < queries.size(); i++) {
                lines.add(new RenderRiskLine(codes.get(i),
                        "render=1 owner=" + risk.key().owner() + " member=" + risk.key().name()
                                + risk.key().descriptor() + " units=" + risk.units() + " —— " + queries.get(i)));
            }
        }
        return List.copyOf(lines);
    }

    public static Decision decide(String rulesFingerprint, List<MemberAddition> additions, Path gameDir) {
        if (rulesFingerprint == null || rulesFingerprint.isBlank()) {
            throw new IllegalArgumentException("rulesFingerprint 不得为空：规则变了却沿用旧裁定是错的");
        }
        Map<MemberKey, List<MemberAddition>> byKey = group(additions);
        List<String> risks = new ArrayList<>();
        List<String> ledger = new ArrayList<>();
        Map<MemberKey, String> renames = new TreeMap<>(java.util.Comparator.comparing(MemberKey::slot));
        Map<String, StoredDecision> stored = read(gameDir, risks);
        // 存盘**只增不删**：键是指纹（kind|槽位|规则|两侧身份），不同制品集合、不同冲突格的裁定互不相交。
        // 曾经按「这一格本次没撞上就删掉」整理，结果是 45 件单跑共用一份 store 时，后一件把前 44 件的裁定
        // 一起删了（末次只剩空表），跨运行复用随之失效。留着别人的键不会让本次裁定错，删掉会。
        Map<String, StoredDecision> keep = new LinkedHashMap<>(stored);
        for (Map.Entry<MemberKey, List<MemberAddition>> entry : byKey.entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            decideSlot(entry.getKey(), entry.getValue(), rulesFingerprint, stored, keep, renames, ledger, risks);
        }
        if (!stored.isEmpty()) {
            ledger.add("MEMBER_NAMESPACE_STORE_RETAINED entries=" + stored.size()
                    + " —— 存盘只增不删（旧键按指纹互不相交，删掉会把别的批次/别的格子的裁定一起删了）");
        }
        Optional<Path> written = write(gameDir, keep.values(), risks);
        return new Decision(renames, ledger, risks, written);
    }

    /** 一个 key 上的裁定：keeper 保留原名，其余每个人改名（N>2 时也只留一个原名，否则仍然是两份声明）。 */
    private static void decideSlot(
            MemberKey key,
            List<MemberAddition> participants,
            String rulesFingerprint,
            Map<String, StoredDecision> stored,
            Map<String, StoredDecision> keep,
            Map<MemberKey, String> renames,
            List<String> ledger,
            List<String> risks) {
        List<MemberAddition> sorted = new ArrayList<>(participants);
        sorted.sort(java.util.Comparator.comparingInt(MemberAddition::rank).thenComparing(MemberAddition::unitId));
        // 改名的粒度是**单元**，不是事实条数：同一个单元自己声明两次（同一混合类在多份配置里、同一成员被两条
        // 声明各收一次）不是冲突，把它当冲突会得到 `from=krypton to=krypton$field_11651`——两侧同一个单元。
        List<MemberAddition> units = new ArrayList<>();
        Set<String> seenUnits = new TreeSet<>();
        for (MemberAddition each : sorted) {
            if (seenUnits.add(each.unitId())) {
                units.add(each);
            }
        }
        if (units.size() < 2) {
            return;
        }
        Set<String> identities = new TreeSet<>();
        for (MemberAddition each : units) {
            identities.add(each.identity());
        }
        String fingerprint = fingerprintOf(key.slot(), rulesFingerprint, identities);
        MemberAddition keeper = units.get(0);
        Optional<StoredDecision> remembered = Optional.ofNullable(stored.get(fingerprint));
        if (remembered.isPresent()) {
            String chosen = remembered.get().chosen();
            Optional<MemberAddition> earlier = units.stream()
                    .filter(each -> each.unitId().equals(chosen))
                    .findFirst();
            if (earlier.isPresent()) {
                keeper = earlier.get();
                ledger.add("MEMBER_NAMESPACE_REUSED fingerprint=" + fingerprint + " owner=" + key.owner()
                        + " member=" + key.name() + key.descriptor() + " to=" + remembered.get().renamedTo());
            }
        }
        Set<String> taken = new TreeSet<>();
        for (MemberKey each : renames.keySet()) {
            if (each.owner().equals(key.owner())) {
                taken.add(renames.get(each));
            }
        }
        for (MemberAddition each : units) {
            if (each == keeper) {
                continue;
            }
            if (!each.renamable()) {
                risks.add(PlanCodes.MEMBER_NAMESPACE_UNRESOLVABLE + " owner=" + key.owner()
                        + " member=" + key.name() + key.descriptor() + " unit=" + each.unitId()
                        + " source=" + each.sourceRef() + " —— 这一条命中「不许改名」的四类，P5 不解，交给落点裁定");
                continue;
            }
            if (namespaced(key.name())) {
                // 原名里已经带 `$`：要么是上一次改名的产物，要么是模组自己的命名空间。再套一层前缀不会让它更
                // 唯一，只会改坏字节（`lithium$foo` → `unimute$lithium$18d82641$foo` 就是这么叠出来的）。
                risks.add(PlanCodes.MEMBER_NAMESPACE_UNRESOLVABLE + " owner=" + key.owner()
                        + " member=" + key.name() + key.descriptor() + " unit=" + each.unitId()
                        + " source=" + each.sourceRef() + " —— 原名已带 `$` 命名空间前缀，P5 不再套一层，交给落点裁定");
                continue;
            }
            String renamed = escape(each.unitId(), key.name(), taken);
            taken.add(renamed);
            renames.put(key, renamed);
            ledger.add("MEMBER_RENAMED owner=" + key.owner() + " member=" + key.name() + key.descriptor()
                    + " from=" + each.unitId() + " to=" + renamed + " keep=" + keeper.unitId()
                    + " keep-rank=" + keeper.rank() + " drop-rank=" + each.rank()
                    + " fingerprint=" + fingerprint);
            // `chosen` 记的是**保留原名的那一方**：沿用时要靠它选回同一个 keeper，记反了就会换个方向改。
            keep.put(fingerprint, new StoredDecision(fingerprint, KIND, key.slot(), keeper.unitId(), renamed));
        }
        if (!keep.containsKey(fingerprint)) {
            // 没有要改的一方（例如唯一可改的那一侧恰好是 keeper）：记录 keeper，防止下次排名变化时改错人。
            keep.put(fingerprint, new StoredDecision(fingerprint, KIND, key.slot(), keeper.unitId(), ""));
        }
    }

    /**
     * 名字里已经带 {@code $}：可能是上一次改名的产物，也可能是模组自己的命名空间。
     *
     * <p>两种情况都不许再套前缀：叠出来的名字不会更唯一，只会把字节逐层改坏。这一类由裁定记
     * {@link PlanCodes#MEMBER_NAMESPACE_UNRESOLVABLE} 交出去，不静默。
     */
    static boolean namespaced(String name) {
        return name != null && name.indexOf('$') >= 0;
    }

    /**
     * 新名字：{@code <前缀>$<原名>}，前缀取单元标识的 ASCII 化形态。
     *
     * <p>为什么是 {@code $}：它在 JVM 的 {@code UnqualifiedName} 里合法（只有 {@code . ; [ /} 被禁），
     * 且生态里已有 {@code $} 命名的习惯。{@code unimute$} 是我们的保留前缀，撞上就再加一层，不许模组伪装成我们。
     */
    static String escape(String unitId, String name, Set<String> taken) {
        String prefix = sanitize(unitId);
        if (prefix.equals("unimute") || prefix.startsWith("unimute$")) {
            prefix = "unimute$" + prefix;
        }
        String candidate = prefix + "$" + name;
        if (taken.contains(candidate)) {
            candidate = "unimute$" + prefix + "$" + name;
        }
        if (taken.contains(candidate)) {
            candidate = "unimute$" + prefix + "$" + UnitCode.digest(name.getBytes(StandardCharsets.UTF_8)).substring(0, 8) + "$" + name;
        }
        return candidate;
    }

    /** 单元标识 → JVM 合法的成员名前缀：只留 {@code [a-z0-9_]}，其余变下划线；空则退回 {@code unit}。 */
    static String sanitize(String unitId) {
        StringBuilder cleaned = new StringBuilder();
        for (char each : unitId.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            cleaned.append(Character.isLetterOrDigit(each) && each < 128 || each == '_' ? each : '_');
        }
        String text = cleaned.toString();
        if (text.isEmpty()) {
            return "unit";
        }
        return text;
    }

    /** 决策指纹：与 A4 的 {@code ArbitrationChoices#fingerprintOf} 同形（kind|subject|规则|重叠|身份排序）。 */
    public static String fingerprintOf(String subject, String rulesFingerprint, Set<String> identities) {
        StringBuilder canonical = new StringBuilder()
                .append(KIND).append('|').append(subject).append('|').append(rulesFingerprint).append('|').append('|');
        new TreeSet<>(identities).forEach(identity -> canonical.append(identity).append(','));
        return UnitCode.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static Map<MemberKey, List<MemberAddition>> group(List<MemberAddition> additions) {
        Map<MemberKey, List<MemberAddition>> byKey = new TreeMap<>(
                java.util.Comparator.comparing(MemberKey::slot));
        for (MemberAddition each : additions) {
            byKey.computeIfAbsent(each.key(), unused -> new ArrayList<>()).add(each);
        }
        return byKey;
    }

    /** 一条落盘记录。{@code renamedTo} 为空串表示「这一格只记了 keeper，本次没改名」。 */
    record StoredDecision(String fingerprint, String kind, String subject, String chosen, String renamedTo) {}

    /**
     * 一条要进启动摘要的风险行：存盘读/写出问题时统一从这个汇里出。
     *
     * <p>它是本类唯一的失败汇（SC008 只许一个名字）：存盘坏掉是我们的缺陷，必须让读摘要的人看见，
     * 不许静默当成「没有记录」。
     */
    private static void reportDefect(List<String> risks, String line) {
        risks.add(line);
    }

    private static Map<String, StoredDecision> read(Path gameDir, List<String> risks) {
        Map<String, StoredDecision> stored = new TreeMap<>();
        Path file = gameDir == null ? null : gameDir.resolve(STORE_RELATIVE);
        if (file != null && Files.isRegularFile(file)) {
            readInto(file, stored, risks);
        }
        return stored;
    }

    private static void readInto(Path file, Map<String, StoredDecision> stored, List<String> risks) {
        try {
            var root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
            int version = root.path("version").asInt(-1);
            if (version != VERSION) {
                reportDefect(risks, "MEMBER_NAMESPACE_STORE_VERSION_UNKNOWN path=" + file + " version=" + version
                        + " —— 只认版本 " + VERSION + "，本次按「没有记录」处理，改完覆盖写回");
                return;
            }
            for (var node : root.path("entries")) {
                String fingerprint = node.path("fingerprint").asText("");
                if (fingerprint.isBlank()) {
                    continue;
                }
                stored.put(fingerprint, new StoredDecision(
                        fingerprint,
                        node.path("kind").asText(KIND),
                        node.path("subject").asText(""),
                        node.path("chosen").asText(""),
                        node.path("renamedTo").asText("")));
            }
        } catch (IOException | RuntimeException unreadable) {
            // 读不出来不是「没有记录」：留一行，让人知道这次不是干净起步。裁定仍按确定性规则重算。
            reportDefect(risks, "MEMBER_NAMESPACE_STORE_UNREADABLE path=" + file + " —— " + unreadable
                    + "；本次按「没有记录」重新裁定，改完覆盖写回");
        }
    }

    private static Optional<Path> write(Path gameDir, Iterable<StoredDecision> entries, List<String> risks) {
        Optional<Path> written = Optional.empty();
        if (gameDir == null) {
            reportDefect(risks, "MEMBER_NAMESPACE_STORE_SKIPPED —— 本次没有游戏目录，改名裁定不落盘"
                    + "（下次启动按当时的排名重新裁定，可能改另一个人）");
            return written;
        }
        Path file = gameDir.resolve(STORE_RELATIVE);
        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        ArrayNode array = root.putArray("entries");
        List<StoredDecision> sorted = new ArrayList<>();
        entries.forEach(sorted::add);
        sorted.sort(java.util.Comparator.comparing(StoredDecision::fingerprint));
        for (StoredDecision each : sorted) {
            ObjectNode node = array.addObject();
            node.put("fingerprint", each.fingerprint());
            node.put("kind", each.kind());
            node.put("subject", each.subject());
            node.put("chosen", each.chosen());
            node.put("renamedTo", each.renamedTo() == null ? "" : each.renamedTo());
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n",
                    StandardCharsets.UTF_8);
            written = Optional.of(file);
        } catch (IOException unwritable) {
            // 写不下去不能当没事：下次启动会重新裁定（结果可能不同），必须让人知道。
            reportDefect(risks, "MEMBER_NAMESPACE_STORE_UNWRITABLE path=" + file + " —— " + unwritable
                    + "；本次裁定只在这一次生效，下次启动可能改另一个人");
        }
        return written;
    }

    /** 把不参与改名的两类（构造器与类初始化器）挡在事实收集这一步之外，供收集方共用。 */
    public static boolean constructorOrInitializer(String name) {
        return "<init>".equals(name) || "<clinit>".equals(name);
    }

}
