package dev.unimute.inject.patch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 「Forge 往原版类上补了哪些成员」的表——{@link ClassPatchAppender} 的数据来源。
 *
 * <p><b>为什么这张表属于注入层而不是宿主层</b>：{@code host/StaticMemberPatch} 只回答「定义前补一次」这一个
 * 机制问题；补哪些成员、成员在哪个来源类里，是字节层面的数据。放进 {@code inject/patch/**} 之后，宿主侧
 * 只按内部名来取，不需要知道任何一条补丁的名字。
 *
 * <p><b>每一行都必须带两条证据，缺一条就不许进表</b>（本类在构造时抛）：
 *
 * <ol>
 *   <li>{@link Entry#upstreamEvidence()}：上游补丁段在哪——哪一版 Forge、打的是哪个成员的哪个签名；</li>
 *   <li>{@link Entry#vanillaEvidence()}：<b>原版字节里确实没有这个成员</b>的证据形态。
 *       这一条是整张表的命门：往原版类里塞一个原版已有的成员，结果是重复成员，
 *       JVM 直接 {@code ClassFormatError}，而报错点全在最普通的那次类加载上。</li>
 * </ol>
 *
 * <p><b>宿主内部名以原版字节为准，不以交接文字为准。</b>本表的 {@code targetClass} 是按
 * {@code libs/maps/mojmap-intermediary-a577a487.tiny} 与 {@code libs/minecraft-1.20.1-intermediary.jar}
 * 逐类核过的（{@code ForgeVanillaPatchTableTest} 每次构建都重核一遍）；交接文档里写的
 * {@code class_1797}/{@code class_2689$class_2686} 两处是错的，正确值见下：{@code Item} 是
 * {@code class_1792}，{@code BlockBehaviour$BlockStateBase} 是 {@code class_4970$class_4971}。
 * 按错的 id 取字节只会取到 {@code ItemCooldowns$CooldownInstance} 之类不相干的类。
 */
public final class ForgeVanillaPatchTable {

    /**
     * 这条成员在原版字节之外原本是什么形态——两种结局在宿主侧不一样，混成一种会落错。
     *
     * <p>真实 Forge 47.4.28 里这两种都有，而且**同一个「Forge 补了成员」的说法会把它们混成一件**：
     * {@code Brain#copyFromBuilder} 是真的补在类上的方法（反汇编能读到体），
     * {@code Item#getEntityLifespan} 却是 {@code IForgeItem} 的 default 方法、{@code Item} 里根本没有这一行。
     * 两者的共同点是「模组按 Forge 的接口写调用了」，所以都要让调用链得上；差别在于
     * 前者必须照抄那一份体，后者必须照抄接口 default 的那一份体，**都不能按「语义差不多」自己写**。
     */
    public enum Kind {
        /** 真补在原版类上的方法：体来自补丁后的原版字节。 */
        PATCHED_MEMBER,
        /** 上游以接口 default 提供、原版类里没有这一行：体必须照接口 default 抄。 */
        INTERFACE_DEFAULT
    }

    /**
     * 一行补丁：哪个原版类、要长上哪些成员、这些成员的实现在哪个来源类、以及两条证据。
     *
     * @param targetClass      目标原版类的内部名（{@code net/minecraft/class_1792} 这种形态）
     * @param officialName     同一份映射里的官方名，只给人读；判据一律认 {@code targetClass}
     * @param donorClass       来源类内部名：成员体从它搬过来，编译时用的是同一套宿主命名
     * @param members          要落的成员；同一行里名字+描述符不许重复
     * @param kind             原版字节之外这条成员的形态（类上补丁 / 接口 default）
     * @param declaredBy       它真正声明在哪（目标类本身，或那个接口的内部名）——donor 的体从这里抄
     * @param upstreamEvidence 上游补丁段：哪一版 Forge、哪个成员、哪个签名
     * @param vanillaEvidence  原版确实没有这个成员的核对形态（同一份 jar、同一份 sha）
     */
    public record Entry(
            String targetClass,
            String officialName,
            String donorClass,
            List<ClassPatchAppender.Member> members,
            Kind kind,
            String declaredBy,
            String upstreamEvidence,
            String vanillaEvidence) {

        public Entry {
            targetClass = requireText(targetClass, "patch.entry.targetClass");
            officialName = requireText(officialName, "patch.entry.officialName");
            donorClass = requireText(donorClass, "patch.entry.donorClass");
            Objects.requireNonNull(members, "patch.entry.members");
            if (members.isEmpty()) {
                throw new IllegalArgumentException(targetClass + " 这一行没有任何成员："
                        + "空行在表里只能是一处漏写，补丁机制会把它当成「这个类不需要补」放过去");
            }
            List<ClassPatchAppender.Member> copy = List.copyOf(members);
            Map<String, ClassPatchAppender.Member> byKey = new LinkedHashMap<>();
            for (ClassPatchAppender.Member member : copy) {
                ClassPatchAppender.Member previous = byKey.putIfAbsent(member.name() + member.descriptor(), member);
                if (previous != null) {
                    throw new IllegalArgumentException(targetClass + " 这一行里 " + member.name()
                            + member.descriptor() + " 出现了两次：重复追加就是 ClassFormatError");
                }
            }
            members = copy;
            Objects.requireNonNull(kind, "patch.entry.kind");
            declaredBy = requireText(declaredBy, "patch.entry.declaredBy");
            upstreamEvidence = requireText(upstreamEvidence, "patch.entry.upstreamEvidence");
            vanillaEvidence = requireText(vanillaEvidence, "patch.entry.vanillaEvidence");
        }
    }

    /** 表本身：按目标类内部名排序，与线程调度无关。 */
    private static final List<Entry> ENTRIES = sorted(defaultEntries());

    private ForgeVanillaPatchTable() {}

    /** 全部补丁行，顺序稳定。 */
    public static List<Entry> entries() {
        return ENTRIES;
    }

    /**
     * 某个原版类要补哪些成员。
     *
     * @param targetInternalName 目标类内部名
     * @return 该类的成员表；表里没有这个类时返回空表（= 这一类不补，不是「补了 0 个」）
     */
    public static List<ClassPatchAppender.Member> membersOf(String targetInternalName) {
        Objects.requireNonNull(targetInternalName, "patch.lookup.internalName");
        for (Entry entry : ENTRIES) {
            if (entry.targetClass().equals(targetInternalName)) {
                return entry.members();
            }
        }
        return List.of();
    }

    /**
     * 给一个原版类按表补上它的成员——宿主侧唯一的调用形态。
     *
     * <p><b>donor 取不到时不许「跳过但算成功」</b>：那会让类照常定义、模组的调用在运行期变成
     * {@code NoSuchMethodError}，而账算到模组头上。取不到就带码拒绝，说清缺的是哪个来源类。
     *
     * @param targetInternalName 即将被定义的原版类内部名
     * @param vanillaBytes       定义前的原始字节
     * @param donors             来源类字节的提供方（表里那一行写着要哪一个内部名）；取不到返回 null
     * @return 补完的字节或带码拒绝；表里没有这个类时原样返回 {@code vanillaBytes}
     */
    public static ClassPatchAppender.Result applyTo(
            String targetInternalName, byte[] vanillaBytes, java.util.function.Function<String, byte[]> donors) {
        Objects.requireNonNull(targetInternalName, "patch.apply.internalName");
        Objects.requireNonNull(vanillaBytes, "patch.apply.vanillaBytes");
        Objects.requireNonNull(donors, "patch.apply.donors");
        for (Entry entry : ENTRIES) {
            if (!entry.targetClass().equals(targetInternalName)) {
                continue;
            }
            byte[] donor = donors.apply(entry.donorClass());
            if (donor == null) {
                return ClassPatchAppender.Result.refused(dev.unimute.inject.LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT,
                        entry.officialName() + " 这一行要补 " + entry.members().size() + " 个成员，"
                                + "但来源类 " + entry.donorClass() + " 没装配进来；"
                                + "不补的话模组对它的调用会在运行期变成 NoSuchMethodError，"
                                + "而日志里长得像模组的错");
            }
            return ClassPatchAppender.apply(vanillaBytes, donor, entry.members());
        }
        return new ClassPatchAppender.Result(vanillaBytes, "", "", "表里没有 " + targetInternalName + "，不改这份字节", true);
    }

    /** 表里所有目标类内部名，顺序稳定。 */
    public static List<String> targetClasses() {
        List<String> names = new ArrayList<>();
        for (Entry entry : ENTRIES) {
            names.add(entry.targetClass());
        }
        return List.copyOf(names);
    }

    /**
     * 四条成员 + 它们各自依赖的那一条。
     *
     * <p>证据里写死了核对用的 jar 与 sha 前缀：换一份原版 jar 就等于换了一次判据，
     * 读数的人要能一眼看出这张表是对哪份字节证明的。
     */
    private static List<Entry> defaultEntries() {
        String vanillaJar = "libs/minecraft-1.20.1-intermediary.jar（sha256 34d604be01282a22…）";

        ClassPatchAppender.Member expDrop = new ClassPatchAppender.Member(
                "getExpDrop",
                "(Lnet/minecraft/class_4538;Lnet/minecraft/class_5819;Lnet/minecraft/class_2338;II)I");
        ClassPatchAppender.Member blockExpDrop = new ClassPatchAppender.Member(
                "getExpDrop",
                "(Lnet/minecraft/class_2680;Lnet/minecraft/class_4538;Lnet/minecraft/class_5819;"
                        + "Lnet/minecraft/class_2338;II)I");
        ClassPatchAppender.Member entityLifespan = new ClassPatchAppender.Member(
                "getEntityLifespan", "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;)I");
        ClassPatchAppender.Member copyFromBuilder = new ClassPatchAppender.Member(
                "copyFromBuilder", "(Lnet/minecraftforge/common/util/BrainBuilder;)V");
        ClassPatchAppender.Member playerDataFolder = new ClassPatchAppender.Member(
                "getPlayerDataFolder", "()Ljava/io/File;");

        return List.of(
                new Entry(
                        "net/minecraft/class_4970$class_4971",
                        "net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase",
                        "dev/unimute/patch/donor/BlockStateBasePatchDonor",
                        List.of(expDrop),
                        Kind.INTERFACE_DEFAULT,
                        "net/minecraftforge/common/extensions/IForgeBlock",
                        "Forge 47.4.28 的 IForgeBlock 里 getExpDrop 是 default 方法，"
                                + "BlockBehaviour$BlockStateBase 与 Block 的原版字节里都没有这一行；"
                                + "模组按 Forge 接口编译，调用落在原版类上，所以必须补一份与 default 同体的具体方法",
                        vanillaJar + " 里 class_4970$class_4971 的方法表按名字+描述符搜 getExpDrop 命中 0 条"),
                new Entry(
                        "net/minecraft/class_2248",
                        "net.minecraft.world.level.block.Block",
                        "dev/unimute/patch/donor/BlockPatchDonor",
                        List.of(blockExpDrop),
                        Kind.INTERFACE_DEFAULT,
                        "net/minecraftforge/common/extensions/IForgeBlock",
                        "同上：IForgeBlock#getExpDrop 的 default 形态，Block 原版字节里没有；"
                                + "真字节里只有 DropExperienceBlock/RedStoneOreBlock 这些子类 override 它",
                        vanillaJar + " 里 class_2248 的方法表按名字+描述符搜 "
                                + "getExpDrop(Lnet/minecraft/class_2680;…) 命中 0 条"),
                new Entry(
                        "net/minecraft/class_1792",
                        "net.minecraft.world.item.Item",
                        "dev/unimute/patch/donor/ItemPatchDonor",
                        List.of(entityLifespan),
                        Kind.INTERFACE_DEFAULT,
                        "net/minecraftforge/common/extensions/IForgeItem",
                        "Forge 47.4.28 的 IForgeItem 里 getEntityLifespan(ItemStack,Level) 是 default 方法，"
                                + "Item 原版字节里没有；ItemEntity 的常量池里能看到对它的调用",
                        vanillaJar + " 里 class_1792 的方法表按名字+描述符搜 getEntityLifespan 命中 0 条"),
                // 这一行是唯一一条 donor 不由构建期派生、由我们程序化写出来的：class_1886 在 Forge 47.4.28
                // 的 universal jar 里没有字节（补丁只在补丁段），派生器无从搬。签名来源见
                // dev/unimute/host/patch/ProgrammaticDonors 的类注释：真机 NoSuchMethodError 错误串 +
                // 本仓 mojmap↔intermediary 表；未按上游 javap 核实。
                new Entry(
                        "net/minecraft/class_1886",
                        "net.minecraft.world.item.enchantment.EnchantmentCategory",
                        "dev/unimute/patch/donor/EnchantmentCategoryPatchDonor",
                        List.of(
                                new ClassPatchAppender.Member("create",
                                        "(Ljava/lang/String;Ljava/util/function/Predicate;)"
                                                + "Lnet/minecraft/class_1886;"),
                                // canEnchant 原版是抽象的（每个枚举常量各自 override）。不换实现的话，
                                // create 造出来的实例一调它就是 AbstractMethodError——症状出现在游戏里、
                                // 指向模组，而根因是我们只补了 create。
                                new ClassPatchAppender.Member("method_8177", "(Lnet/minecraft/class_1792;)Z",
                                        ClassPatchAppender.Mode.REPLACE),
                                new ClassPatchAppender.Member("<init>",
                                        "(Ljava/lang/String;ILjava/util/function/Predicate;)V"),
                                new ClassPatchAppender.Member("delegate", "Ljava/util/function/Predicate;")),
                        Kind.PATCHED_MEMBER,
                        "net/minecraft/class_1886",
                        "Forge 47.4.28 给 EnchantmentCategory 补了 private Predicate delegate 字段、"
                                + "static create(String, Predicate<Item>) 与具体的 canEnchant；"
                                + "模组侧调用点：touhoulittlemaid-1.5.3 的 InitEnchantments.<clinit> 里 "
                                + "ldc \"gohei\" → invokedynamic lambda(Item)Z → "
                                + "invokestatic EnchantmentCategory.create(String,Predicate) 存进静态字段 GOHEI；"
                                + "该补丁只在补丁段，Forge 47.4.28 universal jar 里没有 class_1886 的字节，"
                                + "签名取自真机 NoSuchMethodError 错误串 "
                                + "net.minecraft.class_1886.create(java.lang.String, java.util.function.Predicate)"
                                + "，未按上游 javap 核实（待真机复跑补核）",
                        vanillaJar + " 里 class_1886 的方法表只有 values/valueOf/<init>/method_8177(抽象)/"
                                + "method_36688/<clinit>，create 命中 0 条；delegate 字段与 "
                                + "(String,int,Predicate) 构造器同样命中 0 条"),
                new Entry(
                        "net/minecraft/class_29",
                        "net.minecraft.world.level.storage.PlayerDataStorage",
                        "dev/unimute/patch/donor/PlayerDataStoragePatchDonor",
                        List.of(playerDataFolder),
                        Kind.PATCHED_MEMBER,
                        "net/minecraft/class_29",
                        "Forge 47.4.28 的补丁把 getPlayerDataFolder() 直接加在 PlayerDataStorage 上（不是接口 default），"
                                + "体为 return this.field_144（java.io.File 私有字段）",
                        vanillaJar + " 里 class_29 的方法表只有构造器与 method_262/method_261/method_263，"
                                + "getPlayerDataFolder 命中 0 条"),
                new Entry(
                        "net/minecraft/class_47",
                        "net.minecraft.world.level.storage.loot.LootContext",
                        "dev/unimute/patch/donor/LootContextPatchDonor",
                        List.of(
                                new ClassPatchAppender.Member("queriedLootTableId",
                                        "Lnet/minecraft/class_2960;"),
                                new ClassPatchAppender.Member("getQueriedLootTableId",
                                        "()Lnet/minecraft/class_2960;"),
                                new ClassPatchAppender.Member("setQueriedLootTableId",
                                        "(Lnet/minecraft/class_2960;)V")),
                        Kind.PATCHED_MEMBER,
                        "net/minecraft/class_47",
                        "Forge 47.4.28 给 LootContext 补了 private queriedLootTableId 字段与"
                                + " getQueriedLootTableId/setQueriedLootTableId：getter 在字段为空时返回 "
                                + "LootTableIdCondition.UNKNOWN_LOOT_TABLE（不是 null），setter 先写者胜"
                                + "（已设过不覆盖、传 null 不写）。体取自 client jar 反汇编，"
                                + "模组侧引用点：net/minecraftforge/common/loot/LootTableIdCondition#test "
                                + "的 context.getQueriedLootTableId().equals(targetLootTableId)",
                        vanillaJar + " 里 class_47 的字段只有 field_44881/field_923/field_44490/field_927，"
                                + "方法表里 queriedLootTableId、getQueriedLootTableId、setQueriedLootTableId "
                                + "三样命中 0 条（整个类里没有任何名字含 Queried）"),
                new Entry(
                        "net/minecraft/class_4095",
                        "net.minecraft.world.entity.ai.Brain",
                        "dev/unimute/patch/donor/BrainPatchDonor",
                        List.of(copyFromBuilder),
                        Kind.PATCHED_MEMBER,
                        "net/minecraft/class_4095",
                        "Forge 47.4.28 的补丁把 copyFromBuilder(BrainBuilder) 加在 Brain 上，体在字节里可反汇编："
                                + "builder.addAvailableBehaviorsByPriorityTo(memories)、setSchedule(builder.getSchedule())、"
                                + "灌 activeActivities/activityRequirements/coreActivities/defaultActivity",
                        vanillaJar + " 里 class_4095 的方法表按名字+描述符搜 copyFromBuilder 命中 0 条"),
                new Entry(
                        "net/minecraft/class_1792$class_1793",
                        "net.minecraft.world.item.Item$Properties",
                        "dev/unimute/patch/donor/ItemPropertiesPatchDonor",
                        List.of(
                                new ClassPatchAppender.Member("canRepair", "Z"),
                                new ClassPatchAppender.Member("setNoRepair",
                                        "()Lnet/minecraft/class_1792$class_1793;")),
                        Kind.PATCHED_MEMBER,
                        "net/minecraft/class_1792$class_1793",
                        "Forge 47.4.28 给 Item$Properties 补了 private boolean canRepair 与"
                                + " setNoRepair()——体是 this.canRepair = false; return this;（返回 this 才能链式调用）。"
                                + "模组侧引用点：touhoulittlemaid-1.5.3 的物品注册里 11 条"
                                + " NoSuchMethodError: net.minecraft.class_1792$class_1793.setNoRepair()，"
                                + "挡掉 11 条物品注册，进而 59 条 unknown string 与 38 条成就解析失败。"
                                + "体取自 client jar 反汇编（putfield 的目标字段名是 canRepair，不是 noRepair）",
                        vanillaJar + " 里 class_1792$class_1793 的字段共 7 个、方法共 9 个，"
                                + "canRepair 与 setNoRepair 两样按名字命中 0 条"),
                new Entry(
                        "net/minecraft/class_2316",
                        "net.minecraft.commands.synchronization.ArgumentTypeInfos",
                        "dev/unimute/patch/donor/ArgumentTypeInfosPatchDonor",
                        List.of(
                                new ClassPatchAppender.Member("registerByClass",
                                        "(Ljava/lang/Class;Lnet/minecraft/class_2314;)"
                                                + "Lnet/minecraft/class_2314;")),
                        Kind.PATCHED_MEMBER,
                        "net/minecraft/class_2316",
                        "Forge 47.4.28 给 ArgumentTypeInfos 补了 static registerByClass(Class, ArgumentTypeInfo)，"
                                + "体是 BY_CLASS.put(clazz, serializer); return serializer;（返回类型不是 void）。"
                                + "模组侧引用点：flywheel-forge-1.20.1-1.0.5 的 FlywheelForge 与 "
                                + "Ponder-Forge-1.20.1-1.0.91 的 ForgePonder 两个类的常量池里都有 registerByClass；"
                                + "真机 r29 的 NoSuchMethodError: "
                                + "net.minecraft.class_2316.registerByClass(java.lang.Class, net.minecraft.class_2314) "
                                + "就是这一条。byClassMap 那张表原版就有（field_10921，private static final Map），"
                                + "所以这里只补方法、不补字段",
                        vanillaJar + " 里 class_2316 的字段只有 1 个（field_10921 Ljava/util/Map;）、方法 8 个，"
                                + "registerByClass 按名字命中 0 条"));
    }

    private static List<Entry> sorted(List<Entry> entries) {
        List<Entry> copy = new ArrayList<>(entries);
        copy.sort((left, right) -> left.targetClass().compareTo(right.targetClass()));
        return List.copyOf(copy);
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 是空的：没有证据的补丁行不许进表——"
                    + "「说不清原版有没有这个成员」正是往类里塞重复成员的那条路");
        }
        return value;
    }
}
