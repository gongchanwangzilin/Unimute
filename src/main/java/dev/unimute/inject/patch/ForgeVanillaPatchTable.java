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
     * 一行补丁：哪个原版类、要长上哪些成员、这些成员的实现在哪个来源类、以及两条证据。
     *
     * @param targetClass      目标原版类的内部名（{@code net/minecraft/class_1792} 这种形态）
     * @param officialName     同一份映射里的官方名，只给人读；判据一律认 {@code targetClass}
     * @param donorClass       来源类内部名：成员体从它搬过来，编译时用的是同一套宿主命名
     * @param members          要落的成员；同一行里名字+描述符不许重复
     * @param upstreamEvidence 上游补丁段：哪一版 Forge、哪个成员、哪个签名
     * @param vanillaEvidence  原版确实没有这个成员的核对形态（同一份 jar、同一份 sha）
     */
    public record Entry(
            String targetClass,
            String officialName,
            String donorClass,
            List<ClassPatchAppender.Member> members,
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
                        "Forge 47.4.28 在 BlockBehaviour$BlockStateBase 上补 "
                                + "getExpDrop(LevelReader,RandomSource,BlockPos,int,int)，体为 "
                                + "getBlock().getExpDrop(this.asState(), level, random, pos, fortuneLevel, silkTouchLevel)",
                        vanillaJar + " 里 class_4970$class_4971 的方法表按名字+描述符搜 getExpDrop 命中 0 条"),
                new Entry(
                        "net/minecraft/class_2248",
                        "net.minecraft.world.level.block.Block",
                        "dev/unimute/patch/donor/BlockPatchDonor",
                        List.of(blockExpDrop),
                        "Forge 47.4.28 在 Block 上补 getExpDrop(BlockState,LevelReader,RandomSource,BlockPos,int,int)，"
                                + "缺省体 return 0；BlockStateBase 那条转发到它",
                        vanillaJar + " 里 class_2248 的方法表按名字+描述符搜 "
                                + "getExpDrop(Lnet/minecraft/class_2680;…) 命中 0 条"),
                new Entry(
                        "net/minecraft/class_1792",
                        "net.minecraft.world.item.Item",
                        "dev/unimute/patch/donor/ItemPatchDonor",
                        List.of(entityLifespan),
                        "Forge 47.4.28 在 Item 上补 getEntityLifespan(ItemStack,Level)，缺省体 return 6000"
                                + "（掉落物存活 tick）；ForgeEventFactory#onItemExpire 以它为基准",
                        vanillaJar + " 里 class_1792 的方法表按名字+描述符搜 getEntityLifespan 命中 0 条"),
                new Entry(
                        "net/minecraft/class_29",
                        "net.minecraft.world.level.storage.PlayerDataStorage",
                        "dev/unimute/patch/donor/PlayerDataStoragePatchDonor",
                        List.of(playerDataFolder),
                        "Forge 47.4.28 在 PlayerDataStorage 上补 getPlayerDataFolder()，体为 return this.playerDir"
                                + "（原版那份私有字段是 field_144 Ljava/io/File;）",
                        vanillaJar + " 里 class_29 的方法表只有构造器与 method_262/method_261/method_263，"
                                + "getPlayerDataFolder 命中 0 条"),
                new Entry(
                        "net/minecraft/class_4095",
                        "net.minecraft.world.entity.ai.Brain",
                        "dev/unimute/patch/donor/BrainPatchDonor",
                        List.of(copyFromBuilder),
                        "Forge 47.4.28 在 Brain 上补 copyFromBuilder(BrainBuilder)，是 makeBrain 的第三步："
                                + "把 builder 累积的 memories/activityRequirements/coreActivities/schedule 灌进新建的 Brain",
                        vanillaJar + " 里 class_4095 的方法表按名字+描述符搜 copyFromBuilder 命中 0 条"));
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
