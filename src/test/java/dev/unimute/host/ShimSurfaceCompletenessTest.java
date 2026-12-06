package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.ShimSurfaceBaseline.Baseline;
import dev.unimute.host.ShimSurfaceBaseline.Member;
import dev.unimute.host.ShimSurfaceDiff.Kind;
import dev.unimute.host.ShimSurfaceDiff.Row;
import dev.unimute.host.ShimSurfaceGapTable.Entry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 垫片面完整性的**机器闸门**：我们对外提供的每一个上游类型，成员面必须与上游字节码逐条对齐。
 *
 * <h2>这道闸门要防的事</h2>
 *
 * <p>真实制品一条条撞 {@code MOD_SHIM_MEMBER_ABSENT}：{@code ForgeConfigSpec$Builder#defineEnum} 三参版、
 * {@code IForgeItemStack#serializeNBT}、{@code IForgeAbstractMinecart}、{@code TagBuilder#remove}……
 * 每次补一条，下一次探针又点出相邻的那一条。根因不是补不动，而是**没有机器把「上游有的成员」与
 * 「我们有的成员」一次性对齐**，只能靠探针点名。探针只能证伪：它一次只点一条。
 *
 * <h2>判据</h2>
 *
 * <p>基准是上游 jar 的成员集（{@code libs/shim-upstream-surface-<sha8>.tsv.gz}，
 * 生成器 {@code tools/shim-surface/shim-surface.py}，名字已在生成时投影到 intermediary），比对对象是
 * **产品类 code source** 里我们自己的类。逐条落进四栏：{@code MISSING}/{@code EXTRA}/{@code ABSENT_CLASS}/
 * {@code OWN_CLASS}；每一条差异都必须在 {@code handoffs/shim-surface-gaps.tsv} 里有一行处置，
 * 没有处置或处置是 {@code fill} 的一律红。
 *
 * <p>本类同时钉住两件事，缺一条闸门就会被绕开：
 *
 * <ol>
 *   <li><b>反例</b>：人为造一个少一个成员的替身类，闸门必须红并**点名那条成员**；多一个成员同样必须红。
 *       没有反例的闸门，就是上一次「从没触发过的那个方向」。</li>
 *   <li><b>反向</b>：表里每一行都必须对得上一条当前真实存在的差异。补完成员却不删行，表就成了垃圾桶。</li>
 * </ol>
 */
class ShimSurfaceCompletenessTest {

    /** 一条差异的判决：红不红、为什么。{@code reason} 直接进失败消息，读的人不用再翻表。 */
    record Judgement(Row row, boolean red, String reason) {
    }

    /**
     * 判决：**闸门与反例共用这一份**。反例如果是另抄一份判据，「闸门会红」就只是反例自己说的，
     * 与真实输入的判据无关——「测试走 A、产品走 B」那一族缺陷。
     */
    static List<Judgement> judge(List<Row> rows, ShimSurfaceGapTable table) {
        List<Judgement> judgements = new ArrayList<>();
        for (Row row : rows) {
            Optional<Entry> registered = table.find(row);
            judgements.add(new Judgement(row, !isSettled(row, registered.orElse(null)),
                    explain(row, registered.orElse(null))));
        }
        return judgements;
    }

    /**
     * 四栏的可接受处置：
     *
     * <ul>
     *   <li>成员缺失：{@code declared-gap}（带码 + 理由）或 {@code deferred}（带线程）才算有处置；
     *       {@code fill} 是工作队列，仍红。</li>
     *   <li>多出来的成员：{@code keep}（写清为什么模组不会链接它）或 {@code deferred} 才不红。</li>
     *   <li>类级两栏：{@code absent-class} / {@code own-class} 各归各的，登记了就不红（它们是下一阶段的工作面，
     *       与成员面这条闸门分开计）。</li>
     * </ul>
     */
    private static boolean isSettled(Row row, Entry entry) {
        if (entry == null) {
            return false;
        }
        return switch (row.kind()) {
            case MISSING -> Set.of(ShimSurfaceGapTable.DECLARED_GAP, ShimSurfaceGapTable.DEFERRED)
                    .contains(entry.disposition());
            case EXTRA -> Set.of(ShimSurfaceGapTable.KEEP, ShimSurfaceGapTable.DEFERRED).contains(entry.disposition());
            case ABSENT_CLASS -> ShimSurfaceGapTable.ABSENT_CLASS.equals(entry.disposition());
            case OWN_CLASS -> ShimSurfaceGapTable.OWN_CLASS.equals(entry.disposition());
        };
    }

    private static String explain(Row row, Entry entry) {
        String subject = row.kind() + " " + (row.member() == null
                ? row.owner()
                : row.owner() + "#" + row.member().name() + row.member().descriptor());
        if (entry == null) {
            return subject + " —— 缺口表里没有这一行（新增差异必须先登记处置）";
        }
        if (ShimSurfaceGapTable.FILL.equals(entry.disposition())) {
            return subject + " —— 处置还是 fill（待补/待处置）";
        }
        return subject + " —— 处置 " + entry.disposition() + " 不适用于这一栏";
    }

    @Test
    void upstreamMembersAreProvidedOrRegistered() {
        Path repo = ShimSurfaceBaseline.repoRoot();
        Baseline baseline = ShimSurfaceBaseline.read(repo);
        Map<String, Map<Member, Integer>> ours = ShimSurfaceBaseline.ourClasses();
        ShimSurfaceGapTable table = ShimSurfaceGapTable.read(repo);
        List<Row> rows = ShimSurfaceDiff.diff(baseline.members(), ours);
        Map<Kind, Integer> tally = ShimSurfaceDiff.tally(rows);
        List<Judgement> judgements = judge(rows, table);
        List<Judgement> red = judgements.stream().filter(Judgement::red).toList();

        System.out.println("shim.surface classes=" + ours.size()
                + " upstream.classes=" + baseline.classes().size()
                + " upstream.members=" + baseline.visibleMemberCount()
                + " missing=" + tally.get(Kind.MISSING)
                + " extra=" + tally.get(Kind.EXTRA)
                + " absent-class=" + tally.get(Kind.ABSENT_CLASS)
                + " own-class=" + tally.get(Kind.OWN_CLASS)
                + " red=" + red.size() + " table=" + table.tallyLine());

        assertTrue(red.isEmpty(), () -> report(red, tally, table));
    }

    /** 表不能被当成垃圾桶：补上的成员必须把行删掉，否则表里会积着「已经不存在」的缺口。 */
    @Test
    void gapTableHasNoStaleRows() {
        Path repo = ShimSurfaceBaseline.repoRoot();
        List<Row> rows = ShimSurfaceDiff.diff(ShimSurfaceBaseline.read(repo).members(),
                ShimSurfaceBaseline.ourClasses());
        Set<String> existing = new TreeSet<>();
        for (Row row : rows) {
            existing.add(row.kind() == Kind.MISSING || row.kind() == Kind.EXTRA
                    ? "MEMBER\t" + row.owner() + "\t" + row.member().name() + "\t" + row.member().descriptor()
                    : "CLASS\t" + row.owner());
        }
        ShimSurfaceGapTable table = ShimSurfaceGapTable.read(repo);
        Set<String> stale = new TreeSet<>();
        for (Entry entry : table.rows().values()) {
            // 表里 MEMBER 行同时可能对应 MISSING 与 EXTRA，键相同（类+成员名+描述符），所以只按键判。
            if (!existing.contains(entry.key())) {
                stale.add("第 " + entry.line() + " 行 " + entry.key().replace('\t', ' '));
            }
        }
        assertTrue(stale.isEmpty(), () -> "缺口表里有过期行（这些差异在当前树上已经不存在，删掉它们或有误登记）：\n"
                + String.join("\n", stale.stream().limit(120).toList())
                + (stale.size() > 120 ? "\n… 共 " + stale.size() + " 行" : ""));
    }

    /**
     * 反例一：少一个成员必须红，并且点名那一条。
     *
     * <p>替身类是**真的类文件**（ASM 写进 temp 目录，再由产品同一个读法读回来）：上游有
     * {@code <init>}/{@code create()} 两条，我们这边只声明 {@code <init>}——闸门必须给出
     * {@code MISSING ...#create()} 这一行。判据是**同一个** {@link #judge}，不是另抄一份。
     */
    @Test
    void missingMemberTurnsTheGateRedAndNamesIt(@TempDir Path directory) throws IOException {
        String owner = "net/minecraftforge/common/ShimSurfaceStandInMissing";
        Map<String, Map<Member, Integer>> upstream = Map.of(owner, new LinkedHashMap<>(Map.of(
                new Member(Member.METHOD, "<init>", "()V"), Opcodes.ACC_PUBLIC,
                new Member(Member.METHOD, "create", "()V"), Opcodes.ACC_PUBLIC)));
        Map<String, Map<Member, Integer>> ours = ShimSurfaceBaseline.classesIn(
                writeClass(directory, owner, List.of()));

        List<Row> rows = ShimSurfaceDiff.diff(upstream, ours);
        assertEquals(1, rows.size(), "上游两条、我们一条都不声明，差异应当恰好一条: " + rows);
        assertEquals(Kind.MISSING, rows.get(0).kind());
        List<Judgement> red = judge(rows, emptyTable()).stream().filter(Judgement::red).toList();
        assertEquals(1, red.size(), "未登记缺失成员必须红");
        assertTrue(red.get(0).reason().contains("create"), () -> "必须点名缺的那条成员，实际: " + red.get(0).reason());
    }

    /**
     * 反例二：多一个成员同样必须红。
     *
     * <p>同样是真类文件：上游有 {@code <init>}/{@code create()}，我们的替身类多一个 {@code invented()}——
     * 多出来的成员骗的是模组的分支判断，与缺失一样是错，所以同样红。
     */
    @Test
    void extraMemberTurnsTheGateRedAndNamesIt(@TempDir Path directory) throws IOException {
        String owner = "net/minecraftforge/common/ShimSurfaceStandInExtra";
        Map<String, Map<Member, Integer>> upstream = Map.of(owner, new LinkedHashMap<>(Map.of(
                new Member(Member.METHOD, "<init>", "()V"), Opcodes.ACC_PUBLIC,
                new Member(Member.METHOD, "create", "()V"), Opcodes.ACC_PUBLIC)));
        Map<String, Map<Member, Integer>> ours = ShimSurfaceBaseline.classesIn(
                writeClass(directory, owner, List.of("invented")));

        List<Row> rows = ShimSurfaceDiff.diff(upstream, ours);
        assertEquals(1, rows.size(), "我们多一条可见成员，差异应当恰好一条: " + rows);
        assertEquals(Kind.EXTRA, rows.get(0).kind());
        List<Judgement> red = judge(rows, emptyTable()).stream().filter(Judgement::red).toList();
        assertEquals(1, red.size(), "未登记的多余成员必须红");
        assertTrue(red.get(0).reason().contains("invented"), () -> "必须点名多出来的那条成员，实际: "
                + red.get(0).reason());
    }

    /** 正控：登记成 declared-gap 之后同一条缺失必须**不再红**——否则「闸门会红」只是它永远红。 */
    @Test
    void declaredGapSettlesTheMissingMember() {
        String owner = "net/minecraftforge/common/ShimSurfaceStandInDeclared";
        Member member = new Member(Member.METHOD, "create", "()V");
        Map<String, Map<Member, Integer>> upstream = Map.of(owner,
                new LinkedHashMap<>(Map.of(member, Opcodes.ACC_PUBLIC)));
        ShimSurfaceGapTable table = tableOf(owner, member, ShimSurfaceGapTable.DECLARED_GAP);

        List<Judgement> judgements = judge(ShimSurfaceDiff.diff(upstream, Map.of(owner, new LinkedHashMap<>())), table);
        assertEquals(1, judgements.size());
        assertFalse(judgements.get(0).red(), () -> "登记了 declared-gap 的缺失不该红: " + judgements.get(0).reason());
    }

    /** 正控之二：`fill` 不消化差异——它就是工作队列本身，必须继续红。 */
    @Test
    void fillDispositionKeepsTheGateRed() {
        String owner = "net/minecraftforge/common/ShimSurfaceStandInFill";
        Member member = new Member(Member.METHOD, "create", "()V");
        Map<String, Map<Member, Integer>> upstream = Map.of(owner,
                new LinkedHashMap<>(Map.of(member, Opcodes.ACC_PUBLIC)));
        ShimSurfaceGapTable table = tableOf(owner, member, ShimSurfaceGapTable.FILL);

        List<Judgement> judgements = judge(ShimSurfaceDiff.diff(upstream, Map.of(owner, new LinkedHashMap<>())), table);
        assertTrue(judgements.get(0).red(), "fill 是待处置，闸门必须继续红");
        assertTrue(judgements.get(0).reason().contains("fill"), judgements.get(0).reason());
    }

    /** 私有成员不参与比对：上游的私有助手我们本来就不该照抄，拿它判红会让闸门永远补不掉。 */
    @Test
    void privateMembersStayOutOfTheComparison() {
        String owner = "net/minecraftforge/common/ShimSurfaceStandInPrivate";
        Map<String, Map<Member, Integer>> upstream = Map.of(owner, new LinkedHashMap<>(Map.of(
                new Member(Member.METHOD, "helper", "()V"), Opcodes.ACC_PRIVATE,
                new Member(Member.METHOD, "api", "()V"), Opcodes.ACC_PUBLIC)));
        Map<String, Map<Member, Integer>> ours = Map.of(owner, new LinkedHashMap<>(Map.of(
                new Member(Member.METHOD, "api", "()V"), Opcodes.ACC_PUBLIC,
                new Member(Member.METHOD, "ourPrivateHelper", "()V"), Opcodes.ACC_PRIVATE)));

        assertTrue(ShimSurfaceDiff.diff(upstream, ours).isEmpty(),
                "只看 public/protected：私有成员的差异两边都不进四栏");
    }

    /** 类级两栏：上游有整个类型、我们没有 → ABSENT_CLASS；我们有、上游基线没有 → OWN_CLASS。 */
    @Test
    void classLevelDifferencesAreReportedSeparately() {
        String absent = "net/minecraftforge/common/ShimSurfaceStandInAbsentClass";
        String own = "net/minecraftforge/common/ShimSurfaceStandInOwnClass";
        List<Row> rows = ShimSurfaceDiff.diff(Map.of(absent, new LinkedHashMap<>()),
                Map.of(own, new LinkedHashMap<>()));

        assertEquals(List.of(Kind.ABSENT_CLASS, Kind.OWN_CLASS), rows.stream().map(Row::kind).toList());
        assertTrue(judge(rows, emptyTable()).stream().allMatch(Judgement::red),
                "类级差异没登记就红：类缺了整个类型时模组会 NoClassDefFoundError");
        Map<String, Entry> registered = new LinkedHashMap<>();
        registered.put("CLASS	" + absent, new Entry("CLASS", absent, "", "", ShimSurfaceGapTable.ABSENT_CLASS,
                "SHIM_CLASS_NOT_PROVIDED", "", "反例用：登记为「上游有、我们不提供」", 1));
        registered.put("CLASS	" + own, new Entry("CLASS", own, "", "", ShimSurfaceGapTable.OWN_CLASS,
                "CLASS_NOT_UPSTREAM", "", "反例用：登记为我们自己的实现助手", 2));
        assertTrue(judge(rows, ShimSurfaceGapTable.ofForTest(registered)).stream().noneMatch(Judgement::red),
                "登记了 absent-class / own-class 之后不再红：这两栏是下一阶段的工作面，与成员面这条闸门分开计");
    }

    private static String report(List<Judgement> red, Map<Kind, Integer> tally, ShimSurfaceGapTable table) {
        Map<String, Integer> byPackage = new LinkedHashMap<>();
        for (Judgement judgement : red) {
            String[] parts = judgement.row().owner().split("/");
            byPackage.merge(parts.length > 3 ? parts[0] + "/" + parts[1] + "/" + parts[2] : judgement.row().owner(),
                    1, Integer::sum);
        }
        List<String> packages = byPackage.entrySet().stream()
                .sorted((left, right) -> Integer.compare(right.getValue(), left.getValue()))
                .limit(20)
                .map(entry -> "  " + entry.getValue() + "\t" + entry.getKey())
                .toList();
        List<String> sample = red.stream().limit(40).map(Judgement::reason).toList();
        return "垫片面没对齐：MISSING=" + tally.get(Kind.MISSING) + " EXTRA=" + tally.get(Kind.EXTRA)
                + " ABSENT_CLASS=" + tally.get(Kind.ABSENT_CLASS) + " OWN_CLASS=" + tally.get(Kind.OWN_CLASS)
                + "，其中红 " + red.size() + " 条（表里处置计数 " + table.tallyLine() + "）。\n"
                + "红线按包分布（前 20）：\n" + String.join("\n", packages) + "\n"
                + "红线样本（前 40，完整的在 " + ShimSurfaceGapTable.FILE + "）：\n" + String.join("\n", sample)
                + (red.size() > 40 ? "\n… 共 " + red.size() + " 条" : "");
    }

    /** 造一个只声明 {@code <init>()} 加 {@code extra} 里那些方法（返回 int）的替身类，返回它所在的根目录。 */
    private static Path writeClass(Path root, String internalName, List<String> extraMethods) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(1, 1);
        constructor.visitEnd();
        if (!extraMethods.isEmpty()) {
            MethodVisitor create = writer.visitMethod(Opcodes.ACC_PUBLIC, "create", "()V", null, null);
            create.visitCode();
            create.visitInsn(Opcodes.RETURN);
            create.visitMaxs(0, 1);
            create.visitEnd();
        }
        for (String name : extraMethods) {
            MethodVisitor extra = writer.visitMethod(Opcodes.ACC_PUBLIC, name, "()I", null, null);
            extra.visitCode();
            extra.visitInsn(Opcodes.ICONST_0);
            extra.visitInsn(Opcodes.IRETURN);
            extra.visitMaxs(1, 1);
            extra.visitEnd();
        }
        writer.visitEnd();
        Path file = root.resolve(internalName + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
        return root;
    }

    private static ShimSurfaceGapTable emptyTable() {
        return ShimSurfaceGapTable.ofForTest(Map.of());
    }

    private static ShimSurfaceGapTable tableOf(String owner, Member member, String disposition) {
        String code = ShimSurfaceGapTable.DECLARED_GAP.equals(disposition) ? "SHIM_MEMBER_GAP" : "";
        Entry entry = new Entry("MEMBER", owner, member.name(), member.descriptor(), disposition, code, "",
                "反例用：这条登记只在本用例里存在", 1);
        return ShimSurfaceGapTable.ofForTest(Map.of(entry.key(), entry));
    }
}
