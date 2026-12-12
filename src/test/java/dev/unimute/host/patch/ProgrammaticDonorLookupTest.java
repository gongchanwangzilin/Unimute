package dev.unimute.host.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.patch.ClassPatchAppender;
import dev.unimute.inject.patch.ForgeVanillaPatchTable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 程序化 donor 必须**走既有那条解析路径按名字查到**，而不是「字节里有这段」。
 *
 * <p>这条判据针对的错法很具体：把 ASM 生成的字节写成常量数组塞进补丁调用里，测试只断言
 * 「返回的字节包含 create」——那样一来，表里那一行（{@code donorClass}、成员名、描述符）与真实字节之间
 * 就没有任何东西把它们绑起来，改坏一个成员名也不会红。这里每一步都问真实的那条路：
 * 标签 → {@link ForgePatchMembers#lookupFrom} → 字节 → 追加器 → 目标类字节。
 *
 * <p>夹具：名表与 provenance 读的是仓里那份**真实发布的 donor 产物**（{@code libs/patch-donors/*.jar}），
 * 目标字节读的是 {@code libs/minecraft-1.20.1-intermediary.jar} 里的 {@code class_1886}。
 * 不放行任何合成字节：合成一份 map 会让「名表里到底有没有这一行」这个问题失去意义。
 */
class ProgrammaticDonorLookupTest {

    private static final String VANILLA_JAR = "libs/minecraft-1.20.1-intermediary.jar";
    private static final String TARGET = "net/minecraft/class_1886";
    private static final String CREATE = "create";
    private static final String CREATE_DESCRIPTOR =
            "(Ljava/lang/String;Ljava/util/function/Predicate;)Lnet/minecraft/class_1886;";

    @Test
    void theTableRowNamesTheProgrammaticDonorAndItsMembers() {
        List<ForgeVanillaPatchTable.Entry> rows = ForgeVanillaPatchTable.entries().stream()
                .filter(entry -> entry.targetClass().equals(TARGET))
                .toList();
        assertEquals(1, rows.size(), "class_1886 只能有一行：两份补丁追加同一批成员就是 ClassFormatError");

        ForgeVanillaPatchTable.Entry row = rows.get(0);
        assertEquals(ProgrammaticDonors.ENCHANTMENT_CATEGORY, row.donorClass(),
                "表里那一行的 donorClass 必须是程序化标签本身（不许另起一个只有它自己走的标签）");
        assertTrue(row.members().stream().anyMatch(member -> member.name().equals(CREATE)
                        && member.descriptor().equals(CREATE_DESCRIPTOR)),
                "Fail 的是这一条：真机 NoSuchMethodError 点名的就是 "
                        + CREATE + CREATE_DESCRIPTOR + "，表里没有这一行就没有任何东西会把它补上去");
    }

    @Test
    void theLabelResolvesThroughThePublishedNameTablePath() throws IOException {
        Map<String, String> map = publishedNameTable();
        Function<String, byte[]> resource = entry -> {
            throw new AssertionError("程序化标签不该去名表里取条目，实际去取了 " + entry);
        };

        byte[] donor = ForgePatchMembers.lookupFrom(map, resource).apply(ProgrammaticDonors.ENCHANTMENT_CATEGORY);

        ClassNode node = read(donor);
        assertEquals(ProgrammaticDonors.ENCHANTMENT_CATEGORY, node.name,
                "解析出来的必须是这份 donor 自己的字节（按名字查得到，而不是「碰巧有字节」）");
        assertTrue(node.methods.stream().anyMatch(method -> method.name.equals(CREATE)
                        && method.desc.equals(CREATE_DESCRIPTOR)),
                "donor 里没有 create 这一条，后面追加器会在目标类上找不到成员");
    }

    @Test
    void thePublishedNameTableCoversThePatchTableBecauseOfTheProgrammaticEntry() throws IOException {
        Map<String, String> map = publishedNameTable();

        assertEquals(5, map.size(), "发布的这一份名表是五行；程序化那一条**不在**名表里，这正是它要覆盖的缺口");
        assertFalse(map.containsKey(ProgrammaticDonors.ENCHANTMENT_CATEGORY),
                "前置：这份名表里没有程序化标签，否则这条用例证明的是「名表已经覆盖」而不是「程序化覆盖」");
        assertTrue(ForgePatchMembers.coverageProblems(map).isEmpty(),
                "覆盖检查必须把程序化这一档算进来，实际缺: " + ForgePatchMembers.coverageProblems(map));
    }

    @Test
    void patchingTheRealVanillaBytesGrowsTheMemberTheJvmWillSee() throws IOException {
        byte[] vanilla = vanillaBytes();
        assertTrue(read(vanilla).methods.stream().noneMatch(method -> method.name.equals(CREATE)),
                "前置：原版 class_1886 里本来没有 create");

        byte[] donor = ForgePatchMembers.lookupFrom(publishedNameTable(), entry -> {
            throw new AssertionError("程序化标签不该按条目名去取 " + entry);
        }).apply(ProgrammaticDonors.ENCHANTMENT_CATEGORY);

        ClassPatchAppender.Result result =
                ClassPatchAppender.apply(vanilla, donor, ForgeVanillaPatchTable.membersOf(TARGET));
        assertTrue(result.applied(), "补丁没落上: " + result.code() + " " + result.detail());

        ClassNode patched = read(result.bytes());
        MethodNode create = method(patched, CREATE, CREATE_DESCRIPTOR);
        assertTrue((create.access & Opcodes.ACC_STATIC) != 0, "mod 那侧是 invokestatic 打过来的，不是实例方法");
        FieldNode delegate = patched.fields.stream()
                .filter(field -> field.name.equals("delegate")).findFirst().orElseThrow();
        assertEquals("Ljava/util/function/Predicate;", delegate.desc, "delegate 存的就是那个 predicate");

        MethodNode canEnchant = method(patched, "method_8177", "(Lnet/minecraft/class_1792;)Z");
        assertTrue((canEnchant.access & Opcodes.ACC_ABSTRACT) == 0,
                "canEnchant 必须变成具体方法：留着 ACC_ABSTRACT 又带 Code 的字节是非法类，"
                        + "JVM 会在 defineClass 那一步拒绝整份字节，而日志里看不出是谁写坏的");
    }

    @Test
    void theDonorDeclaresExactlyTheMembersTheTableRowAsksFor() throws IOException {
        byte[] donor = ProgrammaticDonors.bytes(ProgrammaticDonors.ENCHANTMENT_CATEGORY)
                .orElseThrow(() -> new AssertionError("程序化 donor 取不到"));
        ClassNode node = read(donor);
        java.util.Set<String> declared = new java.util.HashSet<>();
        node.methods.forEach(method -> declared.add(method.name + method.desc));
        node.fields.forEach(field -> declared.add(field.name + field.desc));

        ForgeVanillaPatchTable.Entry row = ForgeVanillaPatchTable.entries().stream()
                .filter(entry -> entry.targetClass().equals(TARGET)).findFirst()
                .orElseThrow(() -> new AssertionError("表里没有 " + TARGET));
        java.util.Set<String> wanted = new java.util.HashSet<>();
        row.members().forEach(member -> wanted.add(member.name() + member.descriptor()));

        assertEquals(wanted, declared,
                "donor 与表必须一一对应：donor 多出成员会被原样搬进原版类（多出来的成员没人消费），"
                        + "少了成员追加器会在定义期拒绝整份字节。实际 donor=" + declared + " 表=" + wanted);
    }

    @Test
    void theSelfEvidenceLineNamesTargetMemberAndSource() {
        PrintStream previous = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            ForgePatchMembers.announceProgrammatic();
        } finally {
            System.setOut(previous);
        }
        String out = captured.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("patch-donor target=class_1886 member=" + CREATE + CREATE_DESCRIPTOR
                        + " source=programmatic"),
                "自证行必须点名 target/member/source 三样：这一档的字节不是从产物里读来的，"
                        + "读日志的人只能靠这一行知道它来自我们，实际: " + out);
    }

    // ---------------------------------------------------------------- 夹具

    /** 发布形态的那份名表：从真实 donor 产物里读，不抄一份进来。 */
    private static Map<String, String> publishedNameTable() throws IOException {
        try (ZipFile jar = new ZipFile(donorJar().toFile())) {
            ZipEntry entry = jar.getEntry(ForgePatchMembers.DONOR_MAP);
            assertTrue(entry != null, "donor 产物里必须有名表 " + ForgePatchMembers.DONOR_MAP);
            return new LinkedHashMap<>(ForgePatchMembers.parseDonorMap(
                    new String(jar.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    private static Path donorJar() throws IOException {
        try (var files = Files.list(Path.of("libs", "patch-donors"))) {
            return files.filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("libs/patch-donors 下没有 donor 产物"));
        }
    }

    private static byte[] vanillaBytes() throws IOException {
        try (ZipFile jar = new ZipFile(VANILLA_JAR)) {
            ZipEntry entry = jar.getEntry(TARGET + ".class");
            assertTrue(entry != null, VANILLA_JAR + " 里必须有 " + TARGET);
            return jar.getInputStream(entry).readAllBytes();
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static MethodNode method(ClassNode node, String name, String descriptor) {
        Optional<MethodNode> found = node.methods.stream()
                .filter(method -> method.name.equals(name) && method.desc.equals(descriptor))
                .findFirst();
        return found.orElseThrow(() -> new AssertionError(node.name + " 里没有 " + name + descriptor));
    }
}
