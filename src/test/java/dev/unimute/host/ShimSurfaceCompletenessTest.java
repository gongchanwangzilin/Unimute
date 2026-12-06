package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.TreeMap;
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
 * <h2>判据（棘轮，不是「改成 deferred 就绿」）</h2>
 *
 * <ol>
 *   <li><b>每一条差异都要有一行处置</b>；没登记的红（新增缺口必须先处置）。</li>
 *   <li><b>{@code fill} / {@code deferred} 行必须带 owner + 判据 + 理由</b>：分派不出去又说不清何时做，
 *       这一行等于没人管。</li>
 *   <li><b>计数必须逐项等于入库基线</b> {@code handoffs/shim-surface-fill-baseline.txt}：多了是新增缺口，
 *       少了是「修好了没改基线」。两个方向都红，所以这道台阶只能往下走。</li>
 * </ol>
 *
 * <p>基准是上游 jar 的成员集（{@code libs/shim-upstream-surface-<sha8>.tsv.gz}，生成器
 * {@code tools/shim-surface/shim-surface.py}，名字已在生成时投影到 intermediary），比对对象是
 * **产品类 code source** 里我们自己的类。
 *
 * <p>本类同时钉住两件事，缺一条闸门就会被绕开：**反例**（少一个成员 / 多一个成员都必须红并点名，
 * 用真的类文件、走产品同一个读法与判决函数）与**过期行检查**（补完成员不删行会红）。
 */
class ShimSurfaceCompletenessTest {

    /** 一条差异的判决：红不红、为什么。{@code reason} 直接进失败消息，读的人不用再翻表。 */
    record Judgement(Row row, boolean red, String reason) {
    }

    /**
     * 判决：**闸门与反例共用这一份**。反例如果是另抄一份判据，「闸门会红」就只是反例自己说的。
     */
    static List<Judgement> judge(List<Row> rows, ShimSurfaceGapTable table) {
        List<Judgement> judgements = new ArrayList<>();
        for (Row row : rows) {
            Optional<Entry> registered = table.find(row);
            judgements.add(new Judgement(row, registered.isEmpty() || !hasDisposition(row, registered.get()),
                    explain(row, registered.orElse(null))));
        }
        return judgements;
    }

