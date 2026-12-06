package dev.unimute.preflight.version;

import dev.unimute.failure.CodeLabels.Owner;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 跨版本相容性判定的码表——**这是本判定自己的码家族，不是拒绝码**。
 *
 * <p>为什么单独一张表，而不塞进 {@code failure/Refusals}：这三个判定是「制品身上发生了什么」的
 * <b>观察</b>，不是加载判决。一件制品可以「碰了不存在的符号」而在别的目标版本上正常，也可以
 * 「修改了既有 API」而完全合法（Mixin 的日常）。把它们放进拒绝码表会把通过率的分母判死——
 * 同一个错在 {@code EventCodes} 与 {@code HostCodes} 上各踩过一次。
 *
 * <p>三条硬规矩：
 *
 * <ol>
 *   <li><b>产出点只引用这里的常量</b>，不许在判定代码里写字面量：按码聚合的报表只认登记过的名字；</li>
 *   <li><b>登记一个码就必须有产出点</b>。本表里的每个码都出现在 {@link CompatibilityJudge} /
 *       {@link VersionTableSet} / {@link XVersionMain} 的真实分支上；没有产出点的码不许登记
 *       （「登记了但没人抛」与「抛了但没登记」是同一件事的两面）；</li>
 *   <li><b>视野的完整度不进码</b>：我们看过多少（表覆盖到哪个包前缀、多少库 jar 没并进来）走
 *       {@link ViewCoverage}，与码是两条轴。码回答「制品碰了什么」，视野回答「我们的否定能不能成立」。
 *       把两者折进一个码，就会出现「按码统计的拒绝数里混着我们的眼睛不够用」。</li>
 * </ol>
 *
 * <p>归属（{@link Owner}）逐码写明：判定本身是观察，但**我们的视野缺口**与**表坏了**是我方的，
 * 不许记到模组头上。
 */
public final class XVersionCodes {

    // ---------------------------------------------------------------- 判定 1：只调用了存在的东西

    /** 判定 1 的肯定结局：所有被检查过的对外引用都落在目标版本的符号表里。 */
    public static final String CALLS_EXISTING_ONLY = "XV_CALLS_EXISTING_ONLY";

    /** 判定 1 的否定结局：至少一处引用的目标类/成员在目标版本里不存在（带证据行）。 */
    public static final String CALLS_ABSENT_SYMBOL = "XV_CALLS_ABSENT_SYMBOL";

    // ---------------------------------------------------------------- 判定 2：是否修改了既有 API

    /** 判定 2 的肯定结局：没有覆写宿主方法、也没有往宿主成员里注入。 */
    public static final String NO_HOST_MODIFICATION = "XV_NO_HOST_MODIFICATION";

    /** 判定 2 的否定结局：覆写了宿主方法，或用 Mixin 改写了宿主成员的语义。 */
    public static final String MODIFIES_HOST_API = "XV_MODIFIES_HOST_API";

    // ---------------------------------------------------------------- 判定 3：是否碰了不存在的东西

    /** 判定 3 的肯定结局：所有声明的目标（Mixin targets / 注入点 / shadow 成员）都在目标版本里存在。 */
    public static final String NO_ABSENT_TARGET = "XV_NO_ABSENT_TARGET";

    /** 判定 3 的否定结局：目标类/目标成员/注解目标在目标版本里不存在。 */
    public static final String TOUCHES_ABSENT_TARGET = "XV_TOUCHES_ABSENT_TARGET";

    /**
     * 判定无法作答：**一条引用都没真正检查过**（全部落在表只收了名字的库类上，或全部落在表没覆盖的包前缀上）。
     *
     * <p>它不等于「通过」。把「没看」记成「通过」是本项目记过最多次的那个错。
     */
    public static final String UNPROVEN = "XV_UNPROVEN";

    // ---------------------------------------------------------------- 肯定侧「未证」：看过一部分，没看完

    /**
     * 判定 1 的半肯定结局：核过的引用都在表里，但还有引用没核到（库类只收了名字、或包前缀不在覆盖范围）。
     *
     * <p>它**不是** {@link #CALLS_EXISTING_ONLY}。后者要说的是「它调用的东西在这个版本里都存在」，
     * 而这句话只有在我们把每一处引用都看过了才成立。真语料上这个区别是大的：sodium 0.5.13 打 1.20.1 表是
     * {@code checked=909 uncovered=637}——909 条确实都在，637 条我们没看过，此时印「都存在」就是假绿，
     * 而且它恰好会出现在「这件制品在本版本能不能用」这个玩家最看重的位置上。
     */
    public static final String CALLS_NO_ABSENT_UNPROVEN = "XV_CALLS_NO_ABSENT_UNPROVEN";

    /** 判定 2 的半肯定结局：看得见的范围内没找到改动，但继承链上有类的成员表没被索引，不能断言「没改」。 */
    public static final String NO_MODIFICATION_UNPROVEN = "XV_NO_MODIFICATION_UNPROVEN";

