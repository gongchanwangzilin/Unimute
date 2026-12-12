package dev.unimute.plan;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 计划期唯一性：**一个制品展开出的 N 个单元里，同一份字节只留一份、同一个注册项 id 只能有一个主人**。
 *
 * <h2>这一层产出唯一性，装载期不开去重闸门</h2>
 *
 * <p>用户 2026-12-11 的口径是「唯一性由计划期产生」。所以重复是在这里被判掉/合并掉的，装载期不该再看见第二份；
 * 装载期若真看见了，按既定口径那是计划期缺陷（{@code LOADER_DEFECT}），不是「该去重」。
 *
 * <h2>两档，各自一条判据</h2>
 *
 * <ol>
 *   <li><b>字节相同</b>：按类条目的内容 sha256 归一。同摘要的类只留一个主人（单元标识字典序最小的那个），
 *       台账逐条写「与哪一份同字节」——同一份字节被两份声明指向时，两个单元都在，只是字节只算一份。</li>
 *   <li><b>注册 id 相同</b>：同一个 {@code registryKey#namespace:path} 被两个单元同时声称 → 计划期没有产出唯一性，
 *       按 {@link Refusals#PLAN_REGISTRATION_ID_TWICE} 显式拒绝（{@code LOADER_DEFECT}）。不同 id 并存不是问题，
 *       逐条写进台账即可。</li>
 * </ol>
 *
 * <p>注入落点等价那一档**不在这里**：它要读注入方法的指令序列，与注入层共用归一化判据，
 * 由注入侧那条线（A4）产出；本类不猜它，也不替它下结论。
 *
 * <h2>确定性</h2>
 *
 * <p>主人按单元标识字典序取，台账按槽键排序：同一份输入换一个列表顺序，产出的台账逐字节相同。
 */
public final class PlanUniqueness {

    /** 计划期唯一性的结论。失败分支必须被消费：要么拿到存活集合，要么拿到一条带码的拒绝。 */
    public sealed interface Outcome {
        List<String> ledger();
    }

    /**
     * 唯一性成立：{@code owners} 是「一份字节一个主人」之后的清单，{@code idOwners} 是「一个注册项 id 一个主人」。
     *
     * @param owners   字节层面的主人：单元标识 → 它独有的类清单（同字节的其余单元不在其中）
     * @param idOwners 注册项槽键 → 拥有它的单元标识
     * @param ledger   逐条台账（排序固定）
     */
    public record Applied(Map<String, List<String>> owners, Map<String, String> idOwners, List<String> ledger)
            implements Outcome {
        public Applied {
            Map<String, List<String>> ownerCopy = new LinkedHashMap<>();
            owners.forEach((unit, classes) -> ownerCopy.put(unit, List.copyOf(classes)));
            owners = Map.copyOf(ownerCopy);
            idOwners = Map.copyOf(idOwners);
            ledger = List.copyOf(ledger);
        }

        /** 存活单元（字节层面的主人），按单元标识排序。 */
        public List<String> survivors() {
            return List.copyOf(new TreeSet<>(owners.keySet()));
        }
    }

    /** 唯一性不成立：同一个注册项 id 有两份声明都存活，计划期没把它合成一份。 */
    public record Refused(LoadRefusal refusal, List<String> ledger) implements Outcome {
        public Refused {
            ledger = List.copyOf(ledger);
        }
    }

    /** 台账行首：字节相同。下游按行首聚合，改一次就是一次破坏性变更。 */
    public static final String LEDGER_SAME_BYTES = "SAME_BYTES";

    /** 台账行首：注册项 id 归属。 */
    public static final String LEDGER_REGISTRATION = "REGISTRATION";

    /** 台账行首：这一份声明没有点名任何类，因此没有可比的代码事实（不是「比过了、相同」）。 */
    public static final String LEDGER_NO_UNIT_CODE = "NO_UNIT_CODE";

    private PlanUniqueness() {}

    /**
     * 对**一个制品**展开出的单元做计划期唯一性。
     *
     * @param artifact 制品文件名（只用于拒绝记录里的主语）
     * @param units    该制品展开出的单元及其代码事实
     * @param facts    该制品各单元声称的注册事实（可以为空：没声明注册的制品不因此被拒）
     */
    public static Outcome apply(String artifact, List<UnitCode> units, List<RegistrationFact> facts) {
        List<String> ledger = new ArrayList<>();
        Map<String, List<String>> owners = byteOwners(units, ledger);
        Map<String, List<RegistrationFact>> bySlot = bySlot(facts);
        Optional<LoadRefusal> twice = idDeclaredTwice(artifact, bySlot);
        if (twice.isPresent()) {
            return new Refused(twice.get(), ledger);
        }
        Map<String, String> idOwners = new TreeMap<>();
        for (Map.Entry<String, List<RegistrationFact>> entry : bySlot.entrySet()) {
            RegistrationFact only = entry.getValue().get(0);
            idOwners.put(entry.getKey(), only.unitId());
            ledger.add(LEDGER_REGISTRATION + " id=" + only.identifier()
                    + " registry=" + only.registryKey()
                    + " owner=" + only.unitId()
                    + " source=" + only.sourceRef());
        }
        return new Applied(owners, idOwners, ledger);
    }

    /**
     * 字节层面归一：同一个类摘要只留一个主人，主人取单元标识字典序最小的那个。
     *
     * <p>台账两句：逐类一句（{@code class=… owner=… as=…}）说明这一份字节归谁，逐单元一句
     * （{@code unit=… as=… classes=…}）说明「这个单元的整份代码与谁同字节」——只给类级的那一句，
     * 读的人还得自己做加法才知道是同一整份。
     */
    private static Map<String, List<String>> byteOwners(List<UnitCode> units, List<String> ledger) {
        Map<String, List<String>> owners = new TreeMap<>();
        Map<String, String> ownerOfClass = new TreeMap<>();
        Map<String, String> ownerOfWhole = new TreeMap<>();
        for (UnitCode unit : sorted(units)) {
            List<String> own = new ArrayList<>();
            if (unit.classes().isEmpty()) {
                // 这一份声明一个类都没点名：**没有可比的代码事实**。不许拿「空集合的摘要」去和别人比——
                // 那样两份都没点名类的声明会必然相等，台账就会写出一句从没比较过的「同字节」。
                ledger.add(LEDGER_NO_UNIT_CODE + " unit=" + unit.unitId()
                        + " reason=该声明没有点名任何类，本单元没有可比的代码事实，不参与归一");
                owners.put(unit.unitId(), own);
                continue;
            }
            String whole = unit.wholeCodeDigest();
            String sameUnit = ownerOfWhole.get(whole);
            for (String className : unit.classes()) {
                String digest = unit.classDigests().get(className);
                String owner = ownerOfClass.get(digest);
                if (owner == null) {
                    ownerOfClass.put(digest, unit.unitId());
                    own.add(className);
                    continue;
                }
                ledger.add(LEDGER_SAME_BYTES + " class=" + className + " owner=" + owner
                        + " as=" + unit.unitId() + " digest=" + digest);
            }
            if (sameUnit != null) {
                ledger.add(LEDGER_SAME_BYTES + " unit=" + unit.unitId() + " as=" + sameUnit
                        + " classes=" + unit.classes().size());
            } else {
                ownerOfWhole.put(whole, unit.unitId());
                owners.put(unit.unitId(), own);
            }
        }
        return owners;
    }

    private static List<UnitCode> sorted(List<UnitCode> units) {
        List<UnitCode> copy = new ArrayList<>(units);
        copy.sort(java.util.Comparator.comparing(UnitCode::unitId));
        return copy;
    }

    private static Map<String, List<RegistrationFact>> bySlot(List<RegistrationFact> facts) {
        Map<String, List<RegistrationFact>> bySlot = new TreeMap<>();
        for (RegistrationFact fact : facts) {
            bySlot.computeIfAbsent(fact.slot(), unused -> new ArrayList<>()).add(fact);
        }
        for (Map.Entry<String, List<RegistrationFact>> entry : bySlot.entrySet()) {
            List<RegistrationFact> sorted = new ArrayList<>(entry.getValue());
            sorted.sort(java.util.Comparator.comparing(RegistrationFact::unitId)
                    .thenComparing(RegistrationFact::sourceRef));
            entry.setValue(sorted);
        }
        return bySlot;
    }

    /**
     * 同一个注册项 id 被两个单元同时声称 → 计划期缺陷。
     *
     * <p>判据看的是**不同的单元**：同一个单元在两条路径上声明同一个 id 是制品自身重复声明，那条由注册落地
     * 那一层的 {@code REGISTRY_IDENTIFIER_REDECLARED} 负责；这里只回答「计划期有没有把两份声明合成一份」。
     */
    private static Optional<LoadRefusal> idDeclaredTwice(
            String artifact, Map<String, List<RegistrationFact>> bySlot) {
        for (Map.Entry<String, List<RegistrationFact>> entry : bySlot.entrySet()) {
            Set<String> units = new TreeSet<>();
            for (RegistrationFact fact : entry.getValue()) {
                units.add(fact.unitId());
            }
            if (units.size() < 2) {
                continue;
            }
            List<String> where = new ArrayList<>();
            for (RegistrationFact fact : entry.getValue()) {
                where.add(fact.unitId() + "(source=" + fact.sourceRef() + ")");
            }
            // 证据里必须点名那个 id 与它属于哪张注册表：只说「有个 id 撞了」，读的人还得自己去找是哪一格。
            RegistrationFact first = entry.getValue().get(0);
            String detail = "制品 " + artifact + " 展开出的装载单元里，同一个注册项 id 被 " + units.size()
                    + " 个单元同时声称：" + String.join(" 与 ", where)
                    + "；该注册项为 " + first.identifier() + "（注册表 " + first.registryKey() + "）"
                    + "。计划期的唯一性没有把它合成一份——这是加载器计划阶段的缺陷，不是模组写错；"
                    + "按既定口径显式拒绝，装载期不做去重";
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.PLAN_REGISTRATION_ID_TWICE,
                    artifact,
                    "CLS-004",
                    detail,
                    new Attribution.LoaderInternal("plan/PlanUniqueness", "一个注册项 id 在计划期只允许一个主人", true))));
        }
        return Optional.empty();
    }
}