    /**
     * 该栏能接受的处置。{@code fill} 也算「已登记」——它是不是新增缺口由棘轮判，不由单行判；
     * 单行只判两件事：有没有登记、登记的那一行有没有 owner 与判据。
     */
    private static boolean hasDisposition(Row row, Entry entry) {
        return switch (row.kind()) {
            case MISSING -> Set.of(ShimSurfaceGapTable.FILL, ShimSurfaceGapTable.DEFERRED,
                    ShimSurfaceGapTable.DECLARED_GAP).contains(entry.disposition());
            case EXTRA -> Set.of(ShimSurfaceGapTable.FILL, ShimSurfaceGapTable.KEEP,
                    ShimSurfaceGapTable.INTENTIONAL, ShimSurfaceGapTable.INTENTIONAL_DUAL,
                    ShimSurfaceGapTable.DEFERRED).contains(entry.disposition());
            case ABSENT_CLASS -> Set.of(ShimSurfaceGapTable.ABSENT_CLASS, ShimSurfaceGapTable.DECLARED_GAP)
                    .contains(entry.disposition());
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
        return subject + " —— 处置 " + entry.disposition() + " 不适用于这一栏";
    }

    @Test
    void everySurfaceDifferenceIsRegistered() {
        Path repo = ShimSurfaceBaseline.repoRoot();
        List<Row> rows = ShimSurfaceDiff.diff(ShimSurfaceBaseline.read(repo).members(),
                ShimSurfaceBaseline.ourClasses());
        ShimSurfaceGapTable table = ShimSurfaceGapTable.read(repo);
        Map<Kind, Integer> tally = ShimSurfaceDiff.tally(rows);
        List<Judgement> red = judge(rows, table).stream().filter(Judgement::red).toList();

        System.out.println(reportLine(rows, table)
                + " absent-class=" + tally.get(Kind.ABSENT_CLASS)
                + " own-class=" + tally.get(Kind.OWN_CLASS));
        assertTrue(red.isEmpty(), () -> report(red, tally, table));
    }

    /**
     * 棘轮：**只拦涨**。计数涨了红；计数降了放行并打一行 {@code ratchet stale} 提醒下调基线。
     *
     * <p>聚合计数降了要能说出是哪个 owner 降的：基线里的 {@code owner.missing.*} 那一栏只用于这句话，
     * **不进红/绿判断**——否则把某一行从 {@code unassigned} 派给某个 owner 这种改派也会变成红。
     */
    @Test
    void surfaceCountsDoNotExceedTheRatchetBaseline() {
        Path repo = ShimSurfaceBaseline.repoRoot();
        List<Row> rows = ShimSurfaceDiff.diff(ShimSurfaceBaseline.read(repo).members(),
                ShimSurfaceBaseline.ourClasses());
        ShimSurfaceGapTable table = ShimSurfaceGapTable.read(repo);
        Map<String, Integer> current = counters(rows, table);
        Map<String, Integer> baseline = ShimSurfaceGapTable.readBaseline(repo);
        Map<String, Integer> aggregates = new TreeMap<>();
        Map<String, Integer> ownerBaseline = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : baseline.entrySet()) {
            (entry.getKey().startsWith(OWNER_PREFIX) ? ownerBaseline : aggregates)
                    .put(entry.getKey(), entry.getValue());
        }
        if (ownerBaseline.isEmpty()) {
            throw new IllegalStateException(ShimSurfaceGapTable.BASELINE_FILE + " 里没有 " + OWNER_PREFIX
                    + "* 计数：ratchet stale 就说不清是哪个 owner 的缺口降了");
        }
        ShimSurfaceGapTable.Ratchet ratchet = ShimSurfaceGapTable.ratchet(current, aggregates);

        System.out.println("ratchet " + current);
        if (!ratchet.stale().isEmpty()) {
            System.out.println(ratchet.staleLine());
            for (String line : ownerStale(ownerCounters(rows, table), ownerBaseline)) {
                System.out.println("ratchet stale owner: " + line);
            }
        }
        assertTrue(ratchet.holds(), () -> "缺口涨了（" + ShimSurfaceGapTable.BASELINE_FILE + "）：\n"
                + String.join("\n", ratchet.growth()));
    }

    /** 基线里 owner 那一栏的键前缀；与 {@code tools/shim-surface/shim-surface.py} 写出的行一一对应。 */
    private static final String OWNER_PREFIX = "owner.missing.";

    /**
     * 每个 owner 的缺失计数：{@code owner.missing.total.<thread>} 是该 owner 的全部缺失行，
     * {@code owner.missing.open.<thread>} 是其中仍 {@code fill} 的。
     */
    private static Map<String, Integer> ownerCounters(List<Row> rows, ShimSurfaceGapTable table) {
        Map<String, Integer> counters = new TreeMap<>();
        for (Row row : rows) {
            if (row.kind() != Kind.MISSING) {
                continue;
            }
            Entry entry = table.find(row).orElse(null);
            String owner = entry == null ? "unregistered" : entry.ownerThread();
            counters.merge(OWNER_PREFIX + "total." + owner, 1, Integer::sum);
            if (entry == null || ShimSurfaceGapTable.FILL.equals(entry.disposition())) {
                counters.merge(OWNER_PREFIX + "open." + owner, 1, Integer::sum);
            }
        }
        return counters;
    }