    /** 判定 3 的半肯定结局：核过的目标都存在，但还有目标成员没核到——不能断言「它要改的东西都在」。 */
    public static final String TARGETS_NO_ABSENT_UNPROVEN = "XV_TARGETS_NO_ABSENT_UNPROVEN";

    // ---------------------------------------------------------------- 逐条证据码

    /** 引用了一个目标版本里不存在的类。 */
    public static final String CALL_CLASS_ABSENT = "XV_CALL_CLASS_ABSENT";

    /** 引用了一个不存在的成员（类在、name+descriptor 查不到；已沿 super/interfaces 解析过）。 */
    public static final String CALL_MEMBER_ABSENT = "XV_CALL_MEMBER_ABSENT";

    /** 制品类覆写了宿主方法（判据：非 static、非 private、owner 的直接超类型里确有同 name+descriptor 的成员）。 */
    public static final String OVERRIDES_HOST_METHOD = "XV_OVERRIDES_HOST_METHOD";

    /** Mixin 注入了宿主成员：目标存在，所以这是一次真实的语义改写（不是「碰了不存在的东西」）。 */
    public static final String MIXIN_MODIFIES_HOST = "XV_MIXIN_MODIFIES_HOST";

    /** {@code @Mixin(targets=…)} / {@code @Mixin(value=…)} 指向的类在目标版本里不存在。 */
    public static final String TARGET_CLASS_ABSENT = "XV_TARGET_CLASS_ABSENT";

    /** 注入点成员或 {@code @Shadow} 成员在目标版本里不存在。 */
    public static final String TARGET_MEMBER_ABSENT = "XV_TARGET_MEMBER_ABSENT";

    // ---------------------------------------------------------------- 我方侧：表与输入

    /** 表或 manifest 不合契约（缺 provenance、缺 coverage、行不成形）：拒，不降级。 */
    public static final String TABLE_REJECTED = "XV_TABLE_REJECTED";

    /** 表字节的 sha256 与 manifest 声明的不一致：拿着过期/被换掉的表在作答，拒。 */
    public static final String TABLE_FINGERPRINT_MISMATCH = "XV_TABLE_FINGERPRINT_MISMATCH";

    /** 目标版本没有对应的表：拒，**绝不回落到最近的版本**。 */
    public static final String VERSION_UNSUPPORTED = "XV_VERSION_UNSUPPORTED";

    /**
     * 制品字节码的命名空间与表的命名空间不是同一套写法：**不可比，拒**。
     *
     * <p>为什么必须拒而不是照答：mojmap 写的 {@code net/minecraft/client/gui/screens/Screen} 打一张 intermediary
     * 表（{@code net/minecraft/class_437}）时，查到的每一条都会是「不存在」。那不是模组的错，是我们拿错了表——
     * 而这个错的方向恰好是**指控制品**，报表会理直气壮地说「它引用了不存在的类」。
     */
    public static final String NOT_COMPARABLE_NAMESPACE = "XV_NOT_COMPARABLE_NAMESPACE";

    /** 制品读不动（不是 zip、条目损坏）：拒，并说清是哪一件。 */
    public static final String ARTIFACT_UNREADABLE = "XV_ARTIFACT_UNREADABLE";

    private static final Map<String, Owner> OWNERS = owners();
    private static final Map<String, String> LABELS = labels();

    private XVersionCodes() {}

    /** 这个码算谁的：判定类码是观察，表/视野类码是我方的。 */
    public static Owner ownerOf(String code) {
        Owner owner = OWNERS.get(code);
        if (owner == null) {
            throw new IllegalArgumentException("未登记的判定码：" + code);
        }
        return owner;
    }

    /** 给玩家/开发者的一行：码 → 一句话（不许出现类名与码本身）。 */
    public static String label(String code) {
        String label = LABELS.get(code);
        if (label == null) {
            throw new IllegalArgumentException("未登记的判定码：" + code);
        }
        return label;
    }

    /**
     * 这个码是不是「未证」那一档（包括空判 {@link #UNPROVEN} 与三条半肯定结局）。
     *
     * <p>单独一处判据的理由：{@code decisive()} 与报表侧都要问同一个问题。两处各写一份名单，
     * 就会有一天出现「报表说不 decisive、结论行却当成通过」。
     */
    public static boolean isUnproven(String code) {
        return UNPROVEN.equals(code)
                || CALLS_NO_ABSENT_UNPROVEN.equals(code)
                || NO_MODIFICATION_UNPROVEN.equals(code)
                || TARGETS_NO_ABSENT_UNPROVEN.equals(code);
    }