    /**
     * 「哪个 owner 少了、为什么会少」：总数同额下降是成员被补掉，总数不变是这些行被改判成
     * {@code deferred}/{@code declared-gap}。两个数都打出来，读的人不用猜是哪一种。
     */
    private static List<String> ownerStale(Map<String, Integer> current, Map<String, Integer> baseline) {
        Set<String> owners = new TreeSet<>();
        for (String key : baseline.keySet()) {
            if (key.startsWith(OWNER_PREFIX + "open.")) {
                owners.add(key.substring((OWNER_PREFIX + "open.").length()));
            }
        }
        for (String key : current.keySet()) {
            if (key.startsWith(OWNER_PREFIX + "open.")) {
                owners.add(key.substring((OWNER_PREFIX + "open.").length()));
            }
        }
        List<String> lines = new ArrayList<>();
        for (String owner : owners) {
            int openBefore = baseline.getOrDefault(OWNER_PREFIX + "open." + owner, 0);
            int openNow = current.getOrDefault(OWNER_PREFIX + "open." + owner, 0);
            if (openNow >= openBefore) {
                continue;
            }
            int totalBefore = baseline.getOrDefault(OWNER_PREFIX + "total." + owner, 0);
            int totalNow = current.getOrDefault(OWNER_PREFIX + "total." + owner, 0);
            int fixed = totalBefore - totalNow;
            lines.add(owner + " open " + openBefore + "→" + openNow + "（总数 " + totalBefore + "→" + totalNow
                    + "）：已补掉 " + fixed + " 条、改判为 deferred/declared-gap "
                    + ((openBefore - openNow) - fixed) + " 条");
        }
        return lines;
    }

    /** 本次四个计数：缺口总数、其中仍 open 的、多出来总数、其中仍 open 的。 */
    private static Map<String, Integer> counters(List<Row> rows, ShimSurfaceGapTable table) {
        Map<String, Integer> counters = new TreeMap<>();
        int missing = 0;
        int missingOpen = 0;
        int extra = 0;
        int extraOpen = 0;
        for (Row row : rows) {
            if (row.kind() != Kind.MISSING && row.kind() != Kind.EXTRA) {
                continue;
            }
            String disposition = table.find(row).map(Entry::disposition).orElse("unregistered");
            boolean open = ShimSurfaceGapTable.FILL.equals(disposition) || "unregistered".equals(disposition);
            if (row.kind() == Kind.MISSING) {
                missing++;
                missingOpen += open ? 1 : 0;
            } else {
                extra++;
                extraOpen += open ? 1 : 0;
            }
        }
        counters.put("missing.total", missing);
        counters.put("missing.open", missingOpen);
        counters.put("extra.total", extra);
        counters.put("extra.open", extraOpen);
        return counters;
    }

    /**
     * 棘轮两个方向各一条用例：涨了要红、降了要放行但留提醒。
     *
     * <p>「降了也红」曾经是判据，结果是任何补成员的 PR 都必须与基线重生同批（UNIM-133 的 #387 死在这上面）。
     * 现在降了只提醒：提醒让基线不落后，红只拦新增。
     */
    @Test
    void ratchetOnlyBlocksGrowth() {
        Map<String, Integer> baseline = Map.of("missing.total", 10, "missing.open", 7);
        ShimSurfaceGapTable.Ratchet grown = ShimSurfaceGapTable.ratchet(
                Map.of("missing.total", 11, "missing.open", 7), baseline);
        assertFalse(grown.holds(), "缺口变多必须红");
        assertTrue(grown.growth().stream().anyMatch(finding -> finding.contains("涨到 11")), grown.growth().toString());

        ShimSurfaceGapTable.Ratchet shrunk = ShimSurfaceGapTable.ratchet(
                Map.of("missing.total", 9, "missing.open", 7), baseline);
        assertTrue(shrunk.holds(), "缺口变少必须放行：补成员不该被基线挡住");
        assertTrue(shrunk.staleLine().contains("baseline=10 actual=9"), shrunk.staleLine());

        assertTrue(ShimSurfaceGapTable.ratchet(Map.of("missing.total", 10, "missing.open", 7), baseline).holds(),
                "与基线一致当然通过");
        assertFalse(ShimSurfaceGapTable.ratchet(
                        Map.of("missing.total", 10, "missing.open", 7, "extra.total", 3), baseline).holds(),
                "基线里没有的计数项仍然是红：新增一栏却没进基线，等于没人看它");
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
     * {@code <init>}/{@code create()} 两条，我们这边只声明 {@code <init>}。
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
        assertEquals(1, rows.size(), "上游两条、我们只声明 <init>，差异应当恰好一条: " + rows);
        assertEquals(Kind.MISSING, rows.get(0).kind());
        List<Judgement> red = judge(rows, emptyTable()).stream().filter(Judgement::red).toList();
        assertEquals(1, red.size(), "未登记缺失成员必须红");
        assertTrue(red.get(0).reason().contains("create"), () -> "必须点名缺的那条成员，实际: " + red.get(0).reason());
    }