    /**
     * 这个码是不是「肯定结论」——「它碰的东西都在」/「它没改宿主」。这三条只有在视野完整时才允许落账。
     *
     * <p>单独一处判据的理由与 {@link #isUnproven} 相同：判定侧（{@code finish}）与台账侧（{@link XVersionReport}）
     * 都要问这个问题，两处各写一份名单就会出现「判定不肯说，台账照样记成通过」。
     */
    public static boolean isAffirmative(String code) {
        return CALLS_EXISTING_ONLY.equals(code)
                || NO_HOST_MODIFICATION.equals(code)
                || NO_ABSENT_TARGET.equals(code);
    }

    /** 全部码，按名字排序；报表与用例用它做「登记了就有产出点」的对账。 */
    public static java.util.Set<String> all() {
        return java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(OWNERS.keySet()));
    }

    private static Map<String, Owner> owners() {
        Map<String, Owner> map = new LinkedHashMap<>();
        map.put(CALLS_EXISTING_ONLY, Owner.OBSERVATION);
        map.put(CALLS_ABSENT_SYMBOL, Owner.MOD_DEFECT);
        map.put(NO_HOST_MODIFICATION, Owner.OBSERVATION);
        map.put(MODIFIES_HOST_API, Owner.OBSERVATION);
        map.put(NO_ABSENT_TARGET, Owner.OBSERVATION);
        map.put(TOUCHES_ABSENT_TARGET, Owner.MOD_DEFECT);
        map.put(UNPROVEN, Owner.LOADER_DEBT);
        map.put(CALLS_NO_ABSENT_UNPROVEN, Owner.LOADER_DEBT);
        map.put(NO_MODIFICATION_UNPROVEN, Owner.LOADER_DEBT);
        map.put(TARGETS_NO_ABSENT_UNPROVEN, Owner.LOADER_DEBT);
        map.put(CALL_CLASS_ABSENT, Owner.MOD_DEFECT);
        map.put(CALL_MEMBER_ABSENT, Owner.MOD_DEFECT);
        map.put(OVERRIDES_HOST_METHOD, Owner.OBSERVATION);
        map.put(MIXIN_MODIFIES_HOST, Owner.OBSERVATION);
        map.put(TARGET_CLASS_ABSENT, Owner.MOD_DEFECT);
        map.put(TARGET_MEMBER_ABSENT, Owner.MOD_DEFECT);
        map.put(TABLE_REJECTED, Owner.LOADER_DEFECT);
        map.put(TABLE_FINGERPRINT_MISMATCH, Owner.LOADER_DEFECT);
        map.put(VERSION_UNSUPPORTED, Owner.ENVIRONMENT);
        map.put(NOT_COMPARABLE_NAMESPACE, Owner.ENVIRONMENT);
        map.put(ARTIFACT_UNREADABLE, Owner.MOD_DEFECT);
        return Map.copyOf(map);
    }

    private static Map<String, String> labels() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(CALLS_EXISTING_ONLY, "它调用的东西在这个版本里都存在");
        map.put(CALLS_ABSENT_SYMBOL, "它调用了这个版本里已经不存在的东西");
        map.put(NO_HOST_MODIFICATION, "它没有改动游戏原本的方法");
        map.put(MODIFIES_HOST_API, "它改动了游戏原本的方法，换版本后可能行为不同");
        map.put(NO_ABSENT_TARGET, "它要改的东西在这个版本里都存在");
        map.put(TOUCHES_ABSENT_TARGET, "它要改的东西在这个版本里不存在");
        map.put(UNPROVEN, "这次什么都没能核对，不能算通过");
        map.put(CALLS_NO_ABSENT_UNPROVEN, "核过的调用都在，还有一部分没核到，不能算通过");
        map.put(NO_MODIFICATION_UNPROVEN, "看得见的地方没找到改动，没核完，不能算没改");
        map.put(TARGETS_NO_ABSENT_UNPROVEN, "核过的目标都在，还有一部分没核到，不能算通过");
        map.put(CALL_CLASS_ABSENT, "它引用了一个不存在的类");
        map.put(CALL_MEMBER_ABSENT, "它引用了一个不存在的成员");
        map.put(OVERRIDES_HOST_METHOD, "它覆写了游戏原本的方法");
        map.put(MIXIN_MODIFIES_HOST, "它往游戏原本的方法里插了代码");
        map.put(TARGET_CLASS_ABSENT, "它要改的类不存在");
        map.put(TARGET_MEMBER_ABSENT, "它要改的成员不存在");
        map.put(TABLE_REJECTED, "符号表不可用，判定中止");
        map.put(TABLE_FINGERPRINT_MISMATCH, "符号表和它的自述对不上，判定中止");
        map.put(VERSION_UNSUPPORTED, "这个目标版本没有符号表，判定中止");
        map.put(NOT_COMPARABLE_NAMESPACE, "制品的写法和这张表不是同一套名字，不能比");
        map.put(ARTIFACT_UNREADABLE, "这件制品读不出来");
        return Map.copyOf(map);
    }
}