    /** 反例二：多一个成员同样必须红——多出来的成员骗的是模组的分支判断。 */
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

    /** 空处置行（没有 owner / 判据）读表就该炸：那种行不是登记，是「没人管」。 */
    @Test
    void fillRowWithoutOwnerOrCriterionIsRejected(@TempDir Path directory) throws IOException {
        Path repo = directory;
        Files.createDirectories(repo.resolve("handoffs"));
        String header = String.join("\t", "# k", "class", "class.upstream", "member",
                "descriptor", "decl", "refs", "refs_source", "disposition", "code", "owner",
                "criterion", "reason");
        String row = String.join("\t", "MEMBER", "net/minecraftforge/common/X", "X", "create", "()V",
                "", "0", "-", "fill", "SHIM_MEMBER_ABSENT", "", "", "占位");
        Files.writeString(repo.resolve(ShimSurfaceGapTable.FILE), header + "\n" + row + "\n");

        IllegalStateException thrown = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ShimSurfaceGapTable.read(repo));
        assertTrue(thrown.getMessage().contains("owner"), "必须点名缺的是 owner 与判据: " + thrown.getMessage());
    }

    /**
     * 类级行的处置：{@code declared-gap} 该放（整族按裁定不做，码与理由齐），{@code fill} 该拒
     * （类级没有「补一个成员」这回事）。
     */
    @Test
    void classRowAcceptsDeclaredGapButNotFill(@TempDir Path directory) throws IOException {
        Path repo = directory;
        Files.createDirectories(repo.resolve("handoffs"));
        String header = String.join("\t", "# k", "class", "class.upstream", "member",
                "descriptor", "decl", "refs", "refs_source", "disposition", "code", "owner",
                "criterion", "reason");
        String declared = String.join("\t", "CLASS", "net/minecraftforge/common/ticket/SimpleTicket",
                "net/minecraftforge/common/ticket/SimpleTicket", "", "", "", "1", "-",
                ShimSurfaceGapTable.DECLARED_GAP, "SHIM_MEMBER_ABSENT", "unassigned",
                "不建 common/ticket/** 包，整族押后", "整族缺口：只做它就是个「类在、行为不在」的垫片");
        Files.writeString(repo.resolve(ShimSurfaceGapTable.FILE), header + "\n" + declared + "\n");
        assertEquals(ShimSurfaceGapTable.DECLARED_GAP,
                ShimSurfaceGapTable.read(repo).count(ShimSurfaceGapTable.DECLARED_GAP),
                "按裁定不做的整族类必须能落进表里，否则标记文件写了、生成器写了，读表的口却抛异常");

        String fill = String.join("\t", "CLASS", "net/minecraftforge/common/ticket/SimpleTicket",
                "net/minecraftforge/common/ticket/SimpleTicket", "", "", "", "1", "-",
                ShimSurfaceGapTable.FILL, "SHIM_CLASS_NOT_PROVIDED", "unassigned",
                "补这个类", "类级没有「补一个成员」这回事");
        Files.writeString(repo.resolve(ShimSurfaceGapTable.FILE), header + "\n" + fill + "\n");
        IllegalStateException thrown = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ShimSurfaceGapTable.read(repo));
        assertTrue(thrown.getMessage().contains("类级行"), "类级行用成员级处置要拒: " + thrown.getMessage());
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
        registered.put("CLASS\t" + absent, new Entry("CLASS", absent, "", "", ShimSurfaceGapTable.ABSENT_CLASS,
                "SHIM_CLASS_NOT_PROVIDED", "", "", "反例用：登记为「上游有、我们不提供」", 1, 0));
        registered.put("CLASS\t" + own, new Entry("CLASS", own, "", "", ShimSurfaceGapTable.OWN_CLASS,
                "CLASS_NOT_UPSTREAM", "", "", "反例用：登记为我们自己的实现助手", 2, 0));
        assertTrue(judge(rows, ShimSurfaceGapTable.ofForTest(registered)).stream().noneMatch(Judgement::red),
                "登记了 absent-class / own-class 之后不再红：这两栏是下一阶段的工作面，与成员面这条闸门分开计");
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

    private static List<Row> rowsOf(List<Judgement> judgements) {
        return judgements.stream().map(Judgement::row).toList();
    }

    private static ShimSurfaceGapTable emptyTable() {
        return ShimSurfaceGapTable.ofForTest(Map.of());
    }

    private static ShimSurfaceGapTable tableOf(String owner, Member member, String disposition) {
        String code = ShimSurfaceGapTable.DECLARED_GAP.equals(disposition) ? "SHIM_MEMBER_GAP" : "";
        Entry entry = new Entry("MEMBER", owner, member.name(), member.descriptor(), disposition, code,
                "unassigned", "反例用判据", "反例用：这条登记只在本用例里存在", 1, 0);
        return ShimSurfaceGapTable.ofForTest(Map.of(entry.key(), entry));
    }

    /**
     * 给合并摘要用的那一行：四个数一眼看全，不用去翻 TSV。
     *
     * <p>{@code missing} 是对不齐的缺失成员总数、{@code referenced} 是其中被 1.20.1 语料真正引用过的条数、
     * {@code extra} 是多出来的可见成员、{@code gaps} 是还没处置（{@code fill}）的缺失条数——那是债。
     * 条数单位是「成员条」，与模组屏按「件」数的 {@code gaps} 不是一回事，报表里不许混。
     */
    private static String reportLine(List<Row> rows, ShimSurfaceGapTable table) {
        int missing = 0;
        int gaps = 0;
        int referenced = 0;
        int unassigned = 0;
        int extra = 0;
        for (Row row : rows) {
            if (row.kind() != Kind.MISSING && row.kind() != Kind.EXTRA) {
                continue;
            }
            Entry entry = table.find(row).orElse(null);
            boolean open = entry == null || ShimSurfaceGapTable.FILL.equals(entry.disposition());
            if (row.kind() == Kind.EXTRA) {
                extra++;
            } else {
                missing++;
                if (open) {
                    gaps++;
                }
            }
            if (entry != null && row.kind() == Kind.MISSING && entry.refs() > 0) {
                referenced++;
            }
            if (open && (entry == null || "unassigned".equals(entry.ownerThread()))) {
                unassigned++;
            }
        }
        return "shim.surface missing=" + missing + " referenced=" + referenced + " extra=" + extra
                + " gaps=" + gaps + " unassigned=" + unassigned + " table=" + table.tallyLine();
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
        return "垫片面没对齐：" + reportLine(rowsOf(red), table) + "，其中红 " + red.size() + " 条。\n"
                + "红线按包分布（前 20）：\n" + String.join("\n", packages) + "\n"
                + "红线样本（前 40，完整的在 " + ShimSurfaceGapTable.FILE + "）：\n" + String.join("\n", sample)
                + (red.size() > 40 ? "\n… 共 " + red.size() + " 条" : "");
    }
}
